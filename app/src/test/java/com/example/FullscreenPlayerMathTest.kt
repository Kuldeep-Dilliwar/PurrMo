package com.example

import com.example.engine.FullscreenPlayerMath
import com.example.engine.RawSubtitleCue
import com.example.engine.VideoScaleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenPlayerMathTest {

    @Test
    fun formatSpeedLabel_andStepSpeed_coverAllOptionsCleanly() {
        assertEquals("0.25×", FullscreenPlayerMath.formatSpeedLabel(0.25f))
        assertEquals("0.5×", FullscreenPlayerMath.formatSpeedLabel(0.5f))
        assertEquals("0.75×", FullscreenPlayerMath.formatSpeedLabel(0.75f))
        assertEquals("1×", FullscreenPlayerMath.formatSpeedLabel(1.0f))
        assertEquals("1.25×", FullscreenPlayerMath.formatSpeedLabel(1.25f))
        assertEquals("1.5×", FullscreenPlayerMath.formatSpeedLabel(1.5f))
        assertEquals("2×", FullscreenPlayerMath.formatSpeedLabel(2.0f))
        assertEquals("0.3×", FullscreenPlayerMath.formatSpeedLabel(0.3f))
        assertEquals("1.15×", FullscreenPlayerMath.formatSpeedLabel(1.15f))

        assertEquals(1.25f, FullscreenPlayerMath.stepSpeed(1.0f, 1), 0.001f)
        assertEquals(0.75f, FullscreenPlayerMath.stepSpeed(1.0f, -1), 0.001f)
        assertEquals(2.0f, FullscreenPlayerMath.stepSpeed(2.0f, 1), 0.001f)
        assertEquals(0.25f, FullscreenPlayerMath.stepSpeed(0.25f, -1), 0.001f)
    }

    @Test
    fun toggleSkipStepSeconds_switchesBetweenFiveAndTen() {
        assertEquals(5, FullscreenPlayerMath.toggleSkipStepSeconds(10))
        assertEquals(10, FullscreenPlayerMath.toggleSkipStepSeconds(5))
    }

    @Test
    fun computeBaseContentSize_respectsFitAndFillModes() {
        // Wide 16:9 video inside tall 1000x2000 portrait phone
        val (fitW, fitH) = FullscreenPlayerMath.computeBaseContentSize(
            containerWidth = 1000f,
            containerHeight = 2000f,
            videoAspectRatio = 16f / 9f,
            scaleMode = VideoScaleMode.FIT,
        )
        assertEquals(1000f, fitW, 0.5f)
        assertEquals(562.5f, fitH, 0.5f)

        val (fillW, fillH) = FullscreenPlayerMath.computeBaseContentSize(
            containerWidth = 1000f,
            containerHeight = 2000f,
            videoAspectRatio = 16f / 9f,
            scaleMode = VideoScaleMode.FILL,
        )
        assertEquals(2000f, fillH, 0.5f)
        assertTrue(fillW > 3500f)
    }

    @Test
    fun clampPanOffset_preventsEdgesFromDetaching() {
        // Unzoomed fit video cannot pan
        val (px0, py0) = FullscreenPlayerMath.clampPanOffset(
            panX = 200f,
            panY = -150f,
            containerWidth = 1000f,
            containerHeight = 1000f,
            baseWidth = 1000f,
            baseHeight = 600f,
            zoomScale = 1.0f,
        )
        assertEquals(0f, px0, 0.01f)
        assertEquals(0f, py0, 0.01f)

        // 2x zoomed 1000x600 video in 1000x1000 viewport -> 2000x1200 -> maxPanX=500, maxPanY=100
        val (px, py) = FullscreenPlayerMath.clampPanOffset(
            panX = 999f,
            panY = -400f,
            containerWidth = 1000f,
            containerHeight = 1000f,
            baseWidth = 1000f,
            baseHeight = 600f,
            zoomScale = 2.0f,
        )
        assertEquals(500f, px, 0.01f)
        assertEquals(-100f, py, 0.01f)
    }

    @Test
    fun doubleTapSeek_andClampSeekTarget_accumulateAndClampProperly() {
        assertEquals(-1, FullscreenPlayerMath.resolveDoubleTapDirection(120f, 1000f))
        assertEquals(1, FullscreenPlayerMath.resolveDoubleTapDirection(760f, 1000f))

        val (dir1, sec1) = FullscreenPlayerMath.accumulateSeekBurst(0, 0, 1, 10)
        assertEquals(1, dir1)
        assertEquals(10, sec1)

        val (dir2, sec2) = FullscreenPlayerMath.accumulateSeekBurst(dir1, sec1, 1, 10)
        assertEquals(1, dir2)
        assertEquals(20, sec2)

        val (dir3, sec3) = FullscreenPlayerMath.accumulateSeekBurst(dir2, sec2, -1, 5)
        assertEquals(-1, dir3)
        assertEquals(5, sec3)

        assertEquals(0L, FullscreenPlayerMath.clampSeekTargetMs(3_000L, -10_000L, 0L, 30_000L))
        assertEquals(30_000L, FullscreenPlayerMath.clampSeekTargetMs(25_000L, 10_000L, 0L, 30_000L))
    }

    @Test
    fun formatTimecode_handlesSecondsMinutesAndHours() {
        assertEquals("0:00", FullscreenPlayerMath.formatTimecode(0L))
        assertEquals("0:42", FullscreenPlayerMath.formatTimecode(42_800L))
        assertEquals("3:05", FullscreenPlayerMath.formatTimecode(185_000L))
        assertEquals("1:02:09", FullscreenPlayerMath.formatTimecode(3_729_000L))
    }

    @Test
    fun subtitleLookup_sanitizesTagsAndFindsOverlappingCues() {
        val rawCues = listOf(
            RawSubtitleCue(startTimeUs = 1_000_000L, endTimeUs = 4_000_000L, text = "{\\an8}<i>Hello\\Nworld!</i>"),
            RawSubtitleCue(startTimeUs = 2_500_000L, endTimeUs = 5_000_000L, text = "Meow!"),
            RawSubtitleCue(startTimeUs = 8_000_000L, endTimeUs = 10_000_000L, text = "Purr-fect."),
        )
        val windows = FullscreenPlayerMath.buildSubtitleWindows(rawCues)
        assertEquals(3, windows.size)
        assertNull(FullscreenPlayerMath.findActiveSubtitleText(windows, 500_000L))
        assertEquals("Hello\nworld!", FullscreenPlayerMath.findActiveSubtitleText(windows, 1_500_000L))
        assertEquals("Hello\nworld!\nMeow!", FullscreenPlayerMath.findActiveSubtitleText(windows, 3_000_000L))
        assertEquals("Purr-fect.", FullscreenPlayerMath.findActiveSubtitleText(windows, 9_000_000L))
    }

    @Test
    fun subtitleLookup_retainsLongRunningCueBehindManyShortCues() {
        val rawCues = buildList {
            add(RawSubtitleCue(startTimeUs = 0L, endTimeUs = 30_000_000L, text = "SIGN"))
            for (i in 0 until 12) {
                val startUs = (i + 1) * 1_500_000L
                add(RawSubtitleCue(startTimeUs = startUs, endTimeUs = startUs + 1_200_000L, text = "Line $i"))
            }
        }
        val windows = FullscreenPlayerMath.buildSubtitleWindows(rawCues)
        // At 18.5s, "Line 11" starts at 18.0s and ends at 19.2s, while "SIGN" started 12 cues earlier
        assertEquals(
            "SIGN\nLine 11",
            FullscreenPlayerMath.findActiveSubtitleText(windows, 18_500_000L),
        )
    }

    @Test
    fun trimWindow_normalizesBoundsLoopsAndMapsRelativeScrubPositions() {
        // Matches user's recording: 15s clip trimmed to 00:08.595..00:10.685
        val trimmed = FullscreenPlayerMath.resolveTrimWindow(
            rawTrimStartMs = 8_595L,
            rawTrimEndMs = 10_685L,
            totalDurationMs = 15_000L,
        )
        assertTrue(trimmed.isTrimmed)
        assertEquals(8_595L, trimmed.startMs)
        assertEquals(10_685L, trimmed.endMs)
        assertEquals(2_090L, trimmed.durationMs)

        // Initial handoff clamped strictly inside trim window; restarts if already at end
        assertEquals(8_595L, FullscreenPlayerMath.resolveInitialTrimPositionMs(0L, trimmed))
        assertEquals(9_200L, FullscreenPlayerMath.resolveInitialTrimPositionMs(9_200L, trimmed))
        assertEquals(8_595L, FullscreenPlayerMath.resolveInitialTrimPositionMs(10_650L, trimmed))
        assertEquals(8_595L, FullscreenPlayerMath.resolveInitialTrimPositionMs(14_000L, trimmed))

        // Loop triggers right at Trim End, not mid-clip
        assertTrue(!FullscreenPlayerMath.shouldLoopAtTrimEnd(9_500L, trimmed))
        assertTrue(FullscreenPlayerMath.shouldLoopAtTrimEnd(10_610L, trimmed))
        assertTrue(FullscreenPlayerMath.shouldLoopAtTrimEnd(12_000L, trimmed))

        // Scrub bar maps 0:00..2.09s <-> 8.595s..10.685s
        assertEquals(0L, FullscreenPlayerMath.toTrimRelativeMs(8_595L, trimmed))
        assertEquals(1_000L, FullscreenPlayerMath.toTrimRelativeMs(9_595L, trimmed))
        assertEquals(2_090L, FullscreenPlayerMath.toTrimRelativeMs(14_000L, trimmed))
        assertEquals(9_595L, FullscreenPlayerMath.toAbsoluteFromTrimRelativeMs(1_000L, trimmed))
        assertEquals(10_685L, FullscreenPlayerMath.toAbsoluteFromTrimRelativeMs(9_999L, trimmed))

        // Untrimmed full clip leaves range untouched and does not force loop
        val untrimmed = FullscreenPlayerMath.resolveTrimWindow(
            rawTrimStartMs = 0L,
            rawTrimEndMs = Long.MAX_VALUE,
            totalDurationMs = 15_000L,
        )
        assertTrue(!untrimmed.isTrimmed)
        assertEquals(0L, untrimmed.startMs)
        assertEquals(15_000L, untrimmed.endMs)
        assertTrue(!FullscreenPlayerMath.shouldLoopAtTrimEnd(14_990L, untrimmed))
        assertEquals(9_000L, FullscreenPlayerMath.toTrimRelativeMs(9_000L, untrimmed))
        assertEquals(9_000L, FullscreenPlayerMath.toAbsoluteFromTrimRelativeMs(9_000L, untrimmed))

        // Degenerate trim bounds fall back safely to full clip
        val degenerate = FullscreenPlayerMath.resolveTrimWindow(
            rawTrimStartMs = 10_000L,
            rawTrimEndMs = 8_000L,
            totalDurationMs = 15_000L,
        )
        assertTrue(!degenerate.isTrimmed)
        assertEquals(0L, degenerate.startMs)
        assertEquals(15_000L, degenerate.endMs)
    }
}
