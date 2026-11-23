package com.example.engine

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full end-to-end Android optical-flow + OpenGL ES 3.0 bidirectional warping slow-motion processor.
 *
 * Pipeline:
 * 1. Decodes trimmed video frames via MediaExtractor + MediaCodec (`COLOR_FormatYUV420Flexible`).
 * 2. Extracts RGBA8 + Luma grayscale directly from YUV_420_888 `Image` (zero Bitmap churn).
 * 3. Computes dense optical flow (`DenseOpticalFlow.computeFlow`) between consecutive frames.
 * 4. Uploads `prev`, `curr`, and `flow` (`GL_RG32F` + `GL_NEAREST`) ONCE outside the interpolation
 *    loop into headless `EglWarpingRenderer` (GLES 3.0) and renders `numIntermediate = (1/factor)-1`
 *    warped frames directly into the hardware H.264 `MediaCodec` encoder Surface + `MediaMuxer`.
 * 5. Optionally time-stretches trimmed audio PCM and muxes into the final MP4.
 */
object SlowMoVideoProcessor {

    private const val TAG = "SlowMoVideoProcessor"
    private const val MAX_WORKING_LONG_SIDE = 960

    suspend fun processVideo(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        thumbnailFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        speedPreset: SpeedPreset,
        smoothnessPreset: SmoothnessPreset,
        muteAudio: Boolean,
        isCancelled: AtomicBoolean,
        onProgress: (RenderProgress) -> Unit,
    ): RenderResult {
        val eglExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PurrMo-EGL-RenderThread").apply {
                isDaemon = false
                priority = Thread.NORM_PRIORITY
            }
        }
        val eglDispatcher = eglExecutor.asCoroutineDispatcher()
        return try {
            withContext(eglDispatcher) {
                val videoTempFile = File(context.cacheDir, "purrmo_vid_${System.currentTimeMillis()}.mp4")
                val targetFile = if (muteAudio) outputFile else videoTempFile

                var extractor: MediaExtractor? = null
                var decoder: MediaCodec? = null
                var encoder: MediaCodec? = null
                var muxer: MediaMuxer? = null
                var renderer: EglWarpingRenderer? = null
                var muxerStarted = false

                try {
            extractor = MediaExtractor().apply { setDataSource(context, inputUri, null) }
            val videoTrackIndex = findTrack(extractor, "video/")
                ?: throw IllegalStateException("No video track found in selected file.")
            val hasAudioTrack = findTrack(extractor, "audio/") != null

            extractor.selectTrack(videoTrackIndex)
            val inFormat = extractor.getTrackFormat(videoTrackIndex)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Missing video MIME type.")

            val rawWidth = inFormat.getInteger(MediaFormat.KEY_WIDTH)
            val rawHeight = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (inFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                inFormat.getInteger(MediaFormat.KEY_ROTATION)
            } else {
                0
            }
            val fps = if (inFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                runCatching { inFormat.getInteger(MediaFormat.KEY_FRAME_RATE) }
                    .getOrElse {
                        runCatching { inFormat.getFloat(MediaFormat.KEY_FRAME_RATE).toInt() }.getOrDefault(30)
                    }.coerceIn(15, 60)
            } else {
                30
            }

            // Compute even/16-aligned working dimensions safe for H.264 hardware/software encoders
            val scaleDown = min(1f, MAX_WORKING_LONG_SIDE.toFloat() / max(rawWidth, rawHeight).toFloat())
            val workWidth = align16((rawWidth * scaleDown).roundToInt()).coerceAtLeast(64)
            val workHeight = align16((rawHeight * scaleDown).roundToInt()).coerceAtLeast(64)

            val targetWidth = if (rotation == 90 || rotation == 270) workHeight else workWidth
            val targetHeight = if (rotation == 90 || rotation == 270) workWidth else workHeight

            val trimDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(300L)
            val estimatedSourceFrames = max(2, ((trimDurationMs / 1000.0) * fps).roundToInt())
            val numIntermediate = speedPreset.intermediateFrames
            val frameDurationUs = (1_000_000L / fps.toLong()).coerceAtLeast(16_666L)

            // Configure decoder for flexible YUV420 output + background transcoding priority
            inFormat.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching { inFormat.setInteger(MediaFormat.KEY_PRIORITY, 1) }
            }
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(inFormat, null, null, 0)
                start()
            }

            // Configure H.264 encoder with Surface input (fed by headless EGL/GLES 3.0 renderer)
            val bitRate = (targetWidth * targetHeight * fps * 0.18).toInt().coerceIn(2_000_000, 12_000_000)
            val outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetWidth, targetHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching { setInteger(MediaFormat.KEY_PRIORITY, 1) }
                }
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val encoderInputSurface = encoder.createInputSurface()
            encoder.start()

            renderer = EglWarpingRenderer(
                encoderSurface = encoderInputSurface,
                srcWidth = workWidth,
                srcHeight = workHeight,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                rotationDegrees = rotation,
            )

            muxer = MediaMuxer(targetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerTrackIdx = -1
            val encInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val enc = encoder ?: return
                val mx = muxer ?: return
                if (endOfStream) enc.signalEndOfInputStream()
                while (true) {
                    val idx = enc.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                muxerTrackIdx = mx.addTrack(enc.outputFormat)
                                mx.start()
                                muxerStarted = true
                            }
                        }
                        idx >= 0 -> {
                            val outBuf = enc.getOutputBuffer(idx)
                            if (outBuf != null && encInfo.size > 0 &&
                                (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted
                            ) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                mx.writeSampleData(muxerTrackIdx, outBuf, encInfo)
                            }
                            enc.releaseOutputBuffer(idx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            // Seek to sync frame at or before trimStartMs
            val startUs = trimStartMs * 1000L
            val endUs = trimEndMs * 1000L
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            // Double buffers for zero-churn consecutive frame processing
            var prevRgba = ByteBuffer.allocateDirect(workWidth * workHeight * 4)
            var currRgba = ByteBuffer.allocateDirect(workWidth * workHeight * 4)
            var prevGray = FloatArray(workWidth * workHeight)
            var currGray = FloatArray(workWidth * workHeight)

            var hasPrevFrame = false
            var sourceFramesProcessed = 0
            var outputFrameCount = 0
            var inputDone = false
            var decodeDone = false
            val decInfo = MediaCodec.BufferInfo()

            onProgress(
                RenderProgress(
                    fraction = 0.02f,
                    currentSourceFrame = 0,
                    estimatedSourceFrames = estimatedSourceFrames,
                    generatedOutputFrames = 0,
                    stageLabel = "Warming up GLES 3.0 optical-flow studio…",
                ),
            )

            while (!decodeDone) {
                if (isCancelled.get()) {
                    throw RenderCancelledException()
                }

                // Feed compressed input packets into MediaCodec decoder
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inBuffer = decoder.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inBuffer, 0)
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleSize < 0 || sampleTimeUs > endUs + 500_000L) {
                            decoder.queueInputBuffer(
                                inIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, sampleSize, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                // Retrieve decoded YUV frames
                val outIndex = decoder.dequeueOutputBuffer(decInfo, 10_000L)
                if (outIndex >= 0) {
                    val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val ptsUs = decInfo.presentationTimeUs

                    if (decInfo.size > 0 && ptsUs >= startUs - 5_000L && ptsUs <= endUs + 5_000L) {
                        val image = decoder.getOutputImage(outIndex)
                        if (image != null) {
                            try {
                                extractYuvToRgbaAndGray(image, workWidth, workHeight, currRgba, currGray)
                            } finally {
                                image.close()
                            }

                            if (!hasPrevFrame) {
                                renderer.uploadSingleFrame(currRgba)
                                renderer.renderFrame(0f, outputFrameCount * frameDurationUs)
                                outputFrameCount++
                                drainEncoder(endOfStream = false)

                                // Swap curr -> prev
                                val tmpBuf = prevRgba; prevRgba = currRgba; currRgba = tmpBuf
                                val tmpGray = prevGray; prevGray = currGray; currGray = tmpGray
                                hasPrevFrame = true
                                sourceFramesProcessed = 1
                            } else {
                                if (isCancelled.get()) throw RenderCancelledException()

                                // 1. Dense optical flow (prevGray -> currGray)
                                val flowField = DenseOpticalFlow.computeFlow(
                                    prevGray = prevGray,
                                    currGray = currGray,
                                    frameWidth = workWidth,
                                    frameHeight = workHeight,
                                    preset = smoothnessPreset,
                                )

                                // 2. Upload prev, curr, and flow ONCE outside the interpolation loop
                                renderer.uploadPairAndFlow(prevRgba, currRgba, flowField)

                                // 3. GPU-warp intermediate frames (t = i / (numIntermediate + 1))
                                for (i in 1..numIntermediate) {
                                    if (isCancelled.get()) throw RenderCancelledException()
                                    val t = i.toFloat() / (numIntermediate + 1).toFloat()
                                    renderer.renderFrame(t, outputFrameCount * frameDurationUs)
                                    outputFrameCount++
                                    drainEncoder(endOfStream = false)
                                }

                                // 4. Emit anchor currFrame (t = 1.0)
                                renderer.renderFrame(1f, outputFrameCount * frameDurationUs)
                                outputFrameCount++
                                drainEncoder(endOfStream = false)

                                // Swap buffers for next pair
                                val tmpBuf = prevRgba; prevRgba = currRgba; currRgba = tmpBuf
                                val tmpGray = prevGray; prevGray = currGray; currGray = tmpGray
                                sourceFramesProcessed++
                            }

                            val progressFrac = (sourceFramesProcessed.toFloat() / estimatedSourceFrames.toFloat())
                                .coerceIn(0.03f, 0.92f)
                            onProgress(
                                RenderProgress(
                                    fraction = progressFrac,
                                    currentSourceFrame = sourceFramesProcessed,
                                    estimatedSourceFrames = estimatedSourceFrames,
                                    generatedOutputFrames = outputFrameCount,
                                    stageLabel = "GLES 3.0 Warping · Frame $outputFrameCount (${speedPreset.label})",
                                ),
                            )
                        }
                    }

                    decoder.releaseOutputBuffer(outIndex, false)
                    if (isEos || ptsUs > endUs) {
                        decodeDone = true
                    }
                }
            }

            if (outputFrameCount < 2) {
                throw IllegalStateException("Not enough frames decoded in the selected trim window.")
            }

            drainEncoder(endOfStream = true)

            // Release video resources before optional audio mux
            renderer.release(); renderer = null
            runCatching { encoder.stop() }; runCatching { encoder.release() }; encoder = null
            runCatching { decoder.stop() }; runCatching { decoder.release() }; decoder = null
            runCatching { extractor.release() }; extractor = null
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }; muxer = null

            // Optional slow-motion audio track pass
            if (!muteAudio && hasAudioTrack && !isCancelled.get()) {
                onProgress(
                    RenderProgress(
                        fraction = 0.95f,
                        currentSourceFrame = sourceFramesProcessed,
                        estimatedSourceFrames = estimatedSourceFrames,
                        generatedOutputFrames = outputFrameCount,
                        stageLabel = "Stretching slow-mo soundtrack…",
                    ),
                )
                val audioMerged = runCatching {
                    SlowMoAudioMuxer.muxWithSlowMoAudio(
                        context = context,
                        originalUri = inputUri,
                        videoOnlyFile = videoTempFile,
                        finalOutputFile = outputFile,
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        speedFactor = speedPreset.factor,
                        isCancelled = isCancelled,
                    )
                }.getOrDefault(false)

                if (!audioMerged) {
                    videoTempFile.copyTo(outputFile, overwrite = true)
                }
                runCatching { videoTempFile.delete() }
            } else if (!muteAudio) {
                videoTempFile.copyTo(outputFile, overwrite = true)
                runCatching { videoTempFile.delete() }
            }

            if (isCancelled.get()) {
                throw RenderCancelledException()
            }

            val thumbPath = MediaExportHelper.saveThumbnailForVideo(context, outputFile, thumbnailFile)
            val outputDurationMs = ((outputFrameCount.toLong() * 1000L) / fps.toLong()).coerceAtLeast(300L)

            onProgress(
                RenderProgress(
                    fraction = 1f,
                    currentSourceFrame = sourceFramesProcessed,
                    estimatedSourceFrames = max(sourceFramesProcessed, estimatedSourceFrames),
                    generatedOutputFrames = outputFrameCount,
                    stageLabel = "Purr-fect! Finishing up…",
                ),
            )

            RenderResult(
                outputFilePath = outputFile.absolutePath,
                thumbnailPath = thumbPath,
                outputWidth = targetWidth,
                outputHeight = targetHeight,
                fps = fps,
                originalTrimDurationMs = trimDurationMs,
                outputDurationMs = outputDurationMs,
                totalOutputFrames = outputFrameCount,
            )
                } catch (t: Throwable) {
                    runCatching { outputFile.delete() }
                    runCatching { videoTempFile.delete() }
                    throw t
                } finally {
                    runCatching { renderer?.release() }
                    runCatching { encoder?.stop() }
                    runCatching { encoder?.release() }
                    runCatching { decoder?.stop() }
                    runCatching { decoder?.release() }
                    runCatching { extractor?.release() }
                    if (muxerStarted) runCatching { muxer?.stop() }
                    runCatching { muxer?.release() }
                }
            }
        } finally {
            runCatching { eglDispatcher.close() }
        }
    }

    /**
     * Converts a decoded YUV_420_888 [Image] directly into tightly-packed RGBA8 bytes (for GLES 3.0)
     * and Luma float grayscale (for DenseOpticalFlow) in a single pass with nearest-scale support.
     */
    private fun extractYuvToRgbaAndGray(
        image: Image,
        dstW: Int,
        dstH: Int,
        outRgba: ByteBuffer,
        outGray: FloatArray,
    ) {
        val crop = image.cropRect
        val srcW = crop.width()
        val srcH = crop.height()
        val cropLeft = crop.left
        val cropTop = crop.top

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val yLimit = yBuf.limit()
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()

        outRgba.clear()
        var grayIdx = 0

        for (dy in 0 until dstH) {
            val sy = cropTop + (dy * srcH) / dstH
            val yRowOffset = sy * yRowStride
            val uvRow = sy shr 1
            val uRowOffset = uvRow * uRowStride
            val vRowOffset = uvRow * vRowStride

            for (dx in 0 until dstW) {
                val sx = cropLeft + (dx * srcW) / dstW
                val yPos = (yRowOffset + sx * yPixStride).coerceIn(0, yLimit - 1)
                val uvCol = sx shr 1
                val uPos = (uRowOffset + uvCol * uPixStride).coerceIn(0, uLimit - 1)
                val vPos = (vRowOffset + uvCol * vPixStride).coerceIn(0, vLimit - 1)

                val yVal = yBuf.get(yPos).toInt() and 0xFF
                val uVal = (uBuf.get(uPos).toInt() and 0xFF) - 128
                val vVal = (vBuf.get(vPos).toInt() and 0xFF) - 128

                outGray[grayIdx++] = yVal.toFloat()

                // Fast integer BT.601 YUV -> RGB
                val c = max(0, yVal - 16)
                val r = ((298 * c + 409 * vVal + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * c - 100 * uVal - 208 * vVal + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * c + 516 * uVal + 128) shr 8).coerceIn(0, 255)

                outRgba.put(r.toByte())
                outRgba.put(g.toByte())
                outRgba.put(b.toByte())
                outRgba.put(0xFF.toByte())
            }
        }
        outRgba.position(0)
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    private fun align16(value: Int): Int = ((value + 8) / 16) * 16
}

