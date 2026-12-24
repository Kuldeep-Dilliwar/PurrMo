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
}
