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
 * Primary 100% Pure GPU Zero-Copy pipeline:
 * 1. Decodes trimmed video frames via MediaExtractor + MediaCodec directly onto a GPU
 *    `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES` backed by `HardwareBuffer`) — zero CPU frame copies.
 * 2. Preserves native resolution (or chosen [OutputQualityPreset]) guarded by the device's real
 *    hardware H.264 `VideoCapabilities` so 1080p/4K videos keep crisp quality without crashing.
 * 3. Runs Ping-Pong full-res upright RGBA8 FBO ingestion, multi-scale `GL_R8` luma pyramid
 *    construction, coarse-to-fine GPU Lucas-Kanade optical flow (`RG16F` or `RGBA8`), luma-guided
 *    bilateral smoothing, and occlusion-aware bidirectional warping 100% on GPU inside
 *    [ZeroCopyGpuEngine], outputting directly into the hardware H.264 encoder Surface.
 * 4. Automatically falls back to the proven planar YUV420 ByteBuffer + multi-core
 *    [DenseOpticalFlow] + [EglWarpingRenderer] path if any vintage or software codec rejects
 *    `SurfaceTexture` decoding.
 * 5. Optionally time-stretches trimmed audio PCM and muxes into the final MP4.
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
        customTargetFps: Int? = null,
        engineMode: RenderEngineMode = RenderEngineMode.HYBRID_CPU_GPU,
        gpuThermalMode: GpuThermalMode = GpuThermalMode.SMART_THERMAL,
        muteAudio: Boolean,
        preserveSubtitles: Boolean = true,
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
                var targetFile = outputFile

                var extractor: MediaExtractor? = null
                var decoder: MediaCodec? = null
                var encoder: MediaCodec? = null
                var muxer: MediaMuxer? = null
                var zeroCopyEngine: ZeroCopyGpuEngine? = null
                var renderer: EglWarpingRenderer? = null
                var muxerStarted = false
                var muxerSamplesWritten = 0

                try {
                    extractor = MediaExtractor().apply { setDataSource(context, inputUri, null) }
                    val videoTrackIndex = findTrack(extractor, "video/")
                        ?: throw IllegalStateException("No video track found in selected file.")
                    val containerMeta = MediaExportHelper.inspectContainerMetadata(context, inputUri)
                    var audioTrackCount = 0
                    var firstAudioMime: String? = null
                    var extractorSubtitleCount = 0
                    for (i in 0 until extractor.trackCount) {
                        val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                        when {
                            m.startsWith("audio/") -> {
                                if (firstAudioMime == null) firstAudioMime = m
                                audioTrackCount++
                            }
                            SubtitleTrackConverter.isSupportedTextSubtitleMime(m) -> {
                                extractorSubtitleCount++
                            }
                        }
                    }
                    val subtitleTrackCount = max(
                        extractorSubtitleCount,
                        containerMeta?.textSubtitleTracks?.size ?: 0,
                    )
                    val hasNamedAudioMetadata = containerMeta?.audioTracks?.any {
                        !it.name.isNullOrBlank() || !it.languageBcp47.isNullOrBlank()
                    } == true
                    val willIncludeAudio = !muteAudio && audioTrackCount > 0
                    val willIncludeSubtitles = preserveSubtitles && subtitleTrackCount > 0
                    val willRemuxTracks = willIncludeAudio || willIncludeSubtitles
                    if (willRemuxTracks) {
                        targetFile = videoTempFile
                    }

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
                            }.coerceIn(15, 240)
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
                    val requestedFps = targetFpsPreset.resolveTargetFps(
                        sourceFps = sourceFps,
                        maxHardwareFps = TargetFpsPreset.MAX_CUSTOM_FPS,
                        customTargetFps = customTargetFps,
                    )
                    val candidateFps = resolveHardwareSafeFps(
                        encoder = encoder,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        sourceFps = sourceFps,
                        targetFpsPreset = targetFpsPreset,
                        customTargetFps = customTargetFps,
                    )

                    // Configure H.264 encoder BEFORE creating FrameRateScheduler so if hardware
                    // rejects 240fps/120fps at sharp resolution, we step FPS down gracefully while
                    // preserving resolution and matching FrameRateScheduler to the exact encoder FPS.
                    val outputFps = configureEncoderSafely(
                        encoder = encoder,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        candidateFps = candidateFps,
                        outputQuality = outputQuality,
                        sourceBitRate = sourceBitRate,
                        preferHighProfile = outputQuality != OutputQualityPreset.COMPACT,
                        useBt709 = useBt709,
                    )
                    if (outputFps < requestedFps) {
                        Log.i(
                            TAG,
                            "Resolution-first FPS cap active at ${targetWidth}×${targetHeight}: requested ${requestedFps}fps → achieved ${outputFps}fps",
                        )
                    }

                    val trimDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(300L)
                    val estimatedSourceFrames = max(2, ((trimDurationMs / 1000.0) * sourceFps).roundToInt())
                    val frameScheduler = FrameRateScheduler(
                        speedFactor = speedPreset.factor,
                        targetFps = outputFps,
                    )
                    val zeroFlowField = FlowField(width = 2, height = 2, data = FloatArray(8))
                    val progressTracker = RenderProgressTracker(
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        includeAudioStage = willRemuxTracks,
                    )

                    val encoderInputSurface = encoder.createInputSurface()
                    encoder.start()

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        runCatching { inFormat.setInteger(MediaFormat.KEY_PRIORITY, 1) }
                    }

                    // Zero-Copy GPU mode: MediaCodec Surface → OES → On-GPU LK Flow & Warp → Encoder Surface
                    // (automatically falls back to Hybrid CPU+GPU if a device/clip rejects Surface decoding)
                    val zeroCopyInitialized = if (engineMode == RenderEngineMode.ZERO_COPY_GPU) {
                        runCatching {
                            val engine = ZeroCopyGpuEngine(
                                encoderSurface = encoderInputSurface,
                                targetWidth = targetWidth,
                                targetHeight = targetHeight,
                                containerRotationDegrees = rotation,
                                useBt709 = useBt709,
                                smoothnessPreset = smoothnessPreset,
                            )
                            zeroCopyEngine = engine
                            decoder = MediaCodec.createDecoderByType(mime).apply {
                                configure(inFormat, engine.decodeSurface, null, 0)
                                start()
                            }
                            true
                        }.onFailure { err ->
                            Log.w(TAG, "Zero-Copy GPU init unavailable on this device/clip; falling back to Hybrid CPU+GPU", err)
                            runCatching { decoder?.stop() }
                            runCatching { decoder?.release() }
                            decoder = null
                            runCatching { zeroCopyEngine?.release() }
                            zeroCopyEngine = null
                        }.getOrDefault(false)
                    } else {
                        false
                    }

                    // Hybrid (CPU+GPU) mode (or automatic safe fallback): Planar YUV420 + multi-core DIS flow + GLES 3.0 warp
                    if (!zeroCopyInitialized) {
                        inFormat.setInteger(
                            MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                        )
                        decoder = MediaCodec.createDecoderByType(mime).apply {
                            configure(inFormat, null, null, 0)
                            start()
                        }
                        renderer = EglWarpingRenderer(
                            encoderSurface = encoderInputSurface,
                            srcWidth = workWidth,
                            srcHeight = workHeight,
                            targetWidth = targetWidth,
                            targetHeight = targetHeight,
                            rotationDegrees = rotation,
                            useBt709 = useBt709,
                        )
                    }

                    val activeDecoder = checkNotNull(decoder) { "Video decoder failed to initialize." }

                    var muxerTrackIdx = -1
                    var muxerOutputFormat: MediaFormat? = null
                    var firstRawVideoPtsUs = -1L
                    var lastMuxedVideoPtsUs = -1L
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
                                        muxerOutputFormat = enc.outputFormat
                                    }
                                }
                                idx >= 0 -> {
                                    val isEosFlag = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                    val isCodecConfig = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                    val isKeyFrame = (encInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                    val outBuf = enc.getOutputBuffer(idx)
                                    if (outBuf != null && encInfo.size > 0 && !isCodecConfig) {
                                        // Start MediaMuxer lazily on the first real keyframe so
                                        // MPEG4Writer always opens with valid SPS/PPS + IDR sync at t=0.
                                        if (!muxerStarted && !isKeyFrame) {
                                            enc.releaseOutputBuffer(idx, false)
                                            if (isEosFlag) break
                                            continue
                                        }
                                        if (!muxerStarted) {
                                            val fmt = muxerOutputFormat ?: enc.outputFormat
                                            val mx = MediaMuxer(
                                                targetFile.absolutePath,
                                                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                                            )
                                            muxer = mx
                                            muxerTrackIdx = mx.addTrack(fmt)
                                            mx.start()
                                            muxerStarted = true
                                        }
                                        val mx = muxer
                                        if (mx != null && muxerStarted) {
                                            outBuf.position(encInfo.offset)
                                            outBuf.limit(encInfo.offset + encInfo.size)
                                            if (firstRawVideoPtsUs < 0L) {
                                                firstRawVideoPtsUs = encInfo.presentationTimeUs
                                            }
                                            val normalizedPts = (encInfo.presentationTimeUs - firstRawVideoPtsUs).coerceAtLeast(0L)
                                            val safePts = normalizedPts.coerceAtLeast(
                                                if (lastMuxedVideoPtsUs < 0L) 0L else lastMuxedVideoPtsUs + 1L,
                                            )
                                            lastMuxedVideoPtsUs = safePts
                                            val cleanFlags = if (isKeyFrame) {
                                                MediaCodec.BUFFER_FLAG_KEY_FRAME
                                            } else {
                                                0
                                            }
                                            writeInfo.set(encInfo.offset, encInfo.size, safePts, cleanFlags)
                                            mx.writeSampleData(muxerTrackIdx, outBuf, writeInfo)
                                            muxerSamplesWritten++
                                        }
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

                    // Only allocate CPU YUV/flow staging buffers when using the fallback path!
                    // In 100% Pure GPU Zero-Copy mode, zero bytes of video pixels touch CPU RAM.
                    val fallbackFlowWorkspace = if (zeroCopyEngine == null) {
                        FlowWorkspace(workWidth, workHeight, smoothnessPreset)
                    } else {
                        null
                    }
                    var prevBaseGray = if (fallbackFlowWorkspace != null) {
                        FloatArray(fallbackFlowWorkspace.baseW * fallbackFlowWorkspace.baseH)
                    } else {
                        FloatArray(0)
                    }
                    var currBaseGray = if (fallbackFlowWorkspace != null) {
                        FloatArray(fallbackFlowWorkspace.baseW * fallbackFlowWorkspace.baseH)
                    } else {
                        FloatArray(0)
                    }
                    val yuvExtractor = if (fallbackFlowWorkspace != null) {
                        FastPlanarYuvExtractor(
                            dstW = workWidth,
                            dstH = workHeight,
                            baseGrayW = fallbackFlowWorkspace.baseW,
                            baseGrayH = fallbackFlowWorkspace.baseH,
                        )
                    } else {
                        null
                    }

                    var hasPrevFrame = false
                    var firstVideoSrcPtsUs = -1L
                    var lastVideoSrcPtsUs = -1L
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
                    val thermalMonitor = if (zeroCopyEngine != null) {
                        ZeroCopyThermalMonitor(context = context, mode = gpuThermalMode)
                    } else {
                        null
                    }
                    val engineWarmupLabel = if (zeroCopyEngine != null) {
                        "Warming up ${targetWidth}×${targetHeight} · ${outputFps}fps Zero-Copy GPU (${gpuThermalMode.displayName})…"
                    } else {
                        "Warming up ${targetWidth}×${targetHeight} · ${outputFps}fps Hybrid (CPU+GPU)…"
                    }

                    onProgress(
                        RenderProgress(
                            fraction = 0f,
                            currentSourceFrame = 0,
                            estimatedSourceFrames = estimatedSourceFrames,
                            generatedOutputFrames = 0,
                            stageLabel = engineWarmupLabel,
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
                            val inIndex = activeDecoder.dequeueInputBuffer(10_000L)
                            if (inIndex >= 0) {
                                val inBuffer = activeDecoder.getInputBuffer(inIndex)
                                if (inBuffer != null) {
                                    val sampleSize = extractor.readSampleData(inBuffer, 0)
                                    val sampleTimeUs = extractor.sampleTime
                                    if (sampleSize < 0 || sampleTimeUs > endUs + 500_000L) {
                                        activeDecoder.queueInputBuffer(
                                            inIndex, 0, 0, 0L,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                        )
                                        inputDone = true
                                    } else {
                                        activeDecoder.queueInputBuffer(inIndex, 0, sampleSize, sampleTimeUs, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                        }

                        // Retrieve decoded frames
                        val outIndex = activeDecoder.dequeueOutputBuffer(decInfo, 10_000L)
                        if (outIndex >= 0) {
                            val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            val ptsUs = decInfo.presentationTimeUs
                            val inTrimRange = decInfo.size > 0 && ptsUs >= startUs - 5_000L && ptsUs <= endUs + 5_000L
                            val activeZeroCopy = zeroCopyEngine

                            if (activeZeroCopy != null) {
                                if (inTrimRange) {
                                    // Render directly into GPU HardwareBuffer/SurfaceTexture (0 CPU copies!)
                                    activeDecoder.releaseOutputBuffer(outIndex, true)

                                    if (!hasPrevFrame) {
                                        firstVideoSrcPtsUs = ptsUs
                                        lastVideoSrcPtsUs = ptsUs
                                        val firstFrame = frameScheduler.onFirstSourceFrame(ptsUs)
                                        activeZeroCopy.ingestFirstFrame()
                                        activeZeroCopy.renderFrameToEncoder(
                                            t = firstFrame.t,
                                            presentationTimeUs = firstFrame.presentationTimeUs,
                                        )
                                        outputFrameCount++
                                        drainEncoder(endOfStream = false)
                                        hasPrevFrame = true
                                        sourceFramesProcessed = 1
                                    } else {
                                        if (isCancelled.get()) throw RenderCancelledException()
                                        if (ptsUs > lastVideoSrcPtsUs) {
                                            lastVideoSrcPtsUs = ptsUs
                                        }

                                        val scheduledFrames = frameScheduler.onNextSourceFrame(ptsUs)
                                        val needsFlow = FrameRateScheduler.requiresOpticalFlow(scheduledFrames)

                                        activeZeroCopy.ingestNextFrameAndComputeFlow(computeFlow = needsFlow)

                                        for (scheduled in scheduledFrames) {
                                            if (isCancelled.get()) throw RenderCancelledException()
                                            activeZeroCopy.renderFrameToEncoder(
                                                t = scheduled.t,
                                                presentationTimeUs = scheduled.presentationTimeUs,
                                            )
                                            outputFrameCount++
                                            drainEncoder(endOfStream = false)
                                        }
                                        sourceFramesProcessed++
                                    }

                                    val isActivelyCooling = thermalMonitor?.paceAfterSourceFrame(
                                        sourceFrameIndex = sourceFramesProcessed,
                                        isCancelled = isCancelled,
                                    ) == true

                                    val elapsedMs = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                                    val liveFps = (outputFrameCount * 1000f) / elapsedMs.toFloat()
                                    val tracked = progressTracker.onVideoFrame(
                                        ptsUs = ptsUs,
                                        sourceFramesProcessed = sourceFramesProcessed,
                                        estimatedSourceFrames = estimatedSourceFrames,
                                        elapsedMs = elapsedMs,
                                    )
                                    val zcStageLabel = if (isActivelyCooling) {
                                        "Zero-Copy GPU · Cooling gently · Frame $outputFrameCount ($modeBadge)"
                                    } else {
                                        "Zero-Copy GPU · ${targetWidth}×${targetHeight} · Frame $outputFrameCount ($modeBadge)"
                                    }
                                    onProgress(
                                        RenderProgress(
                                            fraction = tracked.fraction,
                                            currentSourceFrame = sourceFramesProcessed,
                                            estimatedSourceFrames = estimatedSourceFrames,
                                            generatedOutputFrames = outputFrameCount,
                                            stageLabel = zcStageLabel,
                                            currentFps = liveFps,
                                            elapsedMs = elapsedMs,
                                            estimatedRemainingMs = tracked.estimatedRemainingMs,
                                        ),
                                    )
                                } else {
                                    // Drop out-of-trim frame without touching GPU or SurfaceTexture
                                    activeDecoder.releaseOutputBuffer(outIndex, false)
                                }
                            } else {
                                // Fallback ByteBuffer YUV420 + multi-core DenseOpticalFlow + EglWarpingRenderer path
                                val fallbackRenderer = checkNotNull(renderer)
                                val fallbackExtractor = checkNotNull(yuvExtractor)
                                val fallbackWorkspace = checkNotNull(fallbackFlowWorkspace)
                                if (inTrimRange) {
                                    val image = activeDecoder.getOutputImage(outIndex)
                                    if (image != null) {
                                        try {
                                            fallbackExtractor.extractInto(image, currBaseGray)
                                        } finally {
                                            image.close()
                                        }

                                        if (!hasPrevFrame) {
                                            firstVideoSrcPtsUs = ptsUs
                                            lastVideoSrcPtsUs = ptsUs
                                            val firstFrame = frameScheduler.onFirstSourceFrame(ptsUs)
                                            fallbackRenderer.uploadFirstFrame(
                                                yBuf = fallbackExtractor.yDirectBuf,
                                                uBuf = fallbackExtractor.uDirectBuf,
                                                vBuf = fallbackExtractor.vDirectBuf,
                                            )
                                            fallbackRenderer.renderFrame(firstFrame.t, firstFrame.presentationTimeUs)
                                            outputFrameCount++
                                            drainEncoder(endOfStream = false)

                                            val tmpGray = prevBaseGray
                                            prevBaseGray = currBaseGray
                                            currBaseGray = tmpGray
                                            hasPrevFrame = true
                                            sourceFramesProcessed = 1
                                        } else {
                                            if (isCancelled.get()) throw RenderCancelledException()
                                            if (ptsUs > lastVideoSrcPtsUs) {
                                                lastVideoSrcPtsUs = ptsUs
                                            }

                                            val scheduledFrames = frameScheduler.onNextSourceFrame(ptsUs)

                                            val flowField = if (FrameRateScheduler.requiresOpticalFlow(scheduledFrames)) {
                                                DenseOpticalFlow.computeFlow(
                                                    prevGray = prevBaseGray,
                                                    currGray = currBaseGray,
                                                    frameWidth = workWidth,
                                                    frameHeight = workHeight,
                                                    preset = smoothnessPreset,
                                                    workspace = fallbackWorkspace,
                                                )
                                            } else {
                                                zeroFlowField
                                            }

                                            fallbackRenderer.advanceAndUploadNextFrame(
                                                yBuf = fallbackExtractor.yDirectBuf,
                                                uBuf = fallbackExtractor.uDirectBuf,
                                                vBuf = fallbackExtractor.vDirectBuf,
                                                flowField = flowField,
                                            )

                                            for (scheduled in scheduledFrames) {
                                                if (isCancelled.get()) throw RenderCancelledException()
                                                fallbackRenderer.renderFrame(scheduled.t, scheduled.presentationTimeUs)
                                                outputFrameCount++
                                                drainEncoder(endOfStream = false)
                                            }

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
                                                stageLabel = "Hybrid (CPU+GPU) · ${targetWidth}×${targetHeight} · Frame $outputFrameCount ($modeBadge)",
                                                currentFps = liveFps,
                                                elapsedMs = elapsedMs,
                                                estimatedRemainingMs = tracked.estimatedRemainingMs,
                                            ),
                                        )
                                    }
                                }
                                activeDecoder.releaseOutputBuffer(outIndex, false)
                            }

                            if (isEos || ptsUs > endUs) {
                                decodeDone = true
                            }
                        }
                    }

                    if (outputFrameCount < 2) {
                        throw IllegalStateException("Not enough frames decoded in the selected trim window.")
                    }

                    drainEncoder(endOfStream = true)

                    // Finalize MediaMuxer cleanly right after encoder EOS drain and before tearing
                    // down MediaCodec/EGL resources so MPEG4Writer flushes its track cleanly.
                    if (muxerStarted) {
                        muxerStarted = false
                        if (muxerSamplesWritten > 0) {
                            runCatching { muxer?.stop() }
                        }
                    }
                    runCatching { muxer?.release() }; muxer = null

                    // Release decoder before releasing SurfaceTexture-backed ZeroCopyGpuEngine
                    runCatching { activeDecoder.stop() }; runCatching { activeDecoder.release() }; decoder = null
                    runCatching { zeroCopyEngine?.release() }; zeroCopyEngine = null
                    runCatching { renderer?.release() }; renderer = null
                    runCatching { encoder.stop() }; runCatching { encoder.release() }; encoder = null
                    runCatching { extractor.release() }; extractor = null

                    // Exact decoded video origin/end timestamps and rendered video duration for
                    // frame-accurate A/V lip-sync across 60 / 120 / 240 fps & VFR clips.
                    val videoOriginPtsUs = if (firstVideoSrcPtsUs >= 0L) firstVideoSrcPtsUs else startUs
                    val videoEndPtsUs = if (lastVideoSrcPtsUs > videoOriginPtsUs) lastVideoSrcPtsUs else endUs
                    val actualVideoDurationUs = frameScheduler.totalScheduledDurationUs
                        .coerceAtLeast((outputFrameCount.toLong() * 1_000_000L) / outputFps.toLong())

                    // Optional multi-track audio & soft tx3g subtitle pass:
                    // - Uses MultiTrackMediaRemuxer whenever subtitles, multiple audio tracks, or
                    //   non-AAC audio codecs (Opus, Vorbis, AC-3, FLAC, etc.) are present.
                    // - Uses fast native MediaMuxer (SlowMoAudioMuxer) for simple single-AAC clips,
                    //   with clean fallback so exports never fail.
                    var audioDroppedWarning = false
                    if (willRemuxTracks && !isCancelled.get()) {
                        val emitTrackProgress: (Float, String) -> Unit = { ratio, label ->
                            val elapsedNow = (System.currentTimeMillis() - renderStartMs).coerceAtLeast(1L)
                            val tracked = progressTracker.onAudioStage(ratio, elapsedNow)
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

                        val remuxTiers = AudioRemuxStrategy.planTiers(
                            willIncludeAudio = willIncludeAudio,
                            willIncludeSubtitles = willIncludeSubtitles,
                            audioTrackCount = audioTrackCount,
                            firstAudioMime = firstAudioMime,
                            hasNamedAudioMetadata = hasNamedAudioMetadata,
                            isFpsBoostOnly = speedPreset.isFpsBoostOnly,
                        )

                        var merged = false
                        for (tier in remuxTiers) {
                            if (merged || isCancelled.get()) break
                            merged = when (tier) {
                                AudioRemuxStrategy.RemuxTier.MULTI_TRACK_MP4 -> {
                                    emitTrackProgress(0f, "Preparing audio & subtitle tracks…")
                                    runCatching {
                                        MultiTrackMediaRemuxer.remux(
                                            context = context,
                                            originalUri = inputUri,
                                            videoOnlyFile = videoTempFile,
                                            finalOutputFile = outputFile,
                                            videoOriginPtsUs = videoOriginPtsUs,
                                            videoEndPtsUs = videoEndPtsUs,
                                            actualVideoDurationUs = actualVideoDurationUs,
                                            speedFactor = speedPreset.factor,
                                            includeAudio = willIncludeAudio,
                                            includeSubtitles = willIncludeSubtitles,
                                            isCancelled = isCancelled,
                                            onProgress = emitTrackProgress,
                                        )
                                    }.getOrDefault(false)
                                }
                                AudioRemuxStrategy.RemuxTier.NATIVE_AAC_PASSTHROUGH -> {
                                    emitTrackProgress(0f, "Keeping original soundtrack in sync…")
                                    runCatching {
                                        SlowMoAudioMuxer.muxWithOriginalAudioPassthrough(
                                            context = context,
                                            originalUri = inputUri,
                                            videoOnlyFile = videoTempFile,
                                            finalOutputFile = outputFile,
                                            videoOriginPtsUs = videoOriginPtsUs,
                                            actualVideoDurationUs = actualVideoDurationUs,
                                            isCancelled = isCancelled,
                                            onAudioProgress = { ratio ->
                                                emitTrackProgress(ratio, "Frame-locking audio & ${outputFps}fps video…")
                                            },
                                        )
                                    }.getOrDefault(false)
                                }
                                AudioRemuxStrategy.RemuxTier.UNIVERSAL_AAC_TRANSCODE -> {
                                    emitTrackProgress(0f, "Transcoding soundtrack to AAC…")
                                    runCatching {
                                        SlowMoAudioMuxer.muxWithTranscodedAacAudio(
                                            context = context,
                                            originalUri = inputUri,
                                            videoOnlyFile = videoTempFile,
                                            finalOutputFile = outputFile,
                                            videoOriginPtsUs = videoOriginPtsUs,
                                            videoEndPtsUs = videoEndPtsUs,
                                            actualVideoDurationUs = actualVideoDurationUs,
                                            isCancelled = isCancelled,
                                            onAudioProgress = { ratio ->
                                                val label = if (ratio < 0.75f) {
                                                    "Transcoding soundtrack to AAC…"
                                                } else {
                                                    "Frame-locking AAC audio & ${outputFps}fps video…"
                                                }
                                                emitTrackProgress(ratio, label)
                                            },
                                        )
                                    }.getOrDefault(false)
                                }
                                AudioRemuxStrategy.RemuxTier.NATIVE_SLOWMO_STRETCH -> {
                                    emitTrackProgress(0f, "Stretching slow-mo soundtrack…")
                                    runCatching {
                                        SlowMoAudioMuxer.muxWithSlowMoAudio(
                                            context = context,
                                            originalUri = inputUri,
                                            videoOnlyFile = videoTempFile,
                                            finalOutputFile = outputFile,
                                            videoOriginPtsUs = videoOriginPtsUs,
                                            videoEndPtsUs = videoEndPtsUs,
                                            actualVideoDurationUs = actualVideoDurationUs,
                                            speedFactor = speedPreset.factor,
                                            isCancelled = isCancelled,
                                            onAudioProgress = { ratio ->
                                                val label = if (ratio < 0.75f) {
                                                    "Stretching slow-mo soundtrack…"
                                                } else {
                                                    "Frame-locking soundtrack & ${outputFps}fps video…"
                                                }
                                                emitTrackProgress(ratio, label)
                                            },
                                        )
                                    }.getOrDefault(false)
                                }
                            }
                            if (!merged) {
                                runCatching { outputFile.delete() }
                            }
                        }

                        if (!merged) {
                            if (isCancelled.get()) {
                                runCatching { outputFile.delete() }
                                runCatching { videoTempFile.delete() }
                                throw RenderCancelledException()
                            }
                            if (willIncludeAudio) {
                                audioDroppedWarning = true
                                Log.w(TAG, "All audio remux tiers failed; saving video-only output for ${targetWidth}×${targetHeight}@${outputFps}fps")
                            }
                            videoTempFile.copyTo(outputFile, overwrite = true)
                        }
                        runCatching { videoTempFile.delete() }
                    } else if (targetFile == videoTempFile && videoTempFile.exists()) {
                        if (isCancelled.get()) {
                            runCatching { outputFile.delete() }
                            runCatching { videoTempFile.delete() }
                            throw RenderCancelledException()
                        }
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

                    if (isCancelled.get()) {
                        throw RenderCancelledException()
                    }
                    val thumbPath = MediaExportHelper.saveThumbnailForVideo(context, outputFile, thumbnailFile)
                    if (isCancelled.get()) {
                        throw RenderCancelledException()
                    }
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
                            stageLabel = "Purr-fect! Ready to watch",
                            currentFps = avgRenderFps,
                            elapsedMs = totalElapsedMs,
                            estimatedRemainingMs = doneTracked.estimatedRemainingMs,
                        ),
                    )

                    RenderResult(
                        outputFilePath = outputFile.absolutePath,
                        thumbnailPath = thumbPath,
                        outputWidth = targetWidth,
                        outputHeight = targetHeight,
                        fps = outputFps,
                        requestedFps = requestedFps,
                        originalTrimDurationMs = trimDurationMs,
                        outputDurationMs = outputDurationMs,
                        totalOutputFrames = outputFrameCount,
                        renderElapsedMs = totalElapsedMs,
                        averageRenderFps = avgRenderFps,
                        wasAudioDropped = audioDroppedWarning,
                    )
                } catch (t: Throwable) {
                    runCatching { outputFile.delete() }
                    runCatching { videoTempFile.delete() }
                    throw t
                } finally {
                    runCatching { decoder?.stop() }
                    runCatching { decoder?.release() }
                    runCatching { zeroCopyEngine?.release() }
                    runCatching { renderer?.release() }
                    runCatching { encoder?.stop() }
                    runCatching { encoder?.release() }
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
     * `(targetWidth, targetHeight)` so 60 / 120 / 240 fps boosts stay crash-free while
     * preserving sharp resolution (resolution-first policy).
     */
    private fun resolveHardwareSafeFps(
        encoder: MediaCodec,
        targetWidth: Int,
        targetHeight: Int,
        sourceFps: Int,
        targetFpsPreset: TargetFpsPreset,
        customTargetFps: Int? = null,
    ): Int {
        val desired = targetFpsPreset.resolveTargetFps(
            sourceFps = sourceFps,
            maxHardwareFps = TargetFpsPreset.MAX_CUSTOM_FPS,
            customTargetFps = customTargetFps,
        )
        val videoCaps = runCatching {
            encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull() ?: return desired.coerceIn(TargetFpsPreset.MIN_CUSTOM_FPS, 60)

        val maxSupported = runCatching {
            val rateRange = videoCaps.getSupportedFrameRatesFor(targetWidth, targetHeight)
            rateRange.upper.toInt().coerceIn(24, TargetFpsPreset.MAX_CUSTOM_FPS)
        }.getOrElse {
            runCatching { videoCaps.supportedFrameRates.upper.coerceIn(24, TargetFpsPreset.MAX_CUSTOM_FPS) }.getOrDefault(60)
        }

        val resolved = FrameRateScheduler.resolveSafeOutputFps(
            sourceFps = sourceFps,
            preset = targetFpsPreset,
            maxHardwareFps = maxSupported,
            customTargetFps = customTargetFps,
        )
        if (resolved < desired) {
            Log.i(TAG, "Hardware H.264 encoder caps ${targetWidth}×${targetHeight} at ${resolved}fps (requested ${desired}fps)")
        }
        return resolved
    }

    /**
     * Configures the hardware H.264 encoder with resolution-first safety:
     * - Omits restrictive `AVCLevel42` when encoding >60 fps or >1080p so hardware encoders can
     *   auto-select AVC Level 5.1/5.2/6.0 for 1080p@120/240fps or 4K clips.
     * - If a chipset's `configure()` rejects 240fps or 120fps at the sharp target resolution,
     *   resets the codec and gracefully steps down along `[candidateFps, 120, 60, 30]`, returning
     *   the exact configured FPS so [FrameRateScheduler] and audio sync stay 100% locked.
     */
    private fun configureEncoderSafely(
        encoder: MediaCodec,
        targetWidth: Int,
        targetHeight: Int,
        candidateFps: Int,
        outputQuality: OutputQualityPreset,
        sourceBitRate: Int?,
        preferHighProfile: Boolean,
        useBt709: Boolean,
    ): Int {
        fun buildFormat(tryFps: Int, withHighProfile: Boolean): MediaFormat {
            val tryBitRate = OutputResolutionHelper.resolveTargetBitRate(
                width = targetWidth,
                height = targetHeight,
                fps = tryFps,
                preset = outputQuality,
                sourceBitRate = sourceBitRate,
            )
            return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetWidth, targetHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, tryBitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, tryFps)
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
                    // Only pin Level 4.2 for <=1080p @ <=60fps; for 120/240fps or 4K let the
                    // hardware encoder select Level 5.1/5.2/6.0 automatically without choking!
                    if (tryFps <= 60 && max(targetWidth, targetHeight) <= 1920) {
                        setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
                    }
                }
            }
        }

        val fpsLadder = listOf(candidateFps, 120, 90, 60, 30)
            .distinct()
            .filter { it <= candidateFps }
            .ifEmpty { listOf(30) }

        var lastError: Throwable? = null
        for (tryFps in fpsLadder) {
            if (preferHighProfile) {
                val okHigh = runCatching {
                    encoder.configure(buildFormat(tryFps, withHighProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    true
                }.onFailure { err ->
                    lastError = err
                    runCatching { encoder.reset() }
                }.getOrDefault(false)
                if (okHigh) return tryFps
            }

            val okBase = runCatching {
                encoder.configure(buildFormat(tryFps, withHighProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                true
            }.onFailure { err ->
                lastError = err
                runCatching { encoder.reset() }
            }.getOrDefault(false)
            if (okBase) return tryFps
        }

        throw lastError ?: IllegalStateException("Hardware H.264 encoder rejected ${targetWidth}×${targetHeight}.")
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
     * Anchors every compressed audio packet directly against [videoOriginPtsUs] (the exact PTS
     * of the first decoded video frame) and trims cleanly to [actualVideoDurationUs] so audio
     * stays frame-locked in lip-sync with 60 / 120 / 240 fps output with zero pitch/quality loss.
     */
    fun muxWithOriginalAudioPassthrough(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        videoOriginPtsUs: Long,
        actualVideoDurationUs: Long,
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

            if (videoOriginPtsUs > 0L) {
                audioExtractor.seekTo(videoOriginPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            // 1. Pre-collect valid trimmed audio packets BEFORE creating/starting MediaMuxer so
            //    MPEG4Writer never has an audio track started with 0 samples.
            val audioReader = DynamicSampleBufferReader.forAudioFormat(audioFormat)
            val audioPackets = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
            var lastAudioPtsUs = -1L
            val maxSourceAudioPtsUs = videoOriginPtsUs + actualVideoDurationUs + 25_000L
            while (true) {
                if (isCancelled.get()) return false
                val size = audioReader.readSample(audioExtractor)
                val sampleTimeUs = audioExtractor.sampleTime
                if (size < 0 || sampleTimeUs > maxSourceAudioPtsUs) break

                val shiftedPts = FrameRateScheduler.shiftPassthroughAudioPtsUs(
                    sampleTimeUs = sampleTimeUs,
                    videoOriginPtsUs = videoOriginPtsUs,
                    maxVideoDurationUs = actualVideoDurationUs,
                    lastWrittenAudioPtsUs = lastAudioPtsUs,
                )
                if (shiftedPts != null && size > 0) {
                    lastAudioPtsUs = shiftedPts
                    val aBuf = audioReader.buffer
                    aBuf.position(0)
                    aBuf.limit(size)
                    val packetBytes = ByteArray(size)
                    aBuf.get(packetBytes)
                    val cleanFlags = if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    val packetInfo = MediaCodec.BufferInfo().apply {
                        set(0, size, shiftedPts, cleanFlags)
                    }
                    audioPackets.add(packetBytes to packetInfo)
                }
                audioExtractor.advance()
            }
            if (audioPackets.isEmpty() || videoExtractor.sampleTime < 0L) return false
            onAudioProgress?.invoke(0.45f)

            // 2. Interleave video & audio tracks in ascending PTS order so MPEG4Writer starts
            //    and drains both tracks smoothly without huge single-track buffer backlogs.
            muxer = MediaMuxer(finalOutputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val videoReader = DynamicSampleBufferReader.forVideoFormat(videoFormat)
            val vInfo = MediaCodec.BufferInfo()
            var audioIdx = 0
            var videoDone = false
            var lastVideoPtsUs = -1L
            var videoSamplesWritten = 0
            var audioSamplesWritten = 0
            while (!videoDone || audioIdx < audioPackets.size) {
                if (isCancelled.get()) return false
                val nextVideoPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                if (!videoDone && nextVideoPts < 0L) {
                    videoDone = true
                    continue
                }
                val nextAudioPts = if (audioIdx < audioPackets.size) {
                    audioPackets[audioIdx].second.presentationTimeUs
                } else {
                    Long.MAX_VALUE
                }

                if (!videoDone && nextVideoPts <= nextAudioPts) {
                    val size = videoReader.readSample(videoExtractor)
                    if (size < 0) {
                        videoDone = true
                    } else {
                        val safeVideoPts = nextVideoPts.coerceAtLeast(
                            if (lastVideoPtsUs < 0L) 0L else lastVideoPtsUs + 1L,
                        )
                        lastVideoPtsUs = safeVideoPts
                        val cleanFlags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        val vBuf = videoReader.buffer
                        vBuf.position(0)
                        vBuf.limit(size)
                        vInfo.set(0, size, safeVideoPts, cleanFlags)
                        muxer.writeSampleData(muxVideoTrack, vBuf, vInfo)
                        videoSamplesWritten++
                        videoExtractor.advance()
                    }
                } else if (audioIdx < audioPackets.size) {
                    val (bytes, info) = audioPackets[audioIdx++]
                    muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(bytes), info)
                    audioSamplesWritten++
                }
            }

            muxerStarted = false
            val validBothTracks = videoSamplesWritten > 0 && audioSamplesWritten > 0
            if (validBothTracks) {
                muxer.stop()
            }
            muxer.release()
            muxer = null
            if (!validBothTracks) return false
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

    /**
     * Universal 1× clean AAC-LC auto-transcode fallback: decodes any Android-supported audio
     * track (Opus, Vorbis, AC-3, FLAC, HE-AAC, or quirky AAC headers) to PCM, downmixes >2ch
     * cleanly to stereo, encodes fresh 192 kbps AAC-LC, and interleaves with the 4K-safe video track.
     */
    fun muxWithTranscodedAacAudio(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        isCancelled: AtomicBoolean,
        onAudioProgress: ((Float) -> Unit)? = null,
    ): Boolean = muxWithSlowMoAudio(
        context = context,
        originalUri = originalUri,
        videoOnlyFile = videoOnlyFile,
        finalOutputFile = finalOutputFile,
        videoOriginPtsUs = videoOriginPtsUs,
        videoEndPtsUs = videoEndPtsUs,
        actualVideoDurationUs = actualVideoDurationUs,
        speedFactor = 1.0f,
        isCancelled = isCancelled,
        onAudioProgress = onAudioProgress,
    )

    /**
     * Slow-motion audio stretcher locked directly to the rendered video timeline:
     * decodes source audio strictly over `[videoOriginPtsUs, videoEndPtsUs]` and sizes the
     * stretched PCM output to match [actualVideoDurationUs] so audio & high-FPS slow-mo stay
     * seamlessly in sync from first frame to last frame.
     */
    fun muxWithSlowMoAudio(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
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
            var sampleRate = runCatching { inAudioFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(48_000)
            var decodedChannels = runCatching { inAudioFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                .getOrDefault(2).coerceAtLeast(1)
            var channelCount = decodedChannels.coerceIn(1, 2)

            // 1. Decode audio strictly aligned to [videoOriginPtsUs, videoEndPtsUs]
            audioDecoder = MediaCodec.createDecoderByType(audioMime).apply {
                configure(inAudioFmt, null, null, 0)
                start()
            }
            if (videoOriginPtsUs > 0L) {
                audioExtractor.seekTo(videoOriginPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val pcmChunks = mutableListOf<ShortArray>()
            var totalSamples = 0
            var maxSamples = sampleRate * channelCount * MAX_DECODED_AUDIO_SECONDS
            var decInputDone = false
            var decOutputDone = false
            val decInfo = MediaCodec.BufferInfo()

            while (!decOutputDone && totalSamples < maxSamples) {
                if (isCancelled.get()) return false
                if (!decInputDone) {
                    val inIdx = audioDecoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = audioDecoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            val size = audioExtractor.readSampleData(buf, 0)
                            val pts = audioExtractor.sampleTime
                            if (size < 0 || pts > videoEndPtsUs + 50_000L) {
                                audioDecoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                decInputDone = true
                            } else {
                                audioDecoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                                audioExtractor.advance()
                            }
                        }
                    }
                }
                val outIdx = audioDecoder.dequeueOutputBuffer(decInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = audioDecoder.outputFormat
                        sampleRate = runCatching { outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                            .getOrDefault(sampleRate)
                        decodedChannels = runCatching { outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                            .getOrDefault(decodedChannels).coerceAtLeast(1)
                        channelCount = decodedChannels.coerceIn(1, 2)
                        maxSamples = sampleRate * channelCount * MAX_DECODED_AUDIO_SECONDS
                    }
                    outIdx >= 0 -> {
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val decPts = decInfo.presentationTimeUs
                        if (decInfo.size > 0 && decPts >= videoOriginPtsUs - 25_000L && decPts <= videoEndPtsUs + 25_000L) {
                            val outBuf = audioDecoder.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(decInfo.offset)
                                outBuf.limit(decInfo.offset + decInfo.size)
                                val shortCount = decInfo.size / 2
                                val rawArr = ShortArray(shortCount)
                                outBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(rawArr)
                                val normalized = if (decodedChannels > 2) {
                                    downmixToStereo(rawArr, decodedChannels)
                                } else {
                                    rawArr
                                }
                                pcmChunks.add(normalized)
                                totalSamples += normalized.size
                            }
                        }
                        audioDecoder.releaseOutputBuffer(outIdx, false)
                        if (eos) decOutputDone = true
                    }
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
            val isNormalSpeed = speedFactor >= 0.99f
            val outFrames = if (isNormalSpeed) {
                if (actualVideoDurationUs > 0L) {
                    val maxFrames = ((actualVideoDurationUs * sampleRate.toLong()) / 1_000_000L)
                        .toInt().coerceAtLeast(1)
                    min(inFrames, maxFrames)
                } else {
                    inFrames
                }
            } else {
                FrameRateScheduler.resolveStretchedAudioOutFrames(
                    inPcmFrames = inFrames,
                    sampleRate = sampleRate,
                    speedFactor = speedFactor,
                    actualVideoDurationUs = actualVideoDurationUs,
                )
            }
            if (outFrames <= 0) return false
            val stretchedBytes = ByteArray(outFrames * channelCount * 2)

            var byteCursor = 0
            if (isNormalSpeed) {
                val sampleTotal = outFrames * channelCount
                for (s in 0 until sampleTotal) {
                    if ((s and 0x3FFF) == 0 && isCancelled.get()) return false
                    val v = flatPcm[s].toInt()
                    stretchedBytes[byteCursor++] = (v and 0xFF).toByte()
                    stretchedBytes[byteCursor++] = ((v shr 8) and 0xFF).toByte()
                }
            } else {
                // Linear interpolation time-stretch locked to actualVideoDurationUs
                val effectiveStretchRatio = outFrames.toFloat() / inFrames.toFloat()
                for (f in 0 until outFrames) {
                    if ((f and 0x3FFF) == 0 && isCancelled.get()) return false
                    val srcPos = f / effectiveStretchRatio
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
            }
            if (isCancelled.get()) return false
            onAudioProgress?.invoke(0.55f)

            // 2. Encode clean AAC-LC and mux with 4K-safe video copy
            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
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
                        val buf = audioEncoder.getInputBuffer(inIdx)
                        if (buf != null) {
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
                }
                val outIdx = audioEncoder.dequeueOutputBuffer(encInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        audioOutFormat = audioEncoder.outputFormat
                    }
                    outIdx >= 0 -> {
                        val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val outBuf = audioEncoder.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                val copy = ByteArray(encInfo.size)
                                outBuf.get(copy)
                                val infoCopy = MediaCodec.BufferInfo().apply {
                                    set(0, copy.size, encInfo.presentationTimeUs, 0)
                                }
                                encodedAudioPackets.add(copy to infoCopy)
                            }
                        }
                        audioEncoder.releaseOutputBuffer(outIdx, false)
                        if (eos) encOutputDone = true
                    }
                }
            }

            if (audioOutFormat == null || encodedAudioPackets.isEmpty() || videoExtractor.sampleTime < 0L) {
                return false
            }
            onAudioProgress?.invoke(0.80f)

            muxer = MediaMuxer(finalOutputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioOutFormat)
            muxer.start()
            muxerStarted = true

            // Interleave 4K-safe video & clean AAC audio packets in ascending PTS order
            val videoReader = DynamicSampleBufferReader.forVideoFormat(videoFormat)
            val vInfo = MediaCodec.BufferInfo()
            var audioIdx = 0
            var videoDone = false
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L
            var videoSamplesWritten = 0
            var audioSamplesWritten = 0
            while (!videoDone || audioIdx < encodedAudioPackets.size) {
                if (isCancelled.get()) return false
                val nextVideoPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                if (!videoDone && nextVideoPts < 0L) {
                    videoDone = true
                    continue
                }
                val nextAudioPts = if (audioIdx < encodedAudioPackets.size) {
                    encodedAudioPackets[audioIdx].second.presentationTimeUs
                } else {
                    Long.MAX_VALUE
                }

                if (!videoDone && nextVideoPts <= nextAudioPts) {
                    val size = videoReader.readSample(videoExtractor)
                    if (size < 0) {
                        videoDone = true
                    } else {
                        val safeVideoPts = nextVideoPts.coerceAtLeast(
                            if (lastVideoPtsUs < 0L) 0L else lastVideoPtsUs + 1L,
                        )
                        lastVideoPtsUs = safeVideoPts
                        val cleanFlags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        val vBuf = videoReader.buffer
                        vBuf.position(0)
                        vBuf.limit(size)
                        vInfo.set(0, size, safeVideoPts, cleanFlags)
                        muxer.writeSampleData(muxVideoTrack, vBuf, vInfo)
                        videoSamplesWritten++
                        videoExtractor.advance()
                    }
                } else if (audioIdx < encodedAudioPackets.size) {
                    val (bytes, rawInfo) = encodedAudioPackets[audioIdx++]
                    val safeAudioPts = rawInfo.presentationTimeUs.coerceAtLeast(
                        if (lastAudioPtsUs < 0L) 0L else lastAudioPtsUs + 1L,
                    )
                    lastAudioPtsUs = safeAudioPts
                    rawInfo.presentationTimeUs = safeAudioPts
                    muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(bytes), rawInfo)
                    audioSamplesWritten++
                }
            }
            muxerStarted = false
            val validBothTracks = videoSamplesWritten > 0 && audioSamplesWritten > 0
            if (validBothTracks) {
                muxer.stop()
            }
            muxer.release()
            muxer = null
            if (!validBothTracks) return false
            onAudioProgress?.invoke(1.0f)
            true
        } catch (t: Throwable) {
            Log.w("SlowMoAudioMuxer", "Audio transcode/stretch mux skipped: ${t.message}")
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

    private const val MAX_DECODED_AUDIO_SECONDS = 120

    private fun downmixToStereo(pcm: ShortArray, srcChannels: Int): ShortArray {
        val frames = pcm.size / srcChannels
        val stereo = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val base = f * srcChannels
            stereo[f * 2] = pcm[base]
            stereo[f * 2 + 1] = pcm[base + 1]
        }
        return stereo
    }
}
