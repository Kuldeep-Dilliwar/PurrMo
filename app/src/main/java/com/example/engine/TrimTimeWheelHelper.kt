package com.example.engine

import kotlin.math.abs

enum class TrimBoundTarget {
    START,
    END,
}

data class WheelTimeComponents(
    val hours: Int,
    val minutes: Int,
    val seconds: Int,
    val millisStepIndex: Int,
    val showHours: Boolean,
) {
    val millis: Int
        get() = millisStepIndex * TrimTimeWheelHelper.MS_STEP
}

data class QuickLengthPreset(
    val label: String,
    val durationMs: Long,
)

data class QuickNudgePreset(
    val label: String,
    val deltaMs: Long,
)

/**
 * Self-measuring responsive dimensions & layout mode for the Purr-cise Time Wheel across
 * foldable cover screens (300dp), compact portrait phones, rotated landscape phones, large
 * accessibility font scales (1.3x–2.0x), tablets, ChromeOS, and Waydroid/PC windows.
 */
data class WheelLayoutSpec(
    val isTwoColumn: Boolean,
    val isDesktopModal: Boolean,
    val isShortViewport: Boolean,
    val isNarrowViewport: Boolean,
    val useCompactFooter: Boolean,
    val maxSheetWidthDp: Int,
    val wheelItemHeightDp: Int,
    val digitFontSizeSp: Int,
    val separatorWidthDp: Int,
    val frameCardHeightDp: Int,
    val stepperArrowHeightDp: Int,
) {
    val wheelTotalHeightDp: Int
        get() = wheelItemHeightDp * 3
}

/**
 * Pure-Kotlin time math, smart unit detection (`MM:SS.MS` vs `HH:MM:SS.MS`), per-column boundary
 * caps, non-fighting Start/End synchronization, and multi-device responsive layout math for
 * PurrMo's cute alarm-style trim wheel picker.
 */
object TrimTimeWheelHelper {

    const val ONE_HOUR_MS: Long = 3_600_000L
    const val DEFAULT_WHEEL_MIN_SPAN_MS: Long = 500L

    /** 50ms resolution gives 20 crisp stops per second (`000`, `050`, ..., `950`). */
    const val MS_STEP: Int = 50
    const val MAX_MS_STEP_INDEX: Int = (1000 / MS_STEP) - 1 // 19 -> 950ms

    const val TWO_COLUMN_MIN_WIDTH_DP: Int = 600

    val QUICK_LENGTH_PRESETS: List<QuickLengthPreset> = listOf(
        QuickLengthPreset(label = "10s", durationMs = 10_000L),
        QuickLengthPreset(label = "20s", durationMs = 20_000L),
        QuickLengthPreset(label = "30s", durationMs = 30_000L),
        QuickLengthPreset(label = "1m", durationMs = 60_000L),
    )

    val QUICK_NUDGE_PRESETS: List<QuickNudgePreset> = listOf(
        QuickNudgePreset(label = "-1s", deltaMs = -1_000L),
        QuickNudgePreset(label = "-50ms", deltaMs = -MS_STEP.toLong()),
        QuickNudgePreset(label = "+50ms", deltaMs = MS_STEP.toLong()),
        QuickNudgePreset(label = "+1s", deltaMs = 1_000L),
    )

