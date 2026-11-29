package com.example.engine

import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Computes strictly monotonic, timestamp-accurate `0.0..1.0` render progress and smoothed
 * estimated time remaining (ETA) across the video warp, optional slow-mo audio stretch, and
 * finalization stages.
 *
 * Using decoded frame presentation timestamps (`ptsUs`) instead of guessed `duration * metadataFps`
 * prevents variable-frame-rate (VFR) phone recordings from stalling early or jumping at the end.
 */
class RenderProgressTracker(
    trimStartMs: Long,
    trimEndMs: Long,
    private val includeAudioStage: Boolean,
) {
    private val startUs: Long = trimStartMs * 1000L
    private val trimDurationUs: Long = ((trimEndMs - trimStartMs).coerceAtLeast(300L)) * 1000L

    /** Maximum progress fraction allocated to the video decode/optical-flow/encode loop. */
    val videoStageEndFraction: Float = if (includeAudioStage) 0.90f else 0.97f

    /** Maximum progress fraction allocated to the optional slow-motion audio stretch & remux pass. */
    val audioStageEndFraction: Float = 0.98f

    private var highestFraction: Float = 0f
    private var smoothedRemainingMs: Double? = null

    /**
     * Updates monotonic progress during the video frame decoding & GPU warping loop.
     */
    fun onVideoFrame(
        ptsUs: Long,
        sourceFramesProcessed: Int,
        estimatedSourceFrames: Int,
        elapsedMs: Long,
    ): ProgressUpdate {
        val rawTimeRatio = if (ptsUs > startUs) {
            ((ptsUs - startUs).toDouble() / trimDurationUs.toDouble()).toFloat().coerceIn(0f, 1f)
        } else if (sourceFramesProcessed <= 1) {
            0f
        } else {
            // Fallback only if a malformed container reports static/zero timestamps
            val safeEst = estimatedSourceFrames.coerceAtLeast(2)
            ((sourceFramesProcessed - 1).toFloat() / safeEst.toFloat()).coerceIn(0f, 0.99f)
        }

        val targetFraction = (rawTimeRatio * videoStageEndFraction).coerceIn(0f, videoStageEndFraction)
        highestFraction = max(highestFraction, targetFraction)

        val etaMs = computeSmoothedEtaMs(
            fraction = highestFraction,
            elapsedMs = elapsedMs,
            allowEstimate = sourceFramesProcessed >= 3,
        )
        return ProgressUpdate(fraction = highestFraction, estimatedRemainingMs = etaMs)
    }

    /**
     * Updates monotonic progress during optional slow-motion audio stretching & muxing (`audioRatio` in `0..1`).
     */
    fun onAudioStage(
        audioRatio: Float,
        elapsedMs: Long,
    ): ProgressUpdate {
        val clamped = audioRatio.coerceIn(0f, 1f)
        val span = (audioStageEndFraction - videoStageEndFraction).coerceAtLeast(0.01f)
        val targetFraction = (videoStageEndFraction + clamped * span).coerceIn(videoStageEndFraction, audioStageEndFraction)
        highestFraction = max(highestFraction, targetFraction)

        val etaMs = computeSmoothedEtaMs(
            fraction = highestFraction,
            elapsedMs = elapsedMs,
            allowEstimate = true,
        )
        return ProgressUpdate(fraction = highestFraction, estimatedRemainingMs = etaMs)
    }

    /**
     * Marks final MP4 flush & thumbnail extraction right before 100%.
     */
    fun onFinalizing(elapsedMs: Long): ProgressUpdate {
        highestFraction = max(highestFraction, 0.98f)
        val etaMs = computeSmoothedEtaMs(
            fraction = highestFraction,
            elapsedMs = elapsedMs,
            allowEstimate = true,
        )
        return ProgressUpdate(fraction = highestFraction, estimatedRemainingMs = etaMs)
    }

    /**
     * Marks completion at exactly `1.0f` (100%) with no remaining ETA.
     */
    fun onCompleted(): ProgressUpdate {
        highestFraction = 1f
        return ProgressUpdate(fraction = 1f, estimatedRemainingMs = null)
    }

    private fun computeSmoothedEtaMs(
        fraction: Float,
        elapsedMs: Long,
        allowEstimate: Boolean,
    ): Long? {
        if (!allowEstimate || fraction < MIN_FRACTION_FOR_ETA || elapsedMs < MIN_ELAPSED_MS_FOR_ETA) {
            return null
        }
        if (fraction >= 0.995f) return null

        val rawRemaining = (elapsedMs.toDouble() * (1.0 - fraction.toDouble()) / fraction.toDouble())
            .coerceIn(0.0, MAX_ETA_MS.toDouble())

        val prev = smoothedRemainingMs
        val smoothed = if (prev == null) {
            rawRemaining
        } else {
            (1.0 - ETA_EMA_ALPHA) * prev + ETA_EMA_ALPHA * rawRemaining
        }
        smoothedRemainingMs = smoothed
        return smoothed.roundToLong().coerceAtLeast(0L)
    }

    data class ProgressUpdate(
        val fraction: Float,
        val estimatedRemainingMs: Long?,
    )

    companion object {
        private const val MIN_FRACTION_FOR_ETA = 0.025f
        private const val MIN_ELAPSED_MS_FOR_ETA = 500L
        private const val ETA_EMA_ALPHA = 0.25
        private const val MAX_ETA_MS = 60L * 60L * 1000L // cap at 60m to guard against stalled clocks

        /**
         * Formats an optional remaining time into a compact user-facing label such as
         * `~12s left`, `~1m 05s left`, or `<1s left`.
         */
        fun formatEtaShort(remainingMs: Long?): String? {
            if (remainingMs == null || remainingMs < 0L) return null
            if (remainingMs < 1_000L) return "<1s left"
            val totalSeconds = (remainingMs + 500L) / 1_000L
            return if (totalSeconds >= 60L) {
                val mins = totalSeconds / 60L
                val secs = totalSeconds % 60L
                "~%dm %02ds left".format(mins, secs)
            } else {
                "~${totalSeconds}s left"
            }
        }
    }
}
