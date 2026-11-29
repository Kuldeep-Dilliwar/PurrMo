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
import kotlinx.coroutines.delay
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
 * Turbo zero-quality-loss pipeline:
 * 1. Decodes trimmed video frames via MediaExtractor + MediaCodec (`COLOR_FormatYUV420Flexible`).
 * 2. Preserves native resolution (or chosen [OutputQualityPreset]) guarded by the device's real
 *    hardware H.264 `VideoCapabilities` so 1080p/4K videos keep crisp quality without crashing.
 * 3. Bulk-copies raw planar `Y`, `U`, `V` bytes (zero CPU YUV→RGB math, zero per-pixel JNI calls)
 *    and simultaneously samples the compact `baseW × baseH` luma grid for optical flow.
 * 4. Reuses ONE pre-allocated [FlowWorkspace] across the entire video (zero per-frame heap churn).
 * 5. Ping-pong uploads ONLY the 1 new YUV420 frame + RG32F flow into headless [EglWarpingRenderer]
 *    (`glTexSubImage2D`) and GPU-warps `numIntermediate = (1/factor)-1` frames directly into the
 *    hardware H.264 encoder Surface with BT.709/BT.601 color accuracy.
 * 6. Optionally time-stretches trimmed audio PCM and muxes into the final MP4.
 */
object SlowMoVideoProcessor {

    private const val TAG = "SlowMoVideoProcessor"