    /**
     * Computes viewport-safe, font-scale-resilient dimensions for [com.example.ui.components.TrimTimeWheelBottomSheet]
     * so digits, frame cards, quick chips, and footer buttons never clip or overlap on any device.
     */
    fun resolveWheelLayoutSpec(
        availableWidthDp: Int,
        availableHeightDp: Int,
        fontScale: Float = 1.0f,
        showHours: Boolean = false,
    ): WheelLayoutSpec {
        val safeWidth = availableWidthDp.coerceAtLeast(260)
        val safeHeight = availableHeightDp.coerceAtLeast(300)
        val safeFontScale = if (fontScale.isFinite()) fontScale.coerceIn(0.85f, 2.2f) else 1.0f

        val isTwoColumn = safeWidth >= TWO_COLUMN_MIN_WIDTH_DP
        val isShortViewport = safeHeight < 520
        val isNarrowViewport = safeWidth < 360
        val maxSheetWidthDp = if (isTwoColumn) 780 else 560
        val useCompactFooter = !isTwoColumn && (safeWidth < 370 || safeFontScale >= 1.3f)

        val effectiveSheetWidth = minOf(safeWidth, maxSheetWidthDp)
        val drumWidthDp = if (isTwoColumn) {
            ((effectiveSheetWidth - 68) * 0.52f).toInt().coerceAtLeast(220)
        } else {
            (effectiveSheetWidth - 36).coerceAtLeast(220)
        }

        val columnCount = if (showHours) 4 else 3
        val separatorCount = columnCount - 1
        val separatorWidthDp = when {
            drumWidthDp < 270 -> 6
            showHours && drumWidthDp < 340 -> 8
            showHours -> 11
            else -> 15
        }

        val perColumnWidthDp = ((drumWidthDp - 20 - separatorCount * separatorWidthDp) / columnCount)
            .coerceAtLeast(44)
        // Ensure 3 tabular digits ("000") fit cleanly inside a single column at any system fontScale
        val maxSafeSp = ((perColumnWidthDp * 0.92f) / (1.88f * safeFontScale)).toInt()
        val baseSp = (if (showHours) 22 else 26) -
            (if (isShortViewport) 2 else 0) -
            (if (isNarrowViewport) 2 else 0)
        val digitFontSizeSp = minOf(baseSp, maxSafeSp).coerceIn(13, 26)

        val renderedDigitDp = (digitFontSizeSp * safeFontScale).toInt()
        val baseRowHeight = if (isShortViewport) 38 else 44
        val wheelItemHeightDp = maxOf(baseRowHeight, renderedDigitDp + 16).coerceIn(38, 60)

        val baseCardHeight = when {
            isShortViewport -> 74
            isTwoColumn -> 104
            isNarrowViewport -> 86
            else -> 94
        }
        val fontBoostDp = if (safeFontScale > 1.15f) {
            ((safeFontScale - 1.0f) * 24f).toInt()
        } else {
            0
        }
        val frameCardHeightDp = (baseCardHeight + fontBoostDp).coerceIn(74, 128)
        val stepperArrowHeightDp = if (isShortViewport) 32 else 36

        return WheelLayoutSpec(
            isTwoColumn = isTwoColumn,
            isDesktopModal = isTwoColumn,
            isShortViewport = isShortViewport,
            isNarrowViewport = isNarrowViewport,
            useCompactFooter = useCompactFooter,
            maxSheetWidthDp = maxSheetWidthDp,
            wheelItemHeightDp = wheelItemHeightDp,
            digitFontSizeSp = digitFontSizeSp,
            separatorWidthDp = separatorWidthDp,
            frameCardHeightDp = frameCardHeightDp,
            stepperArrowHeightDp = stepperArrowHeightDp,
        )
    }

    fun shouldShowHours(totalDurationMs: Long): Boolean = totalDurationMs >= ONE_HOUR_MS

    fun maxWholeSeconds(totalDurationMs: Long): Long =
        (totalDurationMs.coerceAtLeast(0L) / 1000L)

    fun maxHours(totalDurationMs: Long): Int =
        (maxWholeSeconds(totalDurationMs) / 3600L).toInt().coerceAtLeast(0)

    fun maxMinutes(selectedHours: Int, totalDurationMs: Long): Int {
        val maxSec = maxWholeSeconds(totalDurationMs)
        val maxH = (maxSec / 3600L).toInt()
        val safeH = selectedHours.coerceIn(0, maxH)
        return if (safeH < maxH) {
            59
        } else {
            ((maxSec % 3600L) / 60L).toInt().coerceIn(0, 59)
        }
    }

    fun maxSeconds(selectedHours: Int, selectedMinutes: Int, totalDurationMs: Long): Int {
        val maxSec = maxWholeSeconds(totalDurationMs)
        val maxH = (maxSec / 3600L).toInt()
        val safeH = selectedHours.coerceIn(0, maxH)
        val maxM = maxMinutes(safeH, totalDurationMs)
        val safeM = selectedMinutes.coerceIn(0, maxM)
        return if (safeH < maxH || safeM < maxM) {
            59
        } else {
            (maxSec % 60L).toInt().coerceIn(0, 59)
        }
    }

