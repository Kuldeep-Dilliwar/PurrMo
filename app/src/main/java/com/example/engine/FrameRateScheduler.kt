package com.example.engine

import kotlin.math.roundToLong

/**
 * Pure, deterministic output-frame scheduler for combined Slow-Motion and FPS Boost rendering.
 *
 * Maps consecutive source frame presentation timestamps (`prevSrcPtsUs`, `currSrcPtsUs`) onto the
 * exact constant-rate output timeline (`1 / targetFps`) scaled by `speedFactor`. This supports:
 * - Integer FPS boosts (`30 -> 60 fps`, `30 -> 120 fps`)
 * - Fractional cadences (`24 -> 60 fps` = 2.5×)
 * - Combined slow-mo + high-FPS (`0.5x @ 60 fps`, `0.25x @ 60 fps`)
 * - Variable-frame-rate (VFR) phone recordings with zero A/V duration drift.
 */
class FrameRateScheduler(
    private val speedFactor: Float,
    private val targetFps: Int,
) {
    private val safeSpeed: Double = speedFactor.toDouble().coerceIn(0.125, 1.0)
    private val safeFps: Long = targetFps.toLong().coerceIn(15L, 240L)

    private var hasFirstFrame: Boolean = false
    private var prevSrcPtsUs: Long = 0L
    private var prevOutUs: Long = 0L
    private var nextOutputFrameIndex: Long = 0L

    data class ScheduledFrame(
        val t: Float,
        val presentationTimeUs: Long,
    )

    /**
     * Registers the first decoded source frame and emits the initial anchor frame at `t = 0f, pts = 0`.
     */
    fun onFirstSourceFrame(srcPtsUs: Long): ScheduledFrame {
        hasFirstFrame = true
        prevSrcPtsUs = srcPtsUs
        prevOutUs = 0L
        nextOutputFrameIndex = 1L
        return ScheduledFrame(t = 0f, presentationTimeUs = 0L)
    }

    /**
     * Advances the timeline to the next decoded source frame and returns every output frame
     * `(t in [0f, 1f], presentationTimeUs)` that falls inside `(prevOutUs, currOutUs]`.
     */
    fun onNextSourceFrame(currSrcPtsUs: Long): List<ScheduledFrame> {
        if (!hasFirstFrame) {
            return listOf(onFirstSourceFrame(currSrcPtsUs))
        }

        val srcDeltaUs = (currSrcPtsUs - prevSrcPtsUs).coerceAtLeast(MIN_SRC_DELTA_US)
        val outDeltaUs = (srcDeltaUs.toDouble() / safeSpeed).roundToLong().coerceAtLeast(1L)
        val currOutUs = prevOutUs + outDeltaUs

        val frames = ArrayList<ScheduledFrame>(16)
        while (true) {
            val nextOutUs = (nextOutputFrameIndex * 1_000_000L) / safeFps
            if (nextOutUs > currOutUs) break
            val t = ((nextOutUs - prevOutUs).toDouble() / outDeltaUs.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
            frames.add(ScheduledFrame(t = t, presentationTimeUs = nextOutUs))
            nextOutputFrameIndex++
        }

        prevSrcPtsUs = currSrcPtsUs
        prevOutUs = currOutUs
        return frames
    }

    /** Total output timeline span covered up to the latest decoded source frame. */
    val totalScheduledDurationUs: Long
        get() = prevOutUs

    companion object {
        private const val MIN_SRC_DELTA_US = 1_000L
        private const val AUDIO_LEAD_TOLERANCE_US = 5_000L
        private const val AUDIO_TAIL_TOLERANCE_US = 20_000L

        /**
         * Returns true if at least one scheduled frame requires optical-flow interpolation
         * (`t` strictly between `0` and `1`), false if all frames are exact anchors (`0` or `1`).
         */
        fun requiresOpticalFlow(frames: List<ScheduledFrame>): Boolean =
            frames.any { it.t > 0.002f && it.t < 0.998f }

        /**
         * Selects the highest hardware-supported FPS up to the desired preset target.
         * Never exceeds [maxHardwareFps] so 120/240 fps rendering stays crash-free on older phones.
         */
        fun resolveSafeOutputFps(
            sourceFps: Int,
            preset: TargetFpsPreset,
            maxHardwareFps: Int,
            customTargetFps: Int? = null,
        ): Int {
            val safeCap = maxHardwareFps.coerceIn(24, 240)
            val desired = preset.resolveTargetFps(
                sourceFps = sourceFps,
                maxHardwareFps = safeCap,
                customTargetFps = customTargetFps,
            )
            return desired.coerceIn(TargetFpsPreset.MIN_CUSTOM_FPS, safeCap)
        }

        /**
         * Anchors a passthrough compressed audio sample strictly to the exact first decoded video
         * frame timestamp (`videoOriginPtsUs`) and clamps it to `maxVideoDurationUs`, preventing
         * start-offset lip-sync drift and trailing audio overrun on trimmed or high-FPS clips.
         *
         * Returns `null` when the packet falls outside the active video window.
         */
        fun shiftPassthroughAudioPtsUs(
            sampleTimeUs: Long,
            videoOriginPtsUs: Long,
            maxVideoDurationUs: Long,
            lastWrittenAudioPtsUs: Long,
        ): Long? {
            val relativeUs = sampleTimeUs - videoOriginPtsUs
            if (relativeUs < -AUDIO_LEAD_TOLERANCE_US) return null
            if (maxVideoDurationUs > 0L && relativeUs > maxVideoDurationUs + AUDIO_TAIL_TOLERANCE_US) {
                return null
            }
            val basePts = relativeUs.coerceAtLeast(0L)
            return if (lastWrittenAudioPtsUs >= 0L && basePts <= lastWrittenAudioPtsUs) {
                lastWrittenAudioPtsUs + 1L
            } else {
                basePts
            }
        }

        /**
         * Computes the exact stretched PCM output frame count locked to the rendered video duration
         * so slow-motion soundtracks stay tightly synchronized even on VFR or high-FPS clips.
         */
        fun resolveStretchedAudioOutFrames(
            inPcmFrames: Int,
            sampleRate: Int,
            speedFactor: Float,
            actualVideoDurationUs: Long,
        ): Int {
            val safeInFrames = inPcmFrames.coerceAtLeast(1)
            val stretchRatio = (1.0 / speedFactor.toDouble().coerceIn(0.125, 1.0)).coerceIn(1.0, 8.0)
            val naturalOutFrames = (safeInFrames * stretchRatio).roundToLong().coerceAtLeast(1L)
            if (actualVideoDurationUs <= 0L || sampleRate <= 0) {
                return naturalOutFrames.toInt()
            }
            val targetFromVideo = ((actualVideoDurationUs.toDouble() / 1_000_000.0) * sampleRate.toDouble())
                .roundToLong()
                .coerceAtLeast(1L)
            // Guard against extreme corruption: only lock to video duration when within a sane 0.5x..1.5x window
            val minReasonable = (naturalOutFrames * 50L) / 100L
            val maxReasonable = (naturalOutFrames * 150L) / 100L
            return targetFromVideo.coerceIn(minReasonable.coerceAtLeast(1L), maxReasonable.coerceAtLeast(1L)).toInt()
        }
    }
}