class RenderCancelledException : Exception("Slow-motion render cancelled by user")

/**
 * Lightweight optional audio slow-motion stretcher: decodes trimmed source audio to 16-bit PCM,
 * applies linear sample stretching for classic slow-motion sound, encodes AAC, and remuxes
 * cleanly with the rendered slow-motion video track.
 */
object SlowMoAudioMuxer {

    fun muxWithSlowMoAudio(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        speedFactor: Float,
        isCancelled: AtomicBoolean,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var audioDecoder: MediaCodec? = null
        var audioEncoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        return try {
            videoExtractor.setDataSource(videoOnlyFile.absolutePath)
            val vTrack = (0 until videoExtractor.trackCount).firstOrNull {
                videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            videoExtractor.selectTrack(vTrack)
            val videoFormat = videoExtractor.getTrackFormat(vTrack)

            audioExtractor.setDataSource(context, originalUri, null)
            val aTrack = (0 until audioExtractor.trackCount).firstOrNull {
                audioExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            audioExtractor.selectTrack(aTrack)
            val inAudioFmt = audioExtractor.getTrackFormat(aTrack)
            val audioMime = inAudioFmt.getString(MediaFormat.KEY_MIME) ?: return false
            val sampleRate = inAudioFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = inAudioFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

            // 1. Decode trimmed audio to PCM shorts (bounded to max ~25s of original audio)
            audioDecoder = MediaCodec.createDecoderByType(audioMime).apply {
                configure(inAudioFmt, null, null, 0)
                start()
            }
            val startUs = trimStartMs * 1000L
            val endUs = trimEndMs * 1000L
            if (startUs > 0L) audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val pcmChunks = mutableListOf<ShortArray>()
            var totalSamples = 0
            val maxSamples = sampleRate * channelCount * 30
            var decInputDone = false
            var decOutputDone = false
            val decInfo = MediaCodec.BufferInfo()

            while (!decOutputDone && totalSamples < maxSamples) {
                if (isCancelled.get()) return false
                if (!decInputDone) {
                    val inIdx = audioDecoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = audioDecoder.getInputBuffer(inIdx)!!
                        val size = audioExtractor.readSampleData(buf, 0)
                        val pts = audioExtractor.sampleTime
                        if (size < 0 || pts > endUs) {
                            audioDecoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decInputDone = true
                        } else {
                            audioDecoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                            audioExtractor.advance()
                        }
                    }
                }
                val outIdx = audioDecoder.dequeueOutputBuffer(decInfo, 5_000L)
                if (outIdx >= 0) {
                    val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    if (decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
                        val outBuf = audioDecoder.getOutputBuffer(outIdx)!!
                        outBuf.position(decInfo.offset)
                        outBuf.limit(decInfo.offset + decInfo.size)
                        val shortCount = decInfo.size / 2
                        val arr = ShortArray(shortCount)
                        outBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(arr)
                        pcmChunks.add(arr)
                        totalSamples += shortCount
                    }
                    audioDecoder.releaseOutputBuffer(outIdx, false)
                    if (eos) decOutputDone = true
                }
            }
            if (totalSamples < channelCount * 64) return false

            val flatPcm = ShortArray(totalSamples)
            var offset = 0
            for (chunk in pcmChunks) {
                chunk.copyInto(flatPcm, offset)
                offset += chunk.size
            }
            val inFrames = totalSamples / channelCount
            val stretchRatio = (1f / speedFactor).coerceIn(1f, 8f)
            val outFrames = (inFrames * stretchRatio).toInt()
            val stretchedBytes = ByteArray(outFrames * channelCount * 2)

            // Linear interpolation time-stretch (classic slow-motion deep sound)
            var byteCursor = 0
            for (f in 0 until outFrames) {
                val srcPos = f / stretchRatio
                val i0 = srcPos.toInt().coerceIn(0, inFrames - 1)
                val i1 = (i0 + 1).coerceIn(0, inFrames - 1)
                val frac = srcPos - i0
                for (ch in 0 until channelCount) {
                    val s0 = flatPcm[i0 * channelCount + ch].toFloat()
                    val s1 = flatPcm[i1 * channelCount + ch].toFloat()
                    val v = (s0 + (s1 - s0) * frac).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    stretchedBytes[byteCursor++] = (v and 0xFF).toByte()
                    stretchedBytes[byteCursor++] = ((v shr 8) and 0xFF).toByte()
                }
            }

            // 2. Encode stretched PCM to AAC and mux with video
            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            muxer = MediaMuxer(finalOutputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)
            var muxAudioTrack = -1

            val encInfo = MediaCodec.BufferInfo()
            val encodedAudioPackets = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
            var srcBytePos = 0
            var encInputDone = false
            var encOutputDone = false
            var audioOutFormat: MediaFormat? = null

            while (!encOutputDone) {
                if (isCancelled.get()) return false
                if (!encInputDone) {
                    val inIdx = audioEncoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = audioEncoder.getInputBuffer(inIdx)!!
                        buf.clear()
                        val remaining = stretchedBytes.size - srcBytePos
                        if (remaining <= 0) {
                            audioEncoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            encInputDone = true
                        } else {
                            val toCopy = min(remaining, buf.capacity())
                            val ptsUs = ((srcBytePos / (2L * channelCount)) * 1_000_000L) / sampleRate.toLong()
                            buf.put(stretchedBytes, srcBytePos, toCopy)
                            audioEncoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                            srcBytePos += toCopy
                        }
                    }
                }
                val outIdx = audioEncoder.dequeueOutputBuffer(encInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        audioOutFormat = audioEncoder.outputFormat
                    }
                    outIdx >= 0 -> {
                        val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val outBuf = audioEncoder.getOutputBuffer(outIdx)!!
                            outBuf.position(encInfo.offset)
                            outBuf.limit(encInfo.offset + encInfo.size)
                            val copy = ByteArray(encInfo.size)
                            outBuf.get(copy)
                            val infoCopy = MediaCodec.BufferInfo().apply {
                                set(0, copy.size, encInfo.presentationTimeUs, encInfo.flags)
                            }
                            encodedAudioPackets.add(copy to infoCopy)
                        }
                        audioEncoder.releaseOutputBuffer(outIdx, false)
                        if (eos) encOutputDone = true
                    }
                }
            }

            if (audioOutFormat == null) return false
            muxAudioTrack = muxer.addTrack(audioOutFormat)
            muxer.start()
            muxerStarted = true

            // Write video track samples
            val copyBuf = ByteBuffer.allocateDirect(512 * 1024)
            val vInfo = MediaCodec.BufferInfo()
            while (true) {
                copyBuf.clear()
                val size = videoExtractor.readSampleData(copyBuf, 0)
                if (size < 0) break
                vInfo.offset = 0
                vInfo.size = size
                vInfo.presentationTimeUs = videoExtractor.sampleTime
                vInfo.flags = videoExtractor.sampleFlags
                muxer.writeSampleData(muxVideoTrack, copyBuf, vInfo)
                videoExtractor.advance()
            }

            // Write stretched audio packets
            for ((bytes, info) in encodedAudioPackets) {
                muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(bytes), info)
            }
            true
        } catch (t: Throwable) {
            Log.w("SlowMoAudioMuxer", "Audio stretch mux skipped: ${t.message}")
            false
        } finally {
            runCatching { audioDecoder?.stop() }
            runCatching { audioDecoder?.release() }
            runCatching { audioEncoder?.stop() }
            runCatching { audioEncoder?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }
}