    fun maxMillisStepIndex(
        selectedHours: Int,
        selectedMinutes: Int,
        selectedSeconds: Int,
        totalDurationMs: Long,
    ): Int {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val maxSec = maxWholeSeconds(safeTotal)
        val maxH = (maxSec / 3600L).toInt()
        val safeH = selectedHours.coerceIn(0, maxH)
        val maxM = maxMinutes(safeH, safeTotal)
        val safeM = selectedMinutes.coerceIn(0, maxM)
        val maxS = maxSeconds(safeH, safeM, safeTotal)
        val safeS = selectedSeconds.coerceIn(0, maxS)
        return if (safeH < maxH || safeM < maxM || safeS < maxS) {
            MAX_MS_STEP_INDEX
        } else {
            val remMs = (safeTotal % 1000L).toInt()
            (remMs / MS_STEP).coerceIn(0, MAX_MS_STEP_INDEX)
        }
    }

    fun decompose(positionMs: Long, totalDurationMs: Long): WheelTimeComponents {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val clampedMs = positionMs.coerceIn(0L, safeTotal)
        val totalSec = (clampedMs / 1000L).coerceIn(0L, maxWholeSeconds(safeTotal))
        val showHours = shouldShowHours(safeTotal)
        val hours = if (showHours) (totalSec / 3600L).toInt() else 0
        val minutes = if (showHours) ((totalSec % 3600L) / 60L).toInt() else (totalSec / 60L).toInt()
        val seconds = (totalSec % 60L).toInt()
        val maxMsIdx = maxMillisStepIndex(hours, minutes, seconds, safeTotal)
        val remMs = (clampedMs % 1000L).toInt()
        val msStepIdx = ((remMs + MS_STEP / 2) / MS_STEP).coerceIn(0, maxMsIdx)
        return WheelTimeComponents(
            hours = hours,
            minutes = minutes,
            seconds = seconds,
            millisStepIndex = msStepIdx,
            showHours = showHours,
        )
    }

    /**
     * Converts wheel `(hours, minutes, seconds, millisStepIndex)` back to milliseconds, clamped
     * cleanly to `[0, totalDurationMs]`. Selecting the video's maximum millisecond step snaps to
     * exact `totalDurationMs` so full-clip end times preserve any trailing `< 50ms` frames.
     */
    fun composeToMs(
        hours: Int,
        minutes: Int,
        seconds: Int,
        millisStepIndex: Int = 0,
        totalDurationMs: Long,
    ): Long {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        if (safeTotal == 0L) return 0L
        val showHours = shouldShowHours(safeTotal)
        val safeH = if (showHours) hours.coerceIn(0, maxHours(safeTotal)) else 0
        val safeM = minutes.coerceIn(0, maxMinutes(safeH, safeTotal))
        val safeS = seconds.coerceIn(0, maxSeconds(safeH, safeM, safeTotal))
        val maxMsIdx = maxMillisStepIndex(safeH, safeM, safeS, safeTotal)
        val safeMsIdx = millisStepIndex.coerceIn(0, maxMsIdx)

        val totalSec = safeH.toLong() * 3600L + safeM.toLong() * 60L + safeS.toLong()
        val maxSec = maxWholeSeconds(safeTotal)
        return if (totalSec >= maxSec && safeMsIdx >= maxMsIdx) {
            safeTotal
        } else {
            (totalSec * 1000L + safeMsIdx.toLong() * MS_STEP.toLong()).coerceIn(0L, safeTotal)
        }
    }

    /**
     * Non-fighting Start update: if the user spins Start past (or too close to) End, End glides
     * forward preserving the previous clip span (clamped to video duration) rather than fighting
     * the user's wheel gesture.
     */
    fun updateStartMs(
        newStartMs: Long,
        currentStartMs: Long,
        currentEndMs: Long,
        totalDurationMs: Long,
        minSpanMs: Long = DEFAULT_WHEEL_MIN_SPAN_MS,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(1L)
        val effectiveMin = minSpanMs.coerceAtMost(safeTotal).coerceAtLeast(1L)
        val maxStart = (safeTotal - effectiveMin).coerceAtLeast(0L)
        val clampedStart = newStartMs.coerceIn(0L, maxStart)
        val safeEnd = currentEndMs.coerceIn(effectiveMin, safeTotal)

        return if (clampedStart + effectiveMin <= safeEnd) {
            clampedStart to safeEnd
        } else {
            val prevSpan = (safeEnd - currentStartMs.coerceIn(0L, safeTotal))
                .coerceAtLeast(effectiveMin)
            val nextEnd = (clampedStart + prevSpan).coerceAtMost(safeTotal)
            clampedStart to nextEnd
        }
    }

