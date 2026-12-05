package com.example

import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutAction
import com.example.ui.input.StudioShortcutResolver
import com.example.ui.input.WheelShortcutAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioDesktopInputTest {

    @Test
    fun `studio shortcuts resolve playback trim mute and render when video is active`() {
        assertEquals(
            StudioShortcutAction.TOGGLE_PLAY_PAUSE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.SPACE,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.TOGGLE_PLAY_PAUSE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.K,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.LEFT,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.RIGHT,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_BACKWARD_FINE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.LEFT,
                isShiftPressed = true,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_FORWARD_FINE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.RIGHT,
                isShiftPressed = true,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SET_TRIM_START,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.I,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SET_TRIM_END,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.O,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.TOGGLE_MUTE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.M,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.START_RENDER,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ENTER,
                isCtrlOrMetaPressed = true,
                hasActiveVideo = true,
            ),
        )
    }

    @Test
    fun `text input focus blocks studio playback shortcuts while preserving Escape`() {
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.SPACE,
                isTextInputFocused = true,
                hasActiveVideo = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.LEFT,
                isTextInputFocused = true,
                hasActiveVideo = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ENTER,
                isCtrlOrMetaPressed = true,
                isTextInputFocused = true,
                hasActiveVideo = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.DISMISS,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ESCAPE,
                isTextInputFocused = true,
                hasActiveVideo = true,
            ),
        )
    }

    @Test
    fun `open overlays block background playback shortcuts while allowing Escape dismiss`() {
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.SPACE,
                hasActiveVideo = true,
                hasOverlayOpen = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.I,
                hasActiveVideo = true,
                hasOverlayOpen = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.DISMISS,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ESCAPE,
                hasActiveVideo = false,
                hasOverlayOpen = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ESCAPE,
                isTextInputFocused = false,
                hasOverlayOpen = false,
                hasActiveVideo = true,
            ),
        )
    }

    @Test
    fun `shortcuts require Studio tab and an active video`() {
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.SPACE,
                isOnStudioTab = false,
                hasActiveVideo = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.SPACE,
                isOnStudioTab = true,
                hasActiveVideo = false,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.ENTER,
                isCtrlOrMetaPressed = false,
                hasActiveVideo = true,
            ),
        )
    }

    @Test
    fun `time wheel shortcuts support fine coarse tab apply and escape`() {
        assertEquals(WheelShortcutAction.STEP_UP, StudioShortcutResolver.resolveWheelKey(ShortcutKey.UP))
        assertEquals(WheelShortcutAction.STEP_DOWN, StudioShortcutResolver.resolveWheelKey(ShortcutKey.DOWN))
        assertEquals(
            WheelShortcutAction.STEP_UP_COARSE,
            StudioShortcutResolver.resolveWheelKey(ShortcutKey.UP, isShiftPressed = true),
        )
        assertEquals(
            WheelShortcutAction.STEP_DOWN_COARSE,
            StudioShortcutResolver.resolveWheelKey(ShortcutKey.DOWN, isShiftPressed = true),
        )
        assertEquals(WheelShortcutAction.SWITCH_TARGET, StudioShortcutResolver.resolveWheelKey(ShortcutKey.TAB))
        assertEquals(WheelShortcutAction.APPLY, StudioShortcutResolver.resolveWheelKey(ShortcutKey.ENTER))
        assertEquals(WheelShortcutAction.DISMISS, StudioShortcutResolver.resolveWheelKey(ShortcutKey.ESCAPE))
        assertNull(StudioShortcutResolver.resolveWheelKey(ShortcutKey.SPACE))
    }

    @Test
    fun `mouse wheel translator converts negative scroll to +1 positive to -1 and ignores jitter`() {
        assertEquals(1, StudioShortcutResolver.mouseWheelToStepDelta(-1.0f))
        assertEquals(-1, StudioShortcutResolver.mouseWheelToStepDelta(1.0f))
        assertEquals(0, StudioShortcutResolver.mouseWheelToStepDelta(0.0f))
        assertEquals(0, StudioShortcutResolver.mouseWheelToStepDelta(0.02f))
        assertEquals(0, StudioShortcutResolver.mouseWheelToStepDelta(-0.02f))
        assertEquals(0, StudioShortcutResolver.mouseWheelToStepDelta(Float.NaN))
        assertEquals(0, StudioShortcutResolver.mouseWheelToStepDelta(Float.POSITIVE_INFINITY))
    }

    @Test
    fun `multi-display layout breakpoints and video stage height stay viewport safe`() {
        assertFalse(StudioShortcutResolver.isDesktopModalWidth(412))
        assertTrue(StudioShortcutResolver.isDesktopModalWidth(600))

        // Portrait phones remain single-pane with standard top bar
        assertFalse(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 412, availableHeightDp = 915))
        assertFalse(StudioShortcutResolver.isCompactLandscapeHeight(915))
        assertFalse(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 580, availableHeightDp = 900))

        // Rotated landscape phones activate compact landscape header + two-pane Studio
        assertTrue(StudioShortcutResolver.isCompactLandscapeHeight(360))
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 560, availableHeightDp = 360))
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 620, availableHeightDp = 360))
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 720, availableHeightDp = 380))

        // Medium tablets (after 80dp NavigationRail) and PC / Waydroid activate two-pane Studio
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 640, availableHeightDp = 960))
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 720, availableHeightDp = 960))
        assertFalse(StudioShortcutResolver.isCompactLandscapeHeight(960))
        assertTrue(StudioShortcutResolver.isTwoPaneStudio(availableWidthDp = 1280, availableHeightDp = 720))

        // Short landscape phone viewport stays safely bounded in both single-pane and two-pane modes
        val shortSinglePaneMax = StudioShortcutResolver.resolveVideoStageMaxHeightDp(
            viewportHeightDp = 400,
            isTwoPane = false,
        )
        assertTrue(shortSinglePaneMax in 160..200)

        val shortLandscapeTwoPaneMax = StudioShortcutResolver.resolveVideoStageMaxHeightDp(
            viewportHeightDp = 340,
            isTwoPane = true,
        )
        assertTrue(shortLandscapeTwoPaneMax in 150..220)

        // Wide desktop / Waydroid window scales comfortably without overflowing
        val desktopMax = StudioShortcutResolver.resolveVideoStageMaxHeightDp(
            viewportHeightDp = 720,
            isTwoPane = true,
        )
        assertTrue(desktopMax in 350..440)
    }

    @Test
    fun `shortcut guide entries cover all documented PC and Waydroid controls`() {
        val entries = StudioShortcutResolver.STUDIO_SHORTCUT_GUIDE_ENTRIES
        assertTrue(entries.size >= 7)
        assertTrue(entries.all { it.keys.isNotBlank() && it.description.isNotBlank() })
        assertTrue(entries.any { it.keys.contains("Space") })
        assertTrue(entries.any { it.keys.contains("Esc") })
        assertTrue(entries.any { it.keys.contains("Scroll Wheel") })
    }
}
