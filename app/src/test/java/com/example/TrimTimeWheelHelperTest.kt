package com.example

import com.example.engine.TrimTimeWheelHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimTimeWheelHelperTest {

    @Test
    fun smartHourVisibility_onlyEnablesHoursForOneHourOrLongerVideos() {
        assertFalse(TrimTimeWheelHelper.shouldShowHours(0L))
        assertFalse(TrimTimeWheelHelper.shouldShowHours(59 * 60_000L + 59_999L))
        assertTrue(TrimTimeWheelHelper.shouldShowHours(60 * 60_000L))
        assertTrue(TrimTimeWheelHelper.shouldShowHours(2 * 3_600_000L + 15 * 60_000L))
    }

    @Test
    fun dynamicColumnCaps_respectExactVideoDurationIncludingMilliseconds() {
        // 4m 32.640s video (no hours column; final second max ms step = 640 / 50 = 12 -> 600ms)
        val shortDur = (4 * 60 + 32) * 1000L + 640L
        assertEquals(0, TrimTimeWheelHelper.maxHours(shortDur))
        assertEquals(4, TrimTimeWheelHelper.maxMinutes(0, shortDur))
        assertEquals(59, TrimTimeWheelHelper.maxSeconds(0, 3, shortDur))
        assertEquals(32, TrimTimeWheelHelper.maxSeconds(0, 4, shortDur))
        assertEquals(19, TrimTimeWheelHelper.maxMillisStepIndex(0, 4, 31, shortDur)) // 950ms allowed
        assertEquals(12, TrimTimeWheelHelper.maxMillisStepIndex(0, 4, 32, shortDur)) // 600ms cap at final sec

        // 2h 15m 40.350s movie (final second max ms step = 350 / 50 = 7 -> 350ms)
        val movieDur = (2 * 3600 + 15 * 60 + 40) * 1000L + 350L
        assertEquals(2, TrimTimeWheelHelper.maxHours(movieDur))
        assertEquals(59, TrimTimeWheelHelper.maxMinutes(0, movieDur))
        assertEquals(59, TrimTimeWheelHelper.maxMinutes(1, movieDur))
        assertEquals(15, TrimTimeWheelHelper.maxMinutes(2, movieDur))
        assertEquals(59, TrimTimeWheelHelper.maxSeconds(1, 59, movieDur))
        assertEquals(59, TrimTimeWheelHelper.maxSeconds(2, 14, movieDur))
        assertEquals(40, TrimTimeWheelHelper.maxSeconds(2, 15, movieDur))
        assertEquals(19, TrimTimeWheelHelper.maxMillisStepIndex(2, 15, 39, movieDur))
        assertEquals(7, TrimTimeWheelHelper.maxMillisStepIndex(2, 15, 40, movieDur))
    }

    @Test
    fun decomposeAndCompose_roundTripMillisecondsAndPreserveTrailingTailAtEnd() {
        val movieDur = (1 * 3600 + 23 * 60 + 45) * 1000L + 640L
        val midPos = (1 * 3600 + 5 * 60 + 9) * 1000L + 350L
        val mid = TrimTimeWheelHelper.decompose(midPos, movieDur)
        assertTrue(mid.showHours)
        assertEquals(1, mid.hours)
        assertEquals(5, mid.minutes)
        assertEquals(9, mid.seconds)
        assertEquals(7, mid.millisStepIndex) // 7 * 50ms = 350ms
        assertEquals(350, mid.millis)
        assertEquals(
            midPos,
            TrimTimeWheelHelper.composeToMs(
                hours = mid.hours,
                minutes = mid.minutes,
                seconds = mid.seconds,
                millisStepIndex = mid.millisStepIndex,
                totalDurationMs = movieDur,
            ),
        )

        // Selecting max ms step on final second (1:23:45.600) restores exact totalDurationMs (1:23:45.640)
        val end = TrimTimeWheelHelper.decompose(movieDur, movieDur)
        assertEquals(1, end.hours)
        assertEquals(23, end.minutes)
        assertEquals(45, end.seconds)
        assertEquals(12, end.millisStepIndex)
        assertEquals(
            movieDur,
            TrimTimeWheelHelper.composeToMs(
                hours = end.hours,
                minutes = end.minutes,
                seconds = end.seconds,
                millisStepIndex = end.millisStepIndex,
                totalDurationMs = movieDur,
            ),
        )
    }

    @Test
    fun nonFightingBoundSync_glidesOppositeBoundWhenCrossingStartOrEnd() {
        val total = 3_600_000L // 1 hour

        // User had a 20s window (01:00..01:20) and spins Start straight to 45:00.350 -> End glides to 45:20.350!
        val (s1, e1) = TrimTimeWheelHelper.updateStartMs(
            newStartMs = 45 * 60_000L + 350L,
            currentStartMs = 60_000L,
            currentEndMs = 80_000L,
            totalDurationMs = total,
        )
        assertEquals(45 * 60_000L + 350L, s1)
        assertEquals(45 * 60_000L + 20_350L, e1)

        // User spins End before Start -> Start glides backward preserving 20s span!
        val (s2, e2) = TrimTimeWheelHelper.updateEndMs(
            newEndMs = 10 * 60_000L,
            currentStartMs = s1,
            currentEndMs = e1,
            totalDurationMs = total,
        )
        assertEquals(10 * 60_000L - 20_000L, s2)
        assertEquals(10 * 60_000L, e2)

        // Normal non-crossing Start update leaves End untouched
        val (s3, e3) = TrimTimeWheelHelper.updateStartMs(
            newStartMs = 9 * 60_000L + 500L,
            currentStartMs = s2,
            currentEndMs = e2,
            totalDurationMs = total,
        )
        assertEquals(9 * 60_000L + 500L, s3)
        assertEquals(10 * 60_000L, e3)
    }

    @Test
    fun applyQuickLength_setsExact20sClipAndShiftsStartNearVideoEnd() {
        val total = 600_000L // 10:00

        // Grab 20s starting at 04:12.250 -> 04:12.250..04:32.250
        val start = (4 * 60 + 12) * 1000L + 250L
        val (s1, e1) = TrimTimeWheelHelper.applyQuickLength(start, 20_000L, total)
        assertEquals(start, s1)
        assertEquals(start + 20_000L, e1)
        assertTrue(TrimTimeWheelHelper.matchesQuickLength(s1, e1, 20_000L))
        assertFalse(TrimTimeWheelHelper.matchesQuickLength(s1, e1, 30_000L))

        // Grab 20s when Start is at 09:50 (only 10s left) -> shifts cleanly to 09:40..10:00
        val nearEnd = (9 * 60 + 50) * 1000L
        val (s2, e2) = TrimTimeWheelHelper.applyQuickLength(nearEnd, 20_000L, total)
        assertEquals((9 * 60 + 40) * 1000L, s2)
        assertEquals(total, e2)
    }

    @Test
    fun formattingHelpers_renderCleanClockWithMillisAndCompactSpans() {
        assertEquals("04:12", TrimTimeWheelHelper.formatClockTime((4 * 60 + 12) * 1000L))
        assertEquals(
            "04:12.350",
            TrimTimeWheelHelper.formatClockTime((4 * 60 + 12) * 1000L + 350L, showMillis = true),
        )
        assertEquals("0:04:12", TrimTimeWheelHelper.formatClockTime((4 * 60 + 12) * 1000L, forceHours = true))
        assertEquals(
            "1:23:45.050",
            TrimTimeWheelHelper.formatClockTime((3600 + 23 * 60 + 45) * 1000L + 50L, showMillis = true),
        )

        assertEquals("20s", TrimTimeWheelHelper.formatCompactSpan(20_000L))
        assertEquals("20.3s", TrimTimeWheelHelper.formatCompactSpan(20_350L))
        assertEquals("1m 20s", TrimTimeWheelHelper.formatCompactSpan(80_000L))
        assertEquals("1h 5m", TrimTimeWheelHelper.formatCompactSpan((3600 + 5 * 60) * 1000L))
    }

    @Test
    fun resolveWheelLayoutSpec_adaptsCleanlyAcrossAllSixDeviceProfiles() {
        // 1. Foldable cover screen (300x720dp) with 4-column HR:MIN:SEC.MS
        val foldableCover = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 300,
            availableHeightDp = 720,
            fontScale = 1.0f,
            showHours = true,
        )
        assertFalse(foldableCover.isTwoColumn)
        assertTrue(foldableCover.isNarrowViewport)
        assertTrue(foldableCover.useCompactFooter)
        assertTrue(foldableCover.digitFontSizeSp in 13..20)
        assertTrue(foldableCover.wheelItemHeightDp >= foldableCover.digitFontSizeSp + 16)

        // 2. Compact phone (360x740dp) at 1.8x accessibility font scale with 4 columns
        val largeFontPhone = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 360,
            availableHeightDp = 740,
            fontScale = 1.8f,
            showHours = true,
        )
        assertFalse(largeFontPhone.isTwoColumn)
        assertTrue(largeFontPhone.useCompactFooter)
        val renderedDigitDp = (largeFontPhone.digitFontSizeSp * 1.8f).toInt()
        assertTrue(
            "Row height (${largeFontPhone.wheelItemHeightDp}dp) must house scaled digits (${renderedDigitDp}dp)",
            largeFontPhone.wheelItemHeightDp >= renderedDigitDp + 14,
        )
        assertTrue(largeFontPhone.frameCardHeightDp >= 104)

        // 3. Standard portrait phone (412x915dp)
        val standardPhone = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 412,
            availableHeightDp = 915,
            fontScale = 1.0f,
            showHours = false,
        )
        assertFalse(standardPhone.isTwoColumn)
        assertFalse(standardPhone.useCompactFooter)
        assertEquals(26, standardPhone.digitFontSizeSp)
        assertEquals(44, standardPhone.wheelItemHeightDp)
        assertEquals(94, standardPhone.frameCardHeightDp)

        // 4. Rotated landscape phone (800x360dp) -> side-by-side 2-column & compact heights
        val landscapePhone = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 800,
            availableHeightDp = 360,
            fontScale = 1.0f,
            showHours = false,
        )
        assertTrue(landscapePhone.isTwoColumn)
        assertTrue(landscapePhone.isShortViewport)
        assertFalse(landscapePhone.useCompactFooter)
        assertEquals(780, landscapePhone.maxSheetWidthDp)
        assertTrue(landscapePhone.frameCardHeightDp <= 80)

        // 5. Tablet (840x1080dp) with 1h+ video
        val tablet = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 840,
            availableHeightDp = 1080,
            fontScale = 1.0f,
            showHours = true,
        )
        assertTrue(tablet.isTwoColumn)
        assertFalse(tablet.isShortViewport)
        assertEquals(780, tablet.maxSheetWidthDp)
        assertTrue(tablet.frameCardHeightDp >= 100)

        // 6. Desktop / Waydroid window (1280x720dp) + non-finite fontScale guard
        val waydroid = TrimTimeWheelHelper.resolveWheelLayoutSpec(
            availableWidthDp = 1280,
            availableHeightDp = 720,
            fontScale = Float.NaN,
            showHours = false,
        )
        assertTrue(waydroid.isTwoColumn)
        assertEquals(780, waydroid.maxSheetWidthDp)
        assertEquals(26, waydroid.digitFontSizeSp)
        assertEquals(waydroid.wheelItemHeightDp * 3, waydroid.wheelTotalHeightDp)
    }

    @Test
    fun quickNudgePresets_coverSymmetricFineAndCoarseSteps() {
        val deltas = TrimTimeWheelHelper.QUICK_NUDGE_PRESETS.map { it.deltaMs }
        assertEquals(listOf(-1_000L, -50L, 50L, 1_000L), deltas)
    }
}