    /**
     * Non-fighting End update: if the user spins End before (or too close to) Start, Start steps
     * backward preserving the previous clip span (clamped to >= 0) so the user can smoothly land on
     * any timestamp.
     */
    fun updateEndMs(
        newEndMs: Long,
        currentStartMs: Long,
        currentEndMs: Long,
        totalDurationMs: Long,
        minSpanMs: Long = DEFAULT_WHEEL_MIN_SPAN_MS,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(1L)
        val effectiveMin = minSpanMs.coerceAtMost(safeTotal).coerceAtLeast(1L)
        val clampedEnd = newEndMs.coerceIn(effectiveMin, safeTotal)
        val safeStart = currentStartMs.coerceIn(0L, (safeTotal - effectiveMin).coerceAtLeast(0L))

        return if (safeStart + effectiveMin <= clampedEnd) {
            safeStart to clampedEnd
        } else {
            val prevSpan = (currentEndMs.coerceIn(0L, safeTotal) - safeStart)
                .coerceAtLeast(effectiveMin)
            val nextStart = (clampedEnd - prevSpan)
                .coerceIn(0L, (clampedEnd - effectiveMin).coerceAtLeast(0L))
            nextStart to clampedEnd
        }
    }

    /**
     * Applies a one-tap clip length shortcut (e.g., `10s`, `20s`, `30s`, `1m`) starting from
     * `currentStartMs`. If `currentStartMs + lengthMs` would exceed the end of the video, smoothly
     * pulls `start` back so the user still receives the full requested clip length.
     */
    fun applyQuickLength(
        currentStartMs: Long,
        lengthMs: Long,
        totalDurationMs: Long,
        minSpanMs: Long = DEFAULT_WHEEL_MIN_SPAN_MS,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(1L)
        val effectiveMin = minSpanMs.coerceAtMost(safeTotal).coerceAtLeast(1L)
        val targetSpan = lengthMs.coerceIn(effectiveMin, safeTotal)
        val clampedStart = currentStartMs.coerceIn(0L, (safeTotal - effectiveMin).coerceAtLeast(0L))
        return if (clampedStart + targetSpan <= safeTotal) {
            clampedStart to (clampedStart + targetSpan)
        } else {
            val shiftedStart = (safeTotal - targetSpan).coerceAtLeast(0L)
            shiftedStart to safeTotal
        }
    }

    /**
     * Returns true when `(endMs - startMs)` matches a quick-length preset within +/- 250ms so the
     * matching chip highlights warmly.
     */
    fun matchesQuickLength(startMs: Long, endMs: Long, presetDurationMs: Long): Boolean {
        val span = (endMs - startMs).coerceAtLeast(0L)
        return abs(span - presetDurationMs) <= 250L
    }

    /**
     * Formats a timestamp cleanly for alarm-style pills (`MM:SS` or `MM:SS.mmm` under 1 hour,
     * `H:MM:SS` or `H:MM:SS.mmm` for 1h+).
     */
    fun formatClockTime(
        ms: Long,
        forceHours: Boolean = false,
        showMillis: Boolean = false,
    ): String {
        val safeMs = ms.coerceAtLeast(0L)
        val totalSec = safeMs / 1000L
        val remMs = safeMs % 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        val base = if (forceHours || h > 0L) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%02d:%02d".format(m, s)
        }
        return if (showMillis) {
            "$base.%03d".format(remMs)
        } else {
            base
        }
    }

    /**
     * Formats a clip span concisely for live summary badges (e.g., `20s`, `20.3s`, `1m 20s`, `1h 5m`).
     */
    fun formatCompactSpan(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val totalSec = safeMs / 1000L
        val tenths = (safeMs % 1000L) / 100L
        if (totalSec < 60L) {
            return if (tenths > 0L) {
                "${totalSec}.${tenths}s"
            } else {
                "${totalSec}s"
            }
        }
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return when {
            h > 0L && s > 0L -> "${h}h ${m}m ${s}s"
            h > 0L && m > 0L -> "${h}h ${m}m"
            h > 0L -> "${h}h"
            s > 0L -> "${m}m ${s}s"
            else -> "${m}m"
        }
    }
}
