package com.example.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class VideoScaleMode {
    FIT,
    FILL,
}

data class SubtitleCueWindow(
    val startUs: Long,
    val endUs: Long,
    val text: String,
    val maxEndUsSoFar: Long = endUs,
)

data class FullscreenTrimWindow(
    val startMs: Long,
    val endMs: Long,
    val isTrimmed: Boolean,
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Pure-Kotlin geometry, playback, gesture, timecode, and subtitle lookup math for PurrMo's
 * zero-bloat Fullscreen Video Player. Zero Android framework dependencies for fast JVM testing.
 */
object FullscreenPlayerMath {

    val SPEED_OPTIONS: List<Float> = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    const val DEFAULT_SKIP_STEP_SECONDS: Int = 10
    const val ALT_SKIP_STEP_SECONDS: Int = 5
    const val MIN_ZOOM: Float = 1.0f
    const val MAX_ZOOM: Float = 4.0f
    const val CONTROLS_AUTO_HIDE_MS: Long = 3_500L
    const val DOUBLE_TAP_BURST_TIMEOUT_MS: Long = 750L

    private val ASS_OVERRIDE_TAG_REGEX = Regex("\\{[^}]*\\}")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val ASS_LINE_BREAK_REGEX = Regex("\\\\[Nn]")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]+")

    fun formatSpeedLabel(speed: Float): String {
        val clamped = speed.coerceIn(SPEED_OPTIONS.first(), SPEED_OPTIONS.last())
        val roundedTwo = (clamped * 100f).roundToInt()
        return when {
            roundedTwo % 100 == 0 -> "${roundedTwo / 100}×"
            roundedTwo % 10 == 0 -> String.format(Locale.US, "%.1f×", clamped)
            else -> String.format(Locale.US, "%.2f×", clamped)
        }
    }

    /**
     * Steps to the previous (`direction < 0`) or next (`direction > 0`) speed option cleanly.
     */
    fun stepSpeed(currentSpeed: Float, direction: Int): Float {
        if (direction == 0) return currentSpeed
        val nearestIdx = SPEED_OPTIONS.indices.minByOrNull { abs(SPEED_OPTIONS[it] - currentSpeed) } ?: 3
        val targetIdx = (nearestIdx + if (direction > 0) 1 else -1).coerceIn(0, SPEED_OPTIONS.lastIndex)
        return SPEED_OPTIONS[targetIdx]
    }

    fun toggleSkipStepSeconds(currentSeconds: Int): Int {
        return if (currentSeconds == ALT_SKIP_STEP_SECONDS) {
            DEFAULT_SKIP_STEP_SECONDS
        } else {
            ALT_SKIP_STEP_SECONDS
        }
    }

    fun clampZoom(scale: Float): Float {
        if (scale.isNaN() || scale.isInfinite()) return MIN_ZOOM
        return scale.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /**
     * Computes the unzoomed rendered width & height of the video inside `[containerW, containerH]`
     * for [VideoScaleMode.FIT] (letterbox/pillarbox, full frame visible) or [VideoScaleMode.FILL]
     * (center-crop, edge-to-edge).
     */
    fun computeBaseContentSize(
        containerWidth: Float,
        containerHeight: Float,
        videoAspectRatio: Float,
        scaleMode: VideoScaleMode,
    ): Pair<Float, Float> {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val aspect = videoAspectRatio.takeIf { it.isFinite() && it > 0.05f } ?: (16f / 9f)
        val containerAspect = cw / ch

        return when (scaleMode) {
            VideoScaleMode.FIT -> {
                if (aspect > containerAspect) {
                    cw to (cw / aspect)
                } else {
                    (ch * aspect) to ch
                }
            }
            VideoScaleMode.FILL -> {
                if (aspect > containerAspect) {
                    (ch * aspect) to ch
                } else {
                    cw to (cw / aspect)
                }
            }
        }
    }

    /**
     * Clamps pan offsets so the scaled video frame never pulls inside the viewport edges.
     */
    fun clampPanOffset(
        panX: Float,
        panY: Float,
        containerWidth: Float,
        containerHeight: Float,
        baseWidth: Float,
        baseHeight: Float,
        zoomScale: Float,
    ): Pair<Float, Float> {
        val z = clampZoom(zoomScale)
        val maxPanX = max(0f, (baseWidth * z - containerWidth) / 2f)
        val maxPanY = max(0f, (baseHeight * z - containerHeight) / 2f)
        val clampedX = if (panX.isFinite()) panX.coerceIn(-maxPanX, maxPanX) else 0f
        val clampedY = if (panY.isFinite()) panY.coerceIn(-maxPanY, maxPanY) else 0f
        return clampedX to clampedY
    }

    /**
     * Returns `-1` for left-half double-taps (rewind) or `+1` for right-half double-taps (forward).
     */
    fun resolveDoubleTapDirection(tapX: Float, containerWidth: Float): Int {
        val midpoint = containerWidth.coerceAtLeast(1f) / 2f
        return if (tapX < midpoint) -1 else 1
    }

    /**
     * Accumulates consecutive double-taps on the same side (e.g. `+10s → +20s → +30s`) and
     * resets immediately if the user switches sides.
     */
    fun accumulateSeekBurst(
        previousDirection: Int,
        previousAccumulatedSeconds: Int,
        newDirection: Int,
        stepSeconds: Int,
    ): Pair<Int, Int> {
        val safeStep = stepSeconds.coerceAtLeast(1)
        return if (previousDirection == newDirection && previousAccumulatedSeconds > 0) {
            newDirection to (previousAccumulatedSeconds + safeStep)
        } else {
            newDirection to safeStep
        }
    }

    fun clampSeekTargetMs(
        currentPosMs: Long,
        deltaMs: Long,
        minBoundMs: Long,
        maxBoundMs: Long,
    ): Long {
        val safeMin = minBoundMs.coerceAtLeast(0L)
        val safeMax = max(safeMin, maxBoundMs)
        return (currentPosMs + deltaMs).coerceIn(safeMin, safeMax)
    }

    /**
     * Resolves an active `[startMs, endMs]` playback window against the real video duration.
     * Falls back safely to the full clip when untrimmed or when bounds are degenerate.
     */
    fun resolveTrimWindow(
        rawTrimStartMs: Long,
        rawTrimEndMs: Long,
        totalDurationMs: Long,
    ): FullscreenTrimWindow {
        if (totalDurationMs <= 0L) {
            val safeStart = rawTrimStartMs.coerceAtLeast(0L)
            val safeEnd = if (rawTrimEndMs == Long.MAX_VALUE) {
                Long.MAX_VALUE
            } else {
                rawTrimEndMs.coerceAtLeast(safeStart)
            }
            return FullscreenTrimWindow(startMs = safeStart, endMs = safeEnd, isTrimmed = false)
        }
        val safeStart = rawTrimStartMs.coerceIn(0L, totalDurationMs)
        val safeEnd = if (rawTrimEndMs == Long.MAX_VALUE) {
            totalDurationMs
        } else {
            rawTrimEndMs.coerceIn(safeStart, totalDurationMs)
        }
        if (safeEnd <= safeStart) {
            return FullscreenTrimWindow(startMs = 0L, endMs = totalDurationMs, isTrimmed = false)
        }
        val isTrimmed = safeStart > 0L || safeEnd < totalDurationMs - 200L
        return FullscreenTrimWindow(startMs = safeStart, endMs = safeEnd, isTrimmed = isTrimmed)
    }

    fun resolveInitialTrimPositionMs(
        initialPositionMs: Long,
        window: FullscreenTrimWindow,
    ): Long {
        if (window.durationMs <= 0L || window.endMs == Long.MAX_VALUE) {
            return initialPositionMs.coerceAtLeast(window.startMs)
        }
        val clamped = initialPositionMs.coerceIn(window.startMs, window.endMs)
        return if (window.isTrimmed && clamped >= window.endMs - 150L) {
            window.startMs
        } else {
            clamped
        }
    }

    fun shouldLoopAtTrimEnd(
        currentPosMs: Long,
        window: FullscreenTrimWindow,
    ): Boolean {
        if (!window.isTrimmed || window.durationMs <= 0L || window.endMs == Long.MAX_VALUE) return false
        return currentPosMs >= window.endMs - 80L
    }

    fun toTrimRelativeMs(
        absolutePosMs: Long,
        window: FullscreenTrimWindow,
    ): Long {
        if (!window.isTrimmed) return absolutePosMs.coerceAtLeast(0L)
        return (absolutePosMs - window.startMs).coerceIn(0L, window.durationMs)
    }

    fun toAbsoluteFromTrimRelativeMs(
        relativePosMs: Long,
        window: FullscreenTrimWindow,
    ): Long {
        if (!window.isTrimmed) return relativePosMs.coerceAtLeast(0L)
        val maxRel = window.durationMs
        return (window.startMs + relativePosMs.coerceIn(0L, maxRel)).coerceIn(window.startMs, window.endMs)
    }

    fun formatTimecode(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Converts raw subtitle text (SRT/WebVTT/ASS/SSA/TX3G) into clean readable overlay text.
     */
    fun sanitizeSubtitleDisplayText(rawText: String): String {
        if (rawText.isBlank()) return ""
        return rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(ASS_LINE_BREAK_REGEX, "\n")
            .replace("\\h", " ")
            .replace(ASS_OVERRIDE_TAG_REGEX, "")
            .replace(HTML_TAG_REGEX, "")
            .lines()
            .map { it.replace(MULTI_SPACE_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /**
     * Builds a sorted list of non-empty [SubtitleCueWindow] entries from raw container cues.
     */
    fun buildSubtitleWindows(rawCues: List<RawSubtitleCue>): List<SubtitleCueWindow> {
        if (rawCues.isEmpty()) return emptyList()
        val sorted = rawCues.mapNotNull { cue ->
            val cleaned = sanitizeSubtitleDisplayText(cue.text)
            if (cleaned.isEmpty()) return@mapNotNull null
            val startUs = cue.startTimeUs.coerceAtLeast(0L)
            val endUs = max(startUs + 250_000L, cue.endTimeUs ?: (startUs + 3_000_000L))
            SubtitleCueWindow(startUs = startUs, endUs = endUs, text = cleaned)
        }.sortedBy { it.startUs }
        var runningMaxEndUs = 0L
        return sorted.map { cue ->
            runningMaxEndUs = max(runningMaxEndUs, cue.endUs)
            cue.copy(maxEndUsSoFar = runningMaxEndUs)
        }
    }

    /**
     * Fast `O(log n)` lookup returning the active subtitle line(s) at [positionUs].
     * Uses prefix `maxEndUsSoFar` so long-running overlapping cues are never dropped behind
     * bursts of short dialogue lines.
     */
    fun findActiveSubtitleText(cues: List<SubtitleCueWindow>, positionUs: Long): String? {
        if (cues.isEmpty() || positionUs < 0L) return null
        // Binary search for the rightmost cue with startUs <= positionUs
        var low = 0
        var high = cues.lastIndex
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startUs <= positionUs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (candidate < 0) return null

        val activeReversed = mutableListOf<String>()
        var i = candidate
        while (i >= 0 && cues[i].maxEndUsSoFar >= positionUs) {
            val cue = cues[i]
            if (positionUs in cue.startUs..cue.endUs) {
                activeReversed.add(cue.text)
            }
            i--
        }
        if (activeReversed.isEmpty()) return null
        activeReversed.reverse()
        return activeReversed.joinToString("\n")
    }
}