    suspend fun processVideo(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        thumbnailFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        speedPreset: SpeedPreset,
        smoothnessPreset: SmoothnessPreset,
        outputQuality: OutputQualityPreset = OutputQualityPreset.ORIGINAL,
        targetFpsPreset: TargetFpsPreset = TargetFpsPreset.MATCH_SOURCE,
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
                val renderStartMs = System.currentTimeMillis()
                val videoTempFile = File(context.cacheDir, "purrmo_vid_${System.currentTimeMillis()}.mp4")
                val targetFile = if (muteAudio) outputFile else videoTempFile

                var extractor: MediaExtractor? = null
                var decoder: MediaCodec? = null
                var encoder: MediaCodec? = null
                var muxer: MediaMuxer? = null
                var renderer: EglWarpingRenderer? = null
                var muxerStarted = false
                var muxerSamplesWritten = 0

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
                    val sourceFps = if (inFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        runCatching { inFormat.getInteger(MediaFormat.KEY_FRAME_RATE) }
                            .getOrElse {
                                runCatching { inFormat.getFloat(MediaFormat.KEY_FRAME_RATE).toInt() }.getOrDefault(30)
                            }.coerceIn(15, 120)
                    } else {
                        30
                    }
                    val sourceBitRate = if (inFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        runCatching { inFormat.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrNull()
                    } else {
                        null
                    }
                    val useBt709 = detectUseBt709(inFormat, rawWidth, rawHeight)

                    // Create H.264 encoder first so we can query real hardware VideoCapabilities
                    // (exact alignment, max dimensions, and max supported FPS) before locking settings!
                    encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    val (workWidth, workHeight, targetWidth, targetHeight) = resolveHardwareSafeDimensions(
                        encoder = encoder,
                        rawWidth = rawWidth,
                        rawHeight = rawHeight,
                        rotation = rotation,
                        outputQuality = outputQuality,
                    )
                    val outputFps = resolveHardwareSafeFps(
                        encoder = encoder,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        sourceFps = sourceFps,
                        targetFpsPreset = targetFpsPreset,
                    )

                    val trimDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(300L)
                    val estimatedSourceFrames = max(2, ((trimDurationMs / 1000.0) * sourceFps).roundToInt())
                    val frameScheduler = FrameRateScheduler(
                        speedFactor = speedPreset.factor,
                        targetFps = outputFps,
                    )
                    val zeroFlowField = FlowField(width = 2, height = 2, data = FloatArray(8))
                    val willIncludeAudio = !muteAudio && hasAudioTrack
                    val progressTracker = RenderProgressTracker(
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        includeAudioStage = willIncludeAudio,
                    )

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

                    // Configure H.264 encoder with Surface input & crisp quality-matched bitrate
                    val bitRate = OutputResolutionHelper.resolveTargetBitRate(
                        width = targetWidth,
                        height = targetHeight,
                        fps = outputFps,
                        preset = outputQuality,
                        sourceBitRate = sourceBitRate,
                    )
                    configureEncoderSafely(
                        encoder = encoder,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        bitRate = bitRate,
                        fps = outputFps,
                        preferHighProfile = outputQuality != OutputQualityPreset.COMPACT,
                        useBt709 = useBt709,
                    )
                    val encoderInputSurface = encoder.createInputSurface()
                    encoder.start()

                    renderer = EglWarpingRenderer(
                        encoderSurface = encoderInputSurface,
                        srcWidth = workWidth,
                        srcHeight = workHeight,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        rotationDegrees = rotation,
                        useBt709 = useBt709,
                    )

                    var muxerTrackIdx = -1
                    val encInfo = MediaCodec.BufferInfo()
                    val writeInfo = MediaCodec.BufferInfo()

                    fun drainEncoder(endOfStream: Boolean) {
                        val enc = encoder ?: return
                        if (endOfStream) enc.signalEndOfInputStream()
                        while (true) {
                            val idx = enc.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
                            when {
                                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                    if (!endOfStream) break
                                }
                                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        val mx = muxer ?: MediaMuxer(
                                            targetFile.absolutePath,
                                            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                                        ).also { muxer = it }
                                        muxerTrackIdx = mx.addTrack(enc.outputFormat)
                                        mx.start()
                                        muxerStarted = true
                                    }
                                }
                                idx >= 0 -> {
                                    val isEosFlag = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                    val outBuf = enc.getOutputBuffer(idx)
                                    val mx = muxer
                                    if (outBuf != null && mx != null && encInfo.size > 0 &&
                                        (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                        muxerStarted
                                    ) {
                                        outBuf.position(encInfo.offset)
                                        outBuf.limit(encInfo.offset + encInfo.size)
                                        // Strip EOS flag before writeSampleData so MPEG4Writer doesn't
                                        // prematurely stop the track before muxer.stop() is called.
                                        val cleanFlags = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                                        writeInfo.set(encInfo.offset, encInfo.size, encInfo.presentationTimeUs, cleanFlags)
                                        mx.writeSampleData(muxerTrackIdx, outBuf, writeInfo)
                                        muxerSamplesWritten++
                                    }
                                    enc.releaseOutputBuffer(idx, false)
                                    if (isEosFlag) break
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

                    // Single reused optical-flow workspace & compact base-grid luma buffers (zero churn!)
                    val flowWorkspace = FlowWorkspace(workWidth, workHeight, smoothnessPreset)
                    val baseW = flowWorkspace.baseW
                    val baseH = flowWorkspace.baseH
                    var prevBaseGray = FloatArray(baseW * baseH)
                    var currBaseGray = FloatArray(baseW * baseH)

                    // Single reusable planar YUV420 staging buffers (2.6x smaller than RGBA!)
                    val yuvExtractor = FastPlanarYuvExtractor(
                        dstW = workWidth,
                        dstH = workHeight,
                        baseGrayW = baseW,
                        baseGrayH = baseH,
                    )

                    var hasPrevFrame = false
                    var sourceFramesProcessed = 0
                    var outputFrameCount = 0
                    var inputDone = false
                    var decodeDone = false
                    val decInfo = MediaCodec.BufferInfo()

                    val modeBadge = if (speedPreset.isFpsBoostOnly) {
                        "${outputFps}fps Boost"
                    } else if (outputFps != sourceFps) {
                        "${speedPreset.label} · ${outputFps}fps"
                    } else {
                        speedPreset.label
                    }

                    onProgress(
                        RenderProgress(
                            fraction = 0f,
                            currentSourceFrame = 0,
                            estimatedSourceFrames = estimatedSourceFrames,
                            generatedOutputFrames = 0,
                            stageLabel = "Warming up ${targetWidth}×${targetHeight} · ${outputFps}fps GLES 3.0 engine…",
                            elapsedMs = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(0L),
                            estimatedRemainingMs = null,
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
                                        yuvExtractor.extractInto(image, currBaseGray)
                                    } finally {
                                        image.close()
                                    }

                                    if (!hasPrevFrame) {
                                        val firstFrame = frameScheduler.onFirstSourceFrame(ptsUs)
                                        renderer.uploadFirstFrame(
                                            yBuf = yuvExtractor.yDirectBuf,
                                            uBuf = yuvExtractor.uDirectBuf,
                                            vBuf = yuvExtractor.vDirectBuf,
                                        )
                                        renderer.renderFrame(firstFrame.t, firstFrame.presentationTimeUs)
                                        outputFrameCount++
                                        drainEncoder(endOfStream = false)

                                        val tmpGray = prevBaseGray
                                        prevBaseGray = currBaseGray
                                        currBaseGray = tmpGray
                                        hasPrevFrame = true
                                        sourceFramesProcessed = 1
                                    } else {
                                        if (isCancelled.get()) throw RenderCancelledException()

                                        val scheduledFrames = frameScheduler.onNextSourceFrame(ptsUs)

                                        // 1. Only run multi-core DIS optical flow if this interval has interpolated frames
                                        val flowField = if (FrameRateScheduler.requiresOpticalFlow(scheduledFrames)) {
                                            DenseOpticalFlow.computeFlow(
                                                prevGray = prevBaseGray,
                                                currGray = currBaseGray,
                                                frameWidth = workWidth,
                                                frameHeight = workHeight,
                                                preset = smoothnessPreset,
                                                workspace = flowWorkspace,
                                            )
                                        } else {
                                            zeroFlowField
                                        }

                                        // 2. Ping-pong upload ONLY the 1 new YUV frame + flow ONCE outside loop
                                        renderer.advanceAndUploadNextFrame(
                                            yBuf = yuvExtractor.yDirectBuf,
                                            uBuf = yuvExtractor.uDirectBuf,
                                            vBuf = yuvExtractor.vDirectBuf,
                                            flowField = flowField,
                                        )

                                        // 3. GPU-warp every scheduled frame for this exact interval (Slow-Mo & FPS Boost!)
                                        for (scheduled in scheduledFrames) {
                                            if (isCancelled.get()) throw RenderCancelledException()
                                            renderer.renderFrame(scheduled.t, scheduled.presentationTimeUs)
                                            outputFrameCount++
                                            drainEncoder(endOfStream = false)
                                        }

                                        // Swap base-grid grayscale buffers
                                        val tmpGray = prevBaseGray
                                        prevBaseGray = currBaseGray
                                        currBaseGray = tmpGray
                                        sourceFramesProcessed++
                                    }

                                    val elapsedMs = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                                    val liveFps = (outputFrameCount * 1000f) / elapsedMs.toFloat()
                                    val tracked = progressTracker.onVideoFrame(
                                        ptsUs = ptsUs,
                                        sourceFramesProcessed = sourceFramesProcessed,
                                        estimatedSourceFrames = estimatedSourceFrames,
                                        elapsedMs = elapsedMs,
                                    )
                                    onProgress(
                                        RenderProgress(
                                            fraction = tracked.fraction,
                                            currentSourceFrame = sourceFramesProcessed,
                                            estimatedSourceFrames = estimatedSourceFrames,
                                            generatedOutputFrames = outputFrameCount,
                                            stageLabel = "${targetWidth}×${targetHeight} · Frame $outputFrameCount ($modeBadge)",
                                            currentFps = liveFps,
                                            elapsedMs = elapsedMs,
                                            estimatedRemainingMs = tracked.estimatedRemainingMs,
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
                    if (muxerStarted) {
                        muxerStarted = false
                        if (muxerSamplesWritten > 0) {
                            runCatching { muxer?.stop() }
                        }
                    }
                    runCatching { muxer?.release() }; muxer = null

                    // Optional audio track pass:
                    // - 1× FPS Boost: bit-exact original audio passthrough (zero pitch/quality loss!)
                    // - Slow-Mo: classic linear-interpolated slow-motion soundtrack stretch
                    if (willIncludeAudio && !isCancelled.get()) {
                        val emitAudioProgress: (Float, String) -> Unit = { audioRatio, label ->
                            val elapsedNow = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                            val tracked = progressTracker.onAudioStage(audioRatio, elapsedNow)
                            onProgress(
                                RenderProgress(
                                    fraction = tracked.fraction,
                                    currentSourceFrame = sourceFramesProcessed,
                                    estimatedSourceFrames = max(sourceFramesProcessed, estimatedSourceFrames),
                                    generatedOutputFrames = outputFrameCount,
                                    stageLabel = label,
                                    currentFps = (outputFrameCount * 1000f) / elapsedNow.toFloat(),
                                    elapsedMs = elapsedNow,
                                    estimatedRemainingMs = tracked.estimatedRemainingMs,
                                ),
                            )
                        }
                        val audioMerged = if (speedPreset.isFpsBoostOnly) {
                            emitAudioProgress(0f, "Keeping original soundtrack untouched…")
                            runCatching {
                                SlowMoAudioMuxer.muxWithOriginalAudioPassthrough(
                                    context = context,
                                    originalUri = inputUri,
                                    videoOnlyFile = videoTempFile,
                                    finalOutputFile = outputFile,
                                    trimStartMs = trimStartMs,
                                    trimEndMs = trimEndMs,
                                    isCancelled = isCancelled,
                                    onAudioProgress = { ratio ->
                                        emitAudioProgress(ratio, "Syncing original audio & ${outputFps}fps video…")
                                    },
                                )
                            }.getOrDefault(false)
                        } else {
                            emitAudioProgress(0f, "Stretching slow-mo soundtrack…")
                            runCatching {
                                SlowMoAudioMuxer.muxWithSlowMoAudio(
                                    context = context,
                                    originalUri = inputUri,
                                    videoOnlyFile = videoTempFile,
                                    finalOutputFile = outputFile,
                                    trimStartMs = trimStartMs,
                                    trimEndMs = trimEndMs,
                                    speedFactor = speedPreset.factor,
                                    isCancelled = isCancelled,
                                    onAudioProgress = { ratio ->
                                        val label = if (ratio < 0.75f) {
                                            "Stretching slow-mo soundtrack…"
                                        } else {
                                            "Syncing soundtrack & video…"
                                        }
                                        emitAudioProgress(ratio, label)
                                    },
                                )
                            }.getOrDefault(false)
                        }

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

                    val finalizeElapsedMs = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                    val finalizeTracked = progressTracker.onFinalizing(finalizeElapsedMs)
                    onProgress(
                        RenderProgress(
                            fraction = finalizeTracked.fraction,
                            currentSourceFrame = sourceFramesProcessed,
                            estimatedSourceFrames = max(sourceFramesProcessed, estimatedSourceFrames),
                            generatedOutputFrames = outputFrameCount,
                            stageLabel = "Saving MP4 & preview thumbnail…",
                            currentFps = (outputFrameCount * 1000f) / finalizeElapsedMs.toFloat(),
                            elapsedMs = finalizeElapsedMs,
                            estimatedRemainingMs = finalizeTracked.estimatedRemainingMs,
                        ),
                    )

                    val thumbPath = MediaExportHelper.saveThumbnailForVideo(context, outputFile, thumbnailFile)
                    val outputDurationMs = ((outputFrameCount.toLong() * 1000L) / outputFps.toLong()).coerceAtLeast(300L)
                    val totalElapsedMs = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                    val avgRenderFps = (outputFrameCount * 1000f) / totalElapsedMs.toFloat()

                    val doneTracked = progressTracker.onCompleted()
                    onProgress(
                        RenderProgress(
                            fraction = doneTracked.fraction,
                            currentSourceFrame = sourceFramesProcessed,
                            estimatedSourceFrames = max(sourceFramesProcessed, estimatedSourceFrames),
                            generatedOutputFrames = outputFrameCount,
                            stageLabel = "Purr-fect! Ready to watch ✨",
                            currentFps = avgRenderFps,
                            elapsedMs = totalElapsedMs,
                            estimatedRemainingMs = doneTracked.estimatedRemainingMs,
                        ),
                    )

                    // Brief visual completion beat so the animated paw visibly finishes gliding to 100%
                    if (!isCancelled.get()) {
                        delay(450L)
                    }

                    RenderResult(
                        outputFilePath = outputFile.absolutePath,
                        thumbnailPath = thumbPath,
                        outputWidth = targetWidth,
                        outputHeight = targetHeight,
                        fps = outputFps,
                        originalTrimDurationMs = trimDurationMs,
                        outputDurationMs = outputDurationMs,
                        totalOutputFrames = outputFrameCount,
                        renderElapsedMs = totalElapsedMs,
                        averageRenderFps = avgRenderFps,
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
                    if (muxerStarted) {
                        muxerStarted = false
                        if (muxerSamplesWritten > 0) {
                            runCatching { muxer?.stop() }
                        }
                    }
                    runCatching { muxer?.release() }
                }
            }
        } finally {
            runCatching { eglDispatcher.close() }
        }
    }

    private data class ResolvedDimensions(
        val workWidth: Int,
        val workHeight: Int,
        val targetWidth: Int,
        val targetHeight: Int,
    )

    /**
     * Queries the device's real H.264 hardware encoder capabilities so Original/Full HD preserves
     * exact native dimensions (e.g., 1920×1080 without 16px distortion) while smoothly fitting
     * oversized 4K clips if a mid-range device hardware encoder caps lower.
     */
    private fun resolveHardwareSafeDimensions(
        encoder: MediaCodec,
        rawWidth: Int,
        rawHeight: Int,
        rotation: Int,
        outputQuality: OutputQualityPreset,
    ): ResolvedDimensions {
        val videoCaps = runCatching {
            encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull()

        val alignW = (videoCaps?.widthAlignment ?: 2).coerceIn(2, 16)
        val alignH = (videoCaps?.heightAlignment ?: 2).coerceIn(2, 16)
        val alignment = max(alignW, alignH)
        val rotated = rotation == 90 || rotation == 270

        val hwMaxLong = if (videoCaps != null) {
            max(videoCaps.supportedWidths.upper, videoCaps.supportedHeights.upper).coerceAtLeast(720)
        } else {
            Int.MAX_VALUE
        }

        var (workW, workH) = OutputResolutionHelper.resolveWorkingDimensions(
            rawWidth = rawWidth,
            rawHeight = rawHeight,
            preset = outputQuality,
            alignment = alignment,
            maxHardwareLongSide = hwMaxLong,
        )
        var targetW = if (rotated) workH else workW
        var targetH = if (rotated) workW else workH

        // Verify hardware encoder accepts exact (targetW, targetH); if not, gracefully step down
        if (videoCaps != null && !videoCaps.isSizeSupported(targetW, targetH)) {
            val fallbackCaps = listOf(1920, 1440, 1280, 960, 720)
            for (cap in fallbackCaps) {
                if (cap >= max(workW, workH)) continue
                val (candW, candH) = OutputResolutionHelper.resolveWorkingDimensions(
                    rawWidth = rawWidth,
                    rawHeight = rawHeight,
                    preset = outputQuality,
                    alignment = max(alignment, 16),
                    maxHardwareLongSide = cap,
                )
                val candTargetW = if (rotated) candH else candW
                val candTargetH = if (rotated) candW else candH
                if (videoCaps.isSizeSupported(candTargetW, candTargetH)) {
                    workW = candW
                    workH = candH
                    targetW = candTargetW
                    targetH = candTargetH
                    break
                }
            }
        }

        return ResolvedDimensions(
            workWidth = workW,
            workHeight = workH,
            targetWidth = targetW,
            targetHeight = targetH,
        )
    }

    /**
     * Queries the device's hardware H.264 encoder for the maximum supported frame rate at
     * `(targetWidth, targetHeight)` so 60 fps and 120 fps boosts stay crash-free across devices.
     */
    private fun resolveHardwareSafeFps(
        encoder: MediaCodec,
        targetWidth: Int,
        targetHeight: Int,
        sourceFps: Int,
        targetFpsPreset: TargetFpsPreset,
    ): Int {
        val desired = targetFpsPreset.resolveTargetFps(sourceFps = sourceFps, maxHardwareFps = 120)
        val videoCaps = runCatching {
            encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull() ?: return desired.coerceIn(15, 60)

        val maxSupported = runCatching {
            val rateRange = videoCaps.getSupportedFrameRatesFor(targetWidth, targetHeight)
            rateRange.upper.toInt().coerceIn(24, 120)
        }.getOrElse {
            runCatching { videoCaps.supportedFrameRates.upper.coerceIn(24, 120) }.getOrDefault(60)
        }

        val resolved = FrameRateScheduler.resolveSafeOutputFps(
            sourceFps = sourceFps,
            preset = targetFpsPreset,
            maxHardwareFps = maxSupported,
        )
        if (resolved < desired) {
            Log.i(TAG, "Hardware H.264 encoder caps ${targetWidth}×${targetHeight} at ${resolved}fps (requested ${desired}fps)")
        }
        return resolved
    }

    private fun configureEncoderSafely(
        encoder: MediaCodec,
        targetWidth: Int,
        targetHeight: Int,
        bitRate: Int,
        fps: Int,
        preferHighProfile: Boolean,
        useBt709: Boolean,
    ) {
        fun buildFormat(withHighProfile: Boolean): MediaFormat =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetWidth, targetHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching { setInteger(MediaFormat.KEY_PRIORITY, 1) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching {
                        setInteger(
                            MediaFormat.KEY_COLOR_STANDARD,
                            if (useBt709) MediaFormat.COLOR_STANDARD_BT709 else MediaFormat.COLOR_STANDARD_BT601_NTSC,
                        )
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    }
                }
                if (withHighProfile) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                    setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
                }
            }

        if (preferHighProfile) {
            val configuredHigh = runCatching {
                encoder.configure(buildFormat(withHighProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                true
            }.getOrDefault(false)
            if (configuredHigh) return
        }

        encoder.configure(buildFormat(withHighProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    }

    private fun detectUseBt709(inFormat: MediaFormat, rawWidth: Int, rawHeight: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && inFormat.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
            val std = runCatching { inFormat.getInteger(MediaFormat.KEY_COLOR_STANDARD) }.getOrNull()
            if (std == MediaFormat.COLOR_STANDARD_BT709) return true
            if (std == MediaFormat.COLOR_STANDARD_BT601_NTSC || std == MediaFormat.COLOR_STANDARD_BT601_PAL) {
                return false
            }
        }
        return max(rawWidth, rawHeight) >= 1280
    }

    /**
     * High-throughput planar YUV420 extractor with zero per-pixel JNI boundary calls:
     * - Copies raw Y, U, V bytes using bulk row reads into reusable Kotlin/Direct buffers
     *   (2.6× smaller than RGBA and completely avoids CPU YUV→RGB arithmetic).
     * - Simultaneously populates the tiny `baseGrayW × baseGrayH` luma grid for [DenseOpticalFlow].
     */
    private class FastPlanarYuvExtractor(
        private val dstW: Int,
        private val dstH: Int,
        private val baseGrayW: Int,
        private val baseGrayH: Int,
    ) {
        private val chromaW = (dstW / 2).coerceAtLeast(1)
        private val chromaH = (dstH / 2).coerceAtLeast(1)

        val yDirectBuf: ByteBuffer = ByteBuffer.allocateDirect(dstW * dstH)
        val uDirectBuf: ByteBuffer = ByteBuffer.allocateDirect(chromaW * chromaH)
        val vDirectBuf: ByteBuffer = ByteBuffer.allocateDirect(chromaW * chromaH)

        private val yBytes = ByteArray(dstW * dstH)
        private val uBytes = ByteArray(chromaW * chromaH)
        private val vBytes = ByteArray(chromaW * chromaH)

        private var rowScratch = ByteArray(4096)

        // Precomputed base-grid sampling coordinates on the dstW x dstH Y plane
        private val baseGrayMapX = IntArray(baseGrayW) { bx ->
            ((bx * dstW) / baseGrayW).coerceIn(0, dstW - 1)
        }
        private val baseGrayMapY = IntArray(baseGrayH) { by ->
            ((by * dstH) / baseGrayH).coerceIn(0, dstH - 1)
        }

        // Cached scale LUTs when source crop dimensions differ from dstW x dstH
        private var cachedSrcW = -1
        private var cachedSrcH = -1
        private var lumaScaleX = IntArray(0)
        private var chromaScaleX = IntArray(0)

        fun extractInto(image: Image, outBaseGray: FloatArray) {
            val crop = image.cropRect
            val srcW = crop.width().coerceAtLeast(2)
            val srcH = crop.height().coerceAtLeast(2)
            val cropLeft = crop.left
            val cropTop = crop.top

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val sameSize = srcW == dstW && srcH == dstH
            if (!sameSize && (cachedSrcW != srcW || cachedSrcH != srcH)) {
                cachedSrcW = srcW
                cachedSrcH = srcH
                lumaScaleX = IntArray(dstW) { dx -> ((dx * srcW) / dstW).coerceIn(0, srcW - 1) }
                val srcChromaW = (srcW / 2).coerceAtLeast(1)
                chromaScaleX = IntArray(chromaW) { dx -> ((dx * srcChromaW) / chromaW).coerceIn(0, srcChromaW - 1) }
            }

            // 1. Extract Y plane
            extractPlane(
                planeBuf = yPlane.buffer,
                rowStride = yPlane.rowStride,
                pixStride = yPlane.pixelStride,
                cropLeft = cropLeft,
                cropTop = cropTop,
                srcW = srcW,
                srcH = srcH,
                dstW = dstW,
                dstH = dstH,
                outBytes = yBytes,
                sameSize = sameSize,
                scaleXMap = lumaScaleX,
            )

            // 2. Extract U & V planes (half resolution)
            val srcChromaW = (srcW / 2).coerceAtLeast(1)
            val srcChromaH = (srcH / 2).coerceAtLeast(1)
            val uvCropLeft = cropLeft shr 1
            val uvCropTop = cropTop shr 1

            extractPlane(
                planeBuf = uPlane.buffer,
                rowStride = uPlane.rowStride,
                pixStride = uPlane.pixelStride,
                cropLeft = uvCropLeft,
                cropTop = uvCropTop,
                srcW = srcChromaW,
                srcH = srcChromaH,
                dstW = chromaW,
                dstH = chromaH,
                outBytes = uBytes,
                sameSize = sameSize,
                scaleXMap = chromaScaleX,
            )
            extractPlane(
                planeBuf = vPlane.buffer,
                rowStride = vPlane.rowStride,
                pixStride = vPlane.pixelStride,
                cropLeft = uvCropLeft,
                cropTop = uvCropTop,
                srcW = srcChromaW,
                srcH = srcChromaH,
                dstW = chromaW,
                dstH = chromaH,
                outBytes = vBytes,
                sameSize = sameSize,
                scaleXMap = chromaScaleX,
            )

            // 3. Bulk-copy packed planes into direct ByteBuffers (3 single bulk JNI puts)
            yDirectBuf.clear()
            yDirectBuf.put(yBytes)
            yDirectBuf.position(0)

            uDirectBuf.clear()
            uDirectBuf.put(uBytes)
            uDirectBuf.position(0)

            vDirectBuf.clear()
            vDirectBuf.put(vBytes)
            vDirectBuf.position(0)

            // 4. Sample compact base-grid Luma (~24k floats) directly from yBytes for DenseOpticalFlow
            var gIdx = 0
            for (by in 0 until baseGrayH) {
                val yRow = baseGrayMapY[by] * dstW
                for (bx in 0 until baseGrayW) {
                    outBaseGray[gIdx++] = (yBytes[yRow + baseGrayMapX[bx]].toInt() and 0xFF).toFloat()
                }
            }
        }

        private fun extractPlane(
            planeBuf: ByteBuffer,
            rowStride: Int,
            pixStride: Int,
            cropLeft: Int,
            cropTop: Int,
            srcW: Int,
            srcH: Int,
            dstW: Int,
            dstH: Int,
            outBytes: ByteArray,
            sameSize: Boolean,
            scaleXMap: IntArray,
        ) {
            val dup = planeBuf.duplicate()
            val limit = dup.limit()
            val neededRowBytes = ((srcW - 1) * pixStride + 1).coerceAtLeast(1)
            if (rowScratch.size < neededRowBytes) {
                rowScratch = ByteArray(neededRowBytes)
            }

            if (sameSize && pixStride == 1) {
                // Ultra-fast native-resolution planar copy: 1 bulk ByteBuffer.get per row!
                for (dy in 0 until dstH) {
                    val srcPos = (cropTop + dy) * rowStride + cropLeft
                    val avail = (limit - srcPos).coerceIn(0, dstW)
                    if (avail > 0) {
                        dup.position(srcPos)
                        dup.get(outBytes, dy * dstW, avail)
                    }
                }
            } else if (sameSize) {
                // Ultra-fast native-resolution semi-planar NV12/NV21 (pixStride == 2) copy
                for (dy in 0 until dstH) {
                    val srcPos = (cropTop + dy) * rowStride + cropLeft * pixStride
                    val avail = (limit - srcPos).coerceIn(0, neededRowBytes)
                    if (avail <= 0) continue
                    dup.position(srcPos)
                    dup.get(rowScratch, 0, avail)
                    val dstRow = dy * dstW
                    var sOff = 0
                    for (dx in 0 until dstW) {
                        outBytes[dstRow + dx] = if (sOff < avail) rowScratch[sOff] else rowScratch[avail - 1]
                        sOff += pixStride
                    }
                }
            } else {
                // Downscaled path (Compact / Full HD on 4K source): 1 bulk read per sampled row
                for (dy in 0 until dstH) {
                    val sy = cropTop + ((dy * srcH) / dstH).coerceIn(0, srcH - 1)
                    val srcPos = sy * rowStride + cropLeft * pixStride
                    val avail = (limit - srcPos).coerceIn(0, neededRowBytes)
                    if (avail <= 0) continue
                    dup.position(srcPos)
                    dup.get(rowScratch, 0, avail)
                    val dstRow = dy * dstW
                    if (pixStride == 1) {
                        for (dx in 0 until dstW) {
                            val idx = scaleXMap[dx]
                            outBytes[dstRow + dx] = if (idx < avail) rowScratch[idx] else rowScratch[avail - 1]
                        }
                    } else {
                        for (dx in 0 until dstW) {
                            val idx = scaleXMap[dx] * pixStride
                            outBytes[dstRow + dx] = if (idx < avail) rowScratch[idx] else rowScratch[avail - 1]
                        }
                    }
                }
            }
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }
}

class RenderCancelledException : Exception("Slow-motion render cancelled by user")

/**
 * Lightweight optional audio slow-motion stretcher: decodes trimmed source audio to 16-bit PCM,
 * applies linear sample stretching for classic slow-motion sound, encodes AAC, and remuxes
 * cleanly with the rendered slow-motion video track.
 */
object SlowMoAudioMuxer {

    /**
     * Bit-exact 1× original audio passthrough remuxer for FPS Boost mode.
     * Copies compressed trimmed audio packets directly alongside the interpolated high-FPS video
     * with zero decode/re-encode overhead and exact original audio quality and pitch.
     */
    fun muxWithOriginalAudioPassthrough(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        isCancelled: AtomicBoolean,
        onAudioProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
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
            val audioFormat = audioExtractor.getTrackFormat(aTrack)

            val startUs = trimStartMs * 1000L
            val endUs = trimEndMs * 1000L
            if (startUs > 0L) {
                audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            muxer = MediaMuxer(finalOutputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val copyBuf = ByteBuffer.allocateDirect(512 * 1024)
            val info = MediaCodec.BufferInfo()
            var videoSamples = 0
            while (true) {
                if (isCancelled.get()) return false
                copyBuf.clear()
                val size = videoExtractor.readSampleData(copyBuf, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = videoExtractor.sampleTime
                info.flags = videoExtractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                muxer.writeSampleData(muxVideoTrack, copyBuf, info)
                videoSamples++
                videoExtractor.advance()
            }
            if (videoSamples == 0) return false
            onAudioProgress?.invoke(0.55f)

            var audioOriginUs = -1L
            var lastAudioPtsUs = -1L
            while (true) {
                if (isCancelled.get()) return false
                copyBuf.clear()
                val size = audioExtractor.readSampleData(copyBuf, 0)
                val sampleTimeUs = audioExtractor.sampleTime
                if (size < 0 || sampleTimeUs > endUs) break
                if (sampleTimeUs >= startUs - 5_000L) {
                    if (audioOriginUs < 0L) audioOriginUs = sampleTimeUs
                    val shiftedPts = (sampleTimeUs - audioOriginUs).coerceAtLeast(lastAudioPtsUs + 1L)
                    lastAudioPtsUs = shiftedPts
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = shiftedPts
                    info.flags = audioExtractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                    muxer.writeSampleData(muxAudioTrack, copyBuf, info)
                }
                audioExtractor.advance()
            }

            muxerStarted = false
            muxer.stop()
            muxer.release()
            muxer = null
            onAudioProgress?.invoke(1.0f)
            true
        } catch (t: Throwable) {
            Log.w("SlowMoAudioMuxer", "Original audio passthrough skipped: ${t.message}")
            false
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            if (muxerStarted) {
                muxerStarted = false
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    fun muxWithSlowMoAudio(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        speedFactor: Float,
        isCancelled: AtomicBoolean,
        onAudioProgress: ((Float) -> Unit)? = null,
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

            // 1. Decode trimmed audio to PCM shorts (bounded to max ~30s of original audio)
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
            onAudioProgress?.invoke(0.30f)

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
            onAudioProgress?.invoke(0.55f)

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
                            val cleanFlags = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                            val infoCopy = MediaCodec.BufferInfo().apply {
                                set(0, copy.size, encInfo.presentationTimeUs, cleanFlags)
                            }
                            encodedAudioPackets.add(copy to infoCopy)
                        }
                        audioEncoder.releaseOutputBuffer(outIdx, false)
                        if (eos) encOutputDone = true
                    }
                }
            }

            if (audioOutFormat == null || encodedAudioPackets.isEmpty()) return false
            onAudioProgress?.invoke(0.80f)

            muxer = MediaMuxer(finalOutputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioOutFormat)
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
                vInfo.flags = videoExtractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                muxer.writeSampleData(muxVideoTrack, copyBuf, vInfo)
                videoExtractor.advance()
            }

            // Write stretched audio packets
            for ((bytes, info) in encodedAudioPackets) {
                muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(bytes), info)
            }
            muxerStarted = false
            muxer.stop()
            muxer.release()
            muxer = null
            onAudioProgress?.invoke(1.0f)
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
            if (muxerStarted) {
                muxerStarted = false
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }
}
