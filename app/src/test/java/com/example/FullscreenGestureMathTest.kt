package com.example

import com.example.engine.FullscreenGestureMath
import com.example.engine.SwipeControlKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenGestureMathTest {

    @Test
    fun resolveSwipeZone_respectsLeftRightDeadZoneZoomAndOverlays() {
        // Left zone -> Brightness, Right zone -> Volume
        assertEquals(
            SwipeControlKind.BRIGHTNESS,
            FullscreenGestureMath.resolveSwipeZone(200f, 1000f, 48f, 1.0f, false),
        )
        assertEquals(
            SwipeControlKind.VOLUME,
            FullscreenGestureMath.resolveSwipeZone(750f, 1000f, 48f, 1.0f, false),
        )

        // Outer system back-gesture dead-zones ignored
        assertEquals(
            SwipeControlKind.NONE,
            FullscreenGestureMath.resolveSwipeZone(20f, 1000f, 48f, 1.0f, false),
        )
        assertEquals(
            SwipeControlKind.NONE,
            FullscreenGestureMath.resolveSwipeZone(980f, 1000f, 48f, 1.0f, false),
        )

        // Blocked while zoomed in or overlay picker open
        assertEquals(
            SwipeControlKind.NONE,
            FullscreenGestureMath.resolveSwipeZone(200f, 1000f, 48f, 1.5f, false),
        )
        assertEquals(
            SwipeControlKind.NONE,
            FullscreenGestureMath.resolveSwipeZone(750f, 1000f, 48f, 1.0f, true),
        )
    }

    @Test
    fun dragLock_distinguishesVerticalFromHorizontalDrags() {
        assertTrue(FullscreenGestureMath.isVerticalDragLocked(totalDx = 8f, totalDy = -40f, touchSlopPx = 20f))
        assertFalse(FullscreenGestureMath.isVerticalDragLocked(totalDx = 35f, totalDy = -40f, touchSlopPx = 20f))
        assertFalse(FullscreenGestureMath.isVerticalDragLocked(totalDx = 0f, totalDy = -12f, touchSlopPx = 20f))

        assertTrue(FullscreenGestureMath.isHorizontalDragAborted(totalDx = 45f, totalDy = 10f, touchSlopPx = 20f))
        assertFalse(FullscreenGestureMath.isHorizontalDragAborted(totalDx = 45f, totalDy = 40f, touchSlopPx = 20f))
    }

    @Test
    fun applyVerticalDelta_increasesUpwardAndClampsSmoothly() {
        // Container height 1000px -> full range travel = 650px
        val halfUp = FullscreenGestureMath.applyVerticalDelta(0.2f, deltaYPx = -325f, containerHeightPx = 1000f)
        assertEquals(0.7f, halfUp, 0.001f)

        val clampedMax = FullscreenGestureMath.applyVerticalDelta(0.9f, deltaYPx = -500f, containerHeightPx = 1000f)
        assertEquals(1.0f, clampedMax, 0.001f)

        val clampedMin = FullscreenGestureMath.applyVerticalDelta(0.1f, deltaYPx = 500f, containerHeightPx = 1000f)
        assertEquals(0.0f, clampedMin, 0.001f)
    }

    @Test
    fun brightnessMapping_roundTripsAndFallsBackToSystemValue() {
        assertEquals(
            FullscreenGestureMath.MIN_WINDOW_BRIGHTNESS,
            FullscreenGestureMath.normalizedToWindowBrightness(0f),
            0.001f,
        )
        assertEquals(
            1.0f,
            FullscreenGestureMath.normalizedToWindowBrightness(1f),
            0.001f,
        )
        val midWin = FullscreenGestureMath.normalizedToWindowBrightness(0.5f)
        assertEquals(0.5f, FullscreenGestureMath.initialBrightnessNormalized(midWin, 10), 0.01f)

        // Negative window override falls back to Settings.System brightness (0..maxSystemBrightness)
        assertEquals(0.5f, FullscreenGestureMath.initialBrightnessNormalized(-1f, 128), 0.02f)
        assertEquals(0.5f, FullscreenGestureMath.initialBrightnessNormalized(-1f, 2048, maxSystemBrightness = 4095), 0.01f)
        assertEquals(0.5f, FullscreenGestureMath.initialBrightnessNormalized(-1f, 128, maxSystemBrightness = 0), 0.02f)
        assertEquals(0.5f, FullscreenGestureMath.initialBrightnessNormalized(-1f, null), 0.001f)
    }

    @Test
    fun volumeStepMapping_convertsCleanlyAcrossDiscreteSteps() {
        assertEquals(0, FullscreenGestureMath.normalizedToVolumeStep(0f, 15))
        assertEquals(15, FullscreenGestureMath.normalizedToVolumeStep(1f, 15))
        assertEquals(8, FullscreenGestureMath.normalizedToVolumeStep(0.5f, 15))
        assertEquals(0.5f, FullscreenGestureMath.volumeStepToNormalized(10, 20), 0.001f)
        assertEquals(0, FullscreenGestureMath.normalizedToVolumeStep(0.8f, 0))
        assertEquals(0f, FullscreenGestureMath.volumeStepToNormalized(5, 0), 0.001f)
    }

    @Test
    fun boundaryHaptic_firesOncePerEdgeAndResetsWhenLeaving() {
        val (hitTop, latchTop) = FullscreenGestureMath.evaluateBoundaryHaptic(0.95f, 1.0f, 0)
        assertTrue(hitTop)
        assertEquals(1, latchTop)

        // Staying pinned at 100% must NOT vibrate repeatedly
        val (stillTop, latchStillTop) = FullscreenGestureMath.evaluateBoundaryHaptic(1.0f, 1.0f, latchTop)
        assertFalse(stillTop)
        assertEquals(1, latchStillTop)

        // Pulling away resets latch
        val (midMove, latchMid) = FullscreenGestureMath.evaluateBoundaryHaptic(1.0f, 0.8f, latchStillTop)
        assertFalse(midMove)
        assertEquals(0, latchMid)

        // Hitting bottom pulses once
        val (hitBottom, latchBottom) = FullscreenGestureMath.evaluateBoundaryHaptic(0.05f, 0.0f, latchMid)
        assertTrue(hitBottom)
        assertEquals(-1, latchBottom)
    }
}
