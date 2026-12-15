package com.example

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
}
