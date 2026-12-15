package com.example

import androidx.compose.ui.input.pointer.PointerType
import com.example.ui.components.PurrTooltipPlacementMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PurrTooltipPlacementTest {

    @Test
    fun hoverPointerEligibility_allowsOnlyMouseAndStylus() {
        assertTrue(PurrTooltipPlacementMath.isHoverPointerEligible(PointerType.Mouse))
        assertTrue(PurrTooltipPlacementMath.isHoverPointerEligible(PointerType.Stylus))
        assertFalse(PurrTooltipPlacementMath.isHoverPointerEligible(PointerType.Touch))
        assertFalse(PurrTooltipPlacementMath.isHoverPointerEligible(PointerType.Eraser))
        assertFalse(PurrTooltipPlacementMath.isHoverPointerEligible(PointerType.Unknown))
    }

    @Test
    fun hoverDwellDelay_isGentleEnoughToPreventQuickPassFlashing() {
        assertTrue(PurrTooltipPlacementMath.HOVER_DWELL_MS in 300L..700L)
        assertEquals(450L, PurrTooltipPlacementMath.HOVER_DWELL_MS)
    }

    @Test
    fun resolvePosition_placesCenteredAboveAnchorWhenRoomExists() {
        val pos = PurrTooltipPlacementMath.resolvePositionPx(
            anchorLeftPx = 400,
            anchorTopPx = 500,
            anchorRightPx = 480,
            anchorBottomPx = 548,
            tooltipWidthPx = 200,
            tooltipHeightPx = 40,
            hostWidthPx = 1080,
            hostHeightPx = 1920,
            gapPx = 12,
            edgeMarginPx = 16,
        )

        // Anchor centerX = 440 -> desiredX = 440 - 100 = 340
        // Above anchor = 500 - 40 - 12 = 448
        assertEquals(340, pos.x)
        assertEquals(448, pos.y)
    }

    @Test
    fun resolvePosition_flipsBelowAnchorForTopBarIcons() {
        val pos = PurrTooltipPlacementMath.resolvePositionPx(
            anchorLeftPx = 920,
            anchorTopPx = 16,
            anchorRightPx = 968,
            anchorBottomPx = 64,
            tooltipWidthPx = 240,
            tooltipHeightPx = 42,
            hostWidthPx = 1080,
            hostHeightPx = 1920,
            gapPx = 10,
            edgeMarginPx = 16,
        )

        // Cannot fit above (16 - 42 - 10 = -36 < 16) -> flips cleanly below (64 + 10 = 74)
        // Desired X = 944 - 120 = 824 -> maxX = 1080 - 240 - 16 = 824
        assertEquals(824, pos.x)
        assertEquals(74, pos.y)
    }

    @Test
    fun resolvePosition_clampsRightEdgeForThemeToggleButton() {
        val pos = PurrTooltipPlacementMath.resolvePositionPx(
            anchorLeftPx = 1020,
            anchorTopPx = 20,
            anchorRightPx = 1068,
            anchorBottomPx = 68,
            tooltipWidthPx = 260,
            tooltipHeightPx = 40,
            hostWidthPx = 1080,
            hostHeightPx = 1920,
            gapPx = 10,
            edgeMarginPx = 16,
        )

        // Clamps flush to right margin: 1080 - 260 - 16 = 804
        assertEquals(804, pos.x)
        assertEquals(78, pos.y)
    }

    @Test
    fun resolvePosition_clampsLeftEdgeForLeftmostTrimPill() {
        val pos = PurrTooltipPlacementMath.resolvePositionPx(
            anchorLeftPx = 12,
            anchorTopPx = 700,
            anchorRightPx = 100,
            anchorBottomPx = 748,
            tooltipWidthPx = 280,
            tooltipHeightPx = 40,
            hostWidthPx = 1080,
            hostHeightPx = 1920,
            gapPx = 10,
            edgeMarginPx = 16,
        )

        // Anchor centerX = 56 -> desiredX = -84 -> clamped to edgeMarginPx = 16
        assertEquals(16, pos.x)
        assertEquals(650, pos.y)
    }

    @Test
    fun resolvePosition_handlesUltraCompactViewportWithoutCrashing() {
        val pos = PurrTooltipPlacementMath.resolvePositionPx(
            anchorLeftPx = 40,
            anchorTopPx = 30,
            anchorRightPx = 88,
            anchorBottomPx = 78,
            tooltipWidthPx = 300,
            tooltipHeightPx = 50,
            hostWidthPx = 240,
            hostHeightPx = 90,
            gapPx = 10,
            edgeMarginPx = 16,
        )

        assertEquals(16, pos.x)
        assertEquals(16, pos.y)
    }
}
