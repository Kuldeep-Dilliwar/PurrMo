package com.example

import com.example.ui.input.FullscreenTvFocusTarget
import com.example.ui.input.FullscreenTvKeyAction
import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutAction
import com.example.ui.input.StudioShortcutResolver
import com.example.ui.input.TvVideoPickerStrategy
import com.example.ui.input.WheelShortcutAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSupportAndPickerTest {

    @Test
    fun tvMode_leavesDpadLeftAndRightFreeForFocusNavigation() {
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.LEFT,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.RIGHT,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        // Desktop/Waydroid continues to seek with Left/Right arrows
        assertEquals(
            StudioShortcutAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.LEFT,
                hasActiveVideo = true,
                isTelevisionMode = false,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.RIGHT,
                hasActiveVideo = true,
                isTelevisionMode = false,
            ),
        )
    }

    @Test
    fun tvRemoteMediaKeys_controlPlaybackAndRespectOverlays() {
        assertEquals(
            StudioShortcutAction.TOGGLE_PLAY_PAUSE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_PLAY_PAUSE,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.TOGGLE_PLAY_PAUSE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_PLAY,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.TOGGLE_PLAY_PAUSE,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_PAUSE,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_REWIND,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            StudioShortcutAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_FAST_FORWARD,
                hasActiveVideo = true,
                isTelevisionMode = true,
            ),
        )
        // Suppressed when an overlay modal is open
        assertNull(
            StudioShortcutResolver.resolveStudioKey(
                key = ShortcutKey.MEDIA_PLAY_PAUSE,
                hasActiveVideo = true,
                hasOverlayOpen = true,
                isTelevisionMode = true,
            ),
        )
    }

    @Test
    fun timeWheel_onTvPreservesDpadTraversalAndSupportsMediaKeys() {
        assertNull(
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.LEFT,
                isTelevisionMode = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.RIGHT,
                isTelevisionMode = true,
            ),
        )
        assertNull(
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.ENTER,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            WheelShortcutAction.DISMISS,
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.ESCAPE,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            WheelShortcutAction.STEP_UP_COARSE,
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.MEDIA_FAST_FORWARD,
                isTelevisionMode = true,
            ),
        )
        assertEquals(
            WheelShortcutAction.STEP_DOWN_COARSE,
            StudioShortcutResolver.resolveWheelKey(
                key = ShortcutKey.MEDIA_REWIND,
                isTelevisionMode = true,
            ),
        )
    }

    @Test
    fun videoPickerCascade_prefersPhotoPickerOnPhoneAndOpenDocumentOnTv() {
        assertEquals(
            listOf(
                TvVideoPickerStrategy.PHOTO_PICKER,
                TvVideoPickerStrategy.OPEN_DOCUMENT,
                TvVideoPickerStrategy.GET_CONTENT,
            ),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = false,
                isPhotoPickerAvailable = true,
                canOpenDocument = true,
                canGetContent = true,
            ),
        )

        assertEquals(
            listOf(
                TvVideoPickerStrategy.OPEN_DOCUMENT,
                TvVideoPickerStrategy.PHOTO_PICKER,
                TvVideoPickerStrategy.GET_CONTENT,
            ),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = true,
                isPhotoPickerAvailable = true,
                canOpenDocument = true,
                canGetContent = true,
            ),
        )
    }

    @Test
    fun videoPickerCascade_returnsUnavailableWhenStrippedTvHasNoPicker() {
        assertEquals(
            listOf(TvVideoPickerStrategy.UNAVAILABLE),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = true,
                isPhotoPickerAvailable = false,
                canOpenDocument = false,
                canGetContent = false,
            ),
        )
        assertEquals(
            listOf(TvVideoPickerStrategy.GET_CONTENT),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = true,
                isPhotoPickerAvailable = false,
                canOpenDocument = false,
                canGetContent = true,
            ),
        )
    }

    @Test
    fun videoPickerCascade_protectsChromeOsAndPcEmulatorsWhenPhotoPickerMissing() {
        assertEquals(
            listOf(TvVideoPickerStrategy.OPEN_DOCUMENT, TvVideoPickerStrategy.GET_CONTENT),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = false,
                isPhotoPickerAvailable = false,
                canOpenDocument = true,
                canGetContent = true,
            ),
        )
        assertEquals(
            listOf(TvVideoPickerStrategy.UNAVAILABLE),
            StudioShortcutResolver.resolveVideoPickerFallbackOrder(
                isTelevisionMode = false,
                isPhotoPickerAvailable = false,
                canOpenDocument = false,
                canGetContent = false,
            ),
        )
    }

    @Test
    fun shortcutGuide_documentsTvRemoteControls() {
        assertTrue(
            StudioShortcutResolver.STUDIO_SHORTCUT_GUIDE_ENTRIES.any {
                it.keys.contains("TV Remote", ignoreCase = true)
            },
        )
    }

    @Test
    fun tvDpadScrollMath_stepsSmoothlyAndHandsOffAtTopAndBottomBounds() {
        // Stepping down from top
        assertEquals(
            160,
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 0,
                maxScrollPx = 400,
                directionDelta = 1,
                stepPx = 160,
            ),
        )
        // Clamping cleanly to maxScrollPx near the bottom
        assertEquals(
            400,
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 320,
                maxScrollPx = 400,
                directionDelta = 1,
                stepPx = 160,
            ),
        )
        // At bottom boundary -> returns null so D-pad hands off to footer Done/Got It button
        assertNull(
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 400,
                maxScrollPx = 400,
                directionDelta = 1,
                stepPx = 160,
            ),
        )
        // Stepping up from middle
        assertEquals(
            140,
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 300,
                maxScrollPx = 400,
                directionDelta = -1,
                stepPx = 160,
            ),
        )
        // At top boundary -> returns null so D-pad hands off upward
        assertNull(
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 0,
                maxScrollPx = 400,
                directionDelta = -1,
                stepPx = 160,
            ),
        )
        // Non-scrollable content -> always returns null
        assertNull(
            com.example.ui.components.TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = 0,
                maxScrollPx = 0,
                directionDelta = 1,
                stepPx = 160,
            ),
        )
    }

    @Test
    fun tvModalFocusTrap_locksBackgroundOnlyWhileOverlayIsOpen() {
        assertTrue(com.example.ui.components.TvDpadScrollMath.shouldLockBackgroundFocus(true))
        assertTrue(!com.example.ui.components.TvDpadScrollMath.shouldLockBackgroundFocus(false))
    }

    @Test
    fun tvSheetContainer_neverInterceptsDpadUpDownAndOnlyScrollsOnPageKeys() {
        // D-pad Up/Down must return 0 so Compose moves focus smoothly card-by-card without yo-yo bouncing
        assertEquals(
            0,
            com.example.ui.components.TvDpadScrollMath.resolveSheetContainerScrollDirection(
                isPageUp = false,
                isPageDown = false,
            ),
        )
        assertEquals(
            -1,
            com.example.ui.components.TvDpadScrollMath.resolveSheetContainerScrollDirection(
                isPageUp = true,
                isPageDown = false,
            ),
        )
        assertEquals(
            1,
            com.example.ui.components.TvDpadScrollMath.resolveSheetContainerScrollDirection(
                isPageUp = false,
                isPageDown = true,
            ),
        )
    }

    @Test
    fun fullscreenTvKeyRouting_movesFocusWhenVisibleAndSeeksOrWakesWhenHidden() {
        // Controls visible on TV: D-pad arrows & OK pass through and reset the auto-hide timer
        listOf(
            ShortcutKey.LEFT,
            ShortcutKey.RIGHT,
            ShortcutKey.UP,
            ShortcutKey.DOWN,
            ShortcutKey.DPAD_CENTER,
            ShortcutKey.ENTER,
            ShortcutKey.TAB,
        ).forEach { navKey ->
            assertEquals(
                FullscreenTvKeyAction.PASS_THROUGH_AND_BUMP,
                StudioShortcutResolver.resolveFullscreenTvKey(
                    key = navKey,
                    isTelevisionMode = true,
                    controlsVisible = true,
                    showTrackPicker = false,
                    isSeekSliderFocused = false,
                ),
            )
        }

        // Seek slider focused on TV: Left/Right scrub by skipStep; Up/Down move off the slider
        assertEquals(
            FullscreenTvKeyAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.LEFT,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = true,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.RIGHT,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = true,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.PASS_THROUGH_AND_BUMP,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.UP,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = true,
            ),
        )

        // Controls hidden on TV: Left/Right seek; OK/Center/Enter/Up/Down wake controls
        assertEquals(
            FullscreenTvKeyAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.LEFT,
                isTelevisionMode = true,
                controlsVisible = false,
                showTrackPicker = false,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.RIGHT,
                isTelevisionMode = true,
                controlsVisible = false,
                showTrackPicker = false,
                isSeekSliderFocused = false,
            ),
        )
        listOf(
            ShortcutKey.UP,
            ShortcutKey.DOWN,
            ShortcutKey.DPAD_CENTER,
            ShortcutKey.ENTER,
        ).forEach { wakeKey ->
            assertEquals(
                FullscreenTvKeyAction.WAKE_CONTROLS,
                StudioShortcutResolver.resolveFullscreenTvKey(
                    key = wakeKey,
                    isTelevisionMode = true,
                    controlsVisible = false,
                    showTrackPicker = false,
                    isSeekSliderFocused = false,
                ),
            )
        }

        // Track Picker open: D-pad stays inside modal, Escape still dismisses
        assertEquals(
            FullscreenTvKeyAction.PASS_THROUGH,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.LEFT,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = true,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.PASS_THROUGH,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.MEDIA_REWIND,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = true,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.PASS_THROUGH,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.MEDIA_FAST_FORWARD,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = true,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.MEDIA_REWIND,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.SEEK_FORWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.MEDIA_FAST_FORWARD,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = false,
            ),
        )
        assertEquals(
            FullscreenTvKeyAction.DISMISS_OVERLAY_OR_EXIT,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.ESCAPE,
                isTelevisionMode = true,
                controlsVisible = true,
                showTrackPicker = true,
                isSeekSliderFocused = false,
            ),
        )

        // Non-TV devices keep Left/Right seeking even while controls are visible
        assertEquals(
            FullscreenTvKeyAction.SEEK_BACKWARD,
            StudioShortcutResolver.resolveFullscreenTvKey(
                key = ShortcutKey.LEFT,
                isTelevisionMode = false,
                controlsVisible = true,
                showTrackPicker = false,
                isSeekSliderFocused = false,
            ),
        )
    }

    @Test
    fun fullscreenTvFocusRestore_anchorsExactControlAfterHideWakeAndSubPanels() {
        assertEquals(
            FullscreenTvFocusTarget.TRACKS_BUTTON,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = true,
                wasControlsVisible = true,
                controlsVisible = true,
                wasTrackPickerOpen = true,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.SPEED_BUTTON,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = true,
                wasControlsVisible = true,
                controlsVisible = true,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = true,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.PLAY_PAUSE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = true,
                wasControlsVisible = false,
                controlsVisible = true,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.ROOT_HIDDEN_ANCHOR,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = true,
                wasControlsVisible = true,
                controlsVisible = false,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        // Non-TV or while Track Picker is open -> do not steal focus
        assertEquals(
            FullscreenTvFocusTarget.NONE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = true,
                wasControlsVisible = true,
                controlsVisible = true,
                wasTrackPickerOpen = false,
                showTrackPicker = true,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.NONE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = false,
                wasControlsVisible = false,
                controlsVisible = true,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        // Non-TV restores root hidden anchor only when controls auto-hide
        assertEquals(
            FullscreenTvFocusTarget.ROOT_HIDDEN_ANCHOR,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = false,
                wasControlsVisible = true,
                controlsVisible = false,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.NONE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = false,
                wasControlsVisible = true,
                controlsVisible = false,
                wasTrackPickerOpen = false,
                showTrackPicker = true,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.NONE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = false,
                wasControlsVisible = true,
                controlsVisible = true,
                wasTrackPickerOpen = true,
                showTrackPicker = false,
                wasSpeedStripOpen = false,
                showSpeedStrip = false,
            ),
        )
        assertEquals(
            FullscreenTvFocusTarget.NONE,
            StudioShortcutResolver.resolveFullscreenRestoreTarget(
                isTelevisionMode = false,
                wasControlsVisible = true,
                controlsVisible = true,
                wasTrackPickerOpen = false,
                showTrackPicker = false,
                wasSpeedStripOpen = true,
                showSpeedStrip = false,
            ),
        )
    }
}
