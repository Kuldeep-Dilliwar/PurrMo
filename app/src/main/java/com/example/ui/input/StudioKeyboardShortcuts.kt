package com.example.ui.input

/**
 * Pure-Kotlin logical key abstraction for PurrMo's PC, tablet, ChromeOS, and Waydroid
 * keyboard shortcut system (zero Android framework dependency for fast JVM unit tests).
 */
enum class ShortcutKey {
    SPACE,
    K,
    LEFT,
    RIGHT,
    UP,
    DOWN,
    I,
    O,
    M,
    ENTER,
    ESCAPE,
    TAB,
    MEDIA_PLAY_PAUSE,
    MEDIA_PLAY,
    MEDIA_PAUSE,
    MEDIA_REWIND,
    MEDIA_FAST_FORWARD,
    F,
    Z,
    LEFT_BRACKET,
    RIGHT_BRACKET,
    DPAD_CENTER,
}

/**
 * Zero-permission video picker cascade steps for phones, tablets, Waydroid, and Android TV.
 */
enum class TvVideoPickerStrategy {
    PHOTO_PICKER,
    OPEN_DOCUMENT,
    GET_CONTENT,
    UNAVAILABLE,
}

enum class StudioShortcutAction {
    TOGGLE_PLAY_PAUSE,
    SEEK_BACKWARD,
    SEEK_FORWARD,
    SEEK_BACKWARD_FINE,
    SEEK_FORWARD_FINE,
    SET_TRIM_START,
    SET_TRIM_END,
    TOGGLE_MUTE,
    START_RENDER,
    DISMISS,
}

enum class WheelShortcutAction {
    STEP_UP,
    STEP_DOWN,
    STEP_UP_COARSE,
    STEP_DOWN_COARSE,
    SWITCH_TARGET,
    APPLY,
    DISMISS,
}

enum class FullscreenTvFocusTarget {
    NONE,
    ROOT_HIDDEN_ANCHOR,
    PLAY_PAUSE,
    TRACKS_BUTTON,
    SPEED_BUTTON,
}

enum class FullscreenTvKeyAction {
    PASS_THROUGH,
    PASS_THROUGH_AND_BUMP,
    WAKE_CONTROLS,
    SEEK_BACKWARD,
    SEEK_FORWARD,
    TOGGLE_PLAY_PAUSE,
    DISMISS_OVERLAY_OR_EXIT,
}

data class ShortcutGuideEntry(
    val keys: String,
    val description: String,
)

/**
 * Deterministic keyboard shortcut resolver, mouse-wheel step translator, and multi-display
 * responsive layout breakpoints shared across Studio, Gallery, and Purr-cise Time Wheel.
 */
object StudioShortcutResolver {

    const val SEEK_STEP_NORMAL_MS = 1_000L
    const val SEEK_STEP_FINE_MS = 100L
    const val WHEEL_SEEK_STEP_MS = 500L
    const val WHEEL_TRIM_HANDLE_STEP_MS = 250L

    const val NAVIGATION_RAIL_MIN_WIDTH_DP = 600
    const val TWO_PANE_STUDIO_MIN_WIDTH_DP = 640
    const val TWO_PANE_LANDSCAPE_MIN_WIDTH_DP = 560
    const val COMPACT_LANDSCAPE_MAX_HEIGHT_DP = 500

    /**
     * Single source of truth for the compact Keyboard & Mouse Shortcuts card in About.
     */
    val STUDIO_SHORTCUT_GUIDE_ENTRIES: List<ShortcutGuideEntry> = listOf(
        ShortcutGuideEntry("Space / K", "Play or pause video preview"),
        ShortcutGuideEntry("← / →", "Step backward or forward by 1 second"),
        ShortcutGuideEntry("Shift + ← / →", "Fine-step by 100 ms"),
        ShortcutGuideEntry("I / O", "Set Trim Start (In) / End (Out) at playhead"),
        ShortcutGuideEntry("M", "Toggle soundtrack mute"),
        ShortcutGuideEntry("Ctrl + Enter", "Start rendering (or add to queue)"),
        ShortcutGuideEntry("Esc", "Close active sheet, dialog, or player"),
        ShortcutGuideEntry("Scroll Wheel", "Adjust Time Wheel, Custom FPS, or scrub trim"),
        ShortcutGuideEntry("TV Remote", "D-pad navigates · Play/Pause, RW & FF control video"),
    )

    /**
     * Resolves a key-down event inside the Studio / App Shell into a [StudioShortcutAction].
     *
     * Safety rules:
     * - When [isTextInputFocused] is true (e.g. typing in Custom FPS or Rename), ONLY [ShortcutKey.ESCAPE]
     *   is intercepted so digits, Space, Enter, and Arrow keys work normally inside text fields.
     * - When [hasOverlayOpen] is true (About, Queue, Hardware Info, Time Wheel, or Detail Player),
     *   ONLY [ShortcutKey.ESCAPE] triggers [StudioShortcutAction.DISMISS]; background playback keys
     *   do not fire behind modal overlays.
     * - Playback, trim, mute, and render shortcuts require [hasActiveVideo] and [isOnStudioTab].
     */
    fun resolveStudioKey(
        key: ShortcutKey?,
        isShiftPressed: Boolean = false,
        isCtrlOrMetaPressed: Boolean = false,
        isTextInputFocused: Boolean = false,
        isOnStudioTab: Boolean = true,
        hasActiveVideo: Boolean = false,
        hasOverlayOpen: Boolean = false,
        isTelevisionMode: Boolean = false,
    ): StudioShortcutAction? {
        if (key == null) return null

        if (key == ShortcutKey.ESCAPE) {
            return if (hasOverlayOpen || isTextInputFocused) {
                StudioShortcutAction.DISMISS
            } else {
                null
            }
        }

        if (isTextInputFocused || hasOverlayOpen) return null
        if (!isOnStudioTab || !hasActiveVideo) return null

        // Dedicated TV remote / media keyboard keys always control playback cleanly
        when (key) {
            ShortcutKey.MEDIA_PLAY_PAUSE,
            ShortcutKey.MEDIA_PLAY,
            ShortcutKey.MEDIA_PAUSE,
            -> return StudioShortcutAction.TOGGLE_PLAY_PAUSE
            ShortcutKey.MEDIA_REWIND -> return StudioShortcutAction.SEEK_BACKWARD
            ShortcutKey.MEDIA_FAST_FORWARD -> return StudioShortcutAction.SEEK_FORWARD
            else -> Unit
        }

        if (isCtrlOrMetaPressed) {
            return if (key == ShortcutKey.ENTER) {
                StudioShortcutAction.START_RENDER
            } else {
                null
            }
        }

        return when (key) {
            ShortcutKey.SPACE, ShortcutKey.K -> StudioShortcutAction.TOGGLE_PLAY_PAUSE
            // On Android TV, leave D-pad Left/Right free for focus traversal across buttons & cards
            ShortcutKey.LEFT -> if (isTelevisionMode) {
                null
            } else if (isShiftPressed) {
                StudioShortcutAction.SEEK_BACKWARD_FINE
            } else {
                StudioShortcutAction.SEEK_BACKWARD
            }
            ShortcutKey.RIGHT -> if (isTelevisionMode) {
                null
            } else if (isShiftPressed) {
                StudioShortcutAction.SEEK_FORWARD_FINE
            } else {
                StudioShortcutAction.SEEK_FORWARD
            }
            ShortcutKey.I -> StudioShortcutAction.SET_TRIM_START
            ShortcutKey.O -> StudioShortcutAction.SET_TRIM_END
            ShortcutKey.M -> StudioShortcutAction.TOGGLE_MUTE
            else -> null
        }
    }

    /**
     * Resolves keyboard/remote navigation inside the Purr-cise Time Wheel overlay.
     * On Android TV, D-pad arrows & Enter stay free for standard button focus traversal so users
     * can reach Start/End tabs, quick-duration chips, Cancel, and Apply effortlessly.
     */
    fun resolveWheelKey(
        key: ShortcutKey?,
        isShiftPressed: Boolean = false,
        isTelevisionMode: Boolean = false,
    ): WheelShortcutAction? {
        if (key == null) return null
        if (key == ShortcutKey.ESCAPE) return WheelShortcutAction.DISMISS
        if (isTelevisionMode) {
            return when (key) {
                ShortcutKey.MEDIA_FAST_FORWARD -> WheelShortcutAction.STEP_UP_COARSE
                ShortcutKey.MEDIA_REWIND -> WheelShortcutAction.STEP_DOWN_COARSE
                else -> null
            }
        }
        return when (key) {
            ShortcutKey.UP, ShortcutKey.RIGHT -> if (isShiftPressed) {
                WheelShortcutAction.STEP_UP_COARSE
            } else {
                WheelShortcutAction.STEP_UP
            }
            ShortcutKey.DOWN, ShortcutKey.LEFT -> if (isShiftPressed) {
                WheelShortcutAction.STEP_DOWN_COARSE
            } else {
                WheelShortcutAction.STEP_DOWN
            }
            ShortcutKey.TAB -> WheelShortcutAction.SWITCH_TARGET
            ShortcutKey.ENTER -> WheelShortcutAction.APPLY
            else -> null
        }
    }

    /**
     * Routes key presses inside the Fullscreen Video Player:
     * - Dedicated media keys always control playback regardless of control visibility.
     * - On Android TV with controls **visible**: D-pad arrows move focus across buttons while
     *   resetting the auto-hide timer; Left/Right scrub smoothly by `skipStepSeconds` only when
     *   the seek slider itself holds focus.
     * - On Android TV with controls **hidden**: OK/Center/Enter/Up/Down wake controls back up
     *   with focus on Play/Pause, and Left/Right seek playback.
     * - On phones/tablets/PCs: Left/Right seek playback as usual.
     */
    fun resolveFullscreenTvKey(
        key: ShortcutKey?,
        isTelevisionMode: Boolean,
        controlsVisible: Boolean,
        showTrackPicker: Boolean,
        isSeekSliderFocused: Boolean,
    ): FullscreenTvKeyAction {
        if (key == null) return FullscreenTvKeyAction.PASS_THROUGH
        return when (key) {
            ShortcutKey.ESCAPE, ShortcutKey.F -> FullscreenTvKeyAction.DISMISS_OVERLAY_OR_EXIT
            ShortcutKey.MEDIA_REWIND -> if (!showTrackPicker) {
                FullscreenTvKeyAction.SEEK_BACKWARD
            } else {
                FullscreenTvKeyAction.PASS_THROUGH
            }
            ShortcutKey.MEDIA_FAST_FORWARD -> if (!showTrackPicker) {
                FullscreenTvKeyAction.SEEK_FORWARD
            } else {
                FullscreenTvKeyAction.PASS_THROUGH
            }
            ShortcutKey.SPACE,
            ShortcutKey.K,
            ShortcutKey.MEDIA_PLAY_PAUSE,
            ShortcutKey.MEDIA_PLAY,
            ShortcutKey.MEDIA_PAUSE,
            -> if (!showTrackPicker) {
                FullscreenTvKeyAction.TOGGLE_PLAY_PAUSE
            } else {
                FullscreenTvKeyAction.PASS_THROUGH
            }
            else -> when {
                showTrackPicker -> FullscreenTvKeyAction.PASS_THROUGH
                isTelevisionMode && !controlsVisible -> when (key) {
                    ShortcutKey.LEFT -> FullscreenTvKeyAction.SEEK_BACKWARD
                    ShortcutKey.RIGHT -> FullscreenTvKeyAction.SEEK_FORWARD
                    ShortcutKey.UP,
                    ShortcutKey.DOWN,
                    ShortcutKey.DPAD_CENTER,
                    ShortcutKey.ENTER,
                    -> FullscreenTvKeyAction.WAKE_CONTROLS
                    else -> FullscreenTvKeyAction.PASS_THROUGH
                }
                isTelevisionMode -> when {
                    isSeekSliderFocused && key == ShortcutKey.LEFT -> FullscreenTvKeyAction.SEEK_BACKWARD
                    isSeekSliderFocused && key == ShortcutKey.RIGHT -> FullscreenTvKeyAction.SEEK_FORWARD
                    key == ShortcutKey.LEFT ||
                        key == ShortcutKey.RIGHT ||
                        key == ShortcutKey.UP ||
                        key == ShortcutKey.DOWN ||
                        key == ShortcutKey.DPAD_CENTER ||
                        key == ShortcutKey.ENTER ||
                        key == ShortcutKey.TAB -> FullscreenTvKeyAction.PASS_THROUGH_AND_BUMP
                    else -> FullscreenTvKeyAction.PASS_THROUGH
                }
                else -> when (key) {
                    ShortcutKey.LEFT -> FullscreenTvKeyAction.SEEK_BACKWARD
                    ShortcutKey.RIGHT -> FullscreenTvKeyAction.SEEK_FORWARD
                    else -> FullscreenTvKeyAction.PASS_THROUGH
                }
            }
        }
    }

    /**
     * Picks the exact TV focus anchor when fullscreen control or sub-panel visibility changes so
     * D-pad focus never falls into limbo after auto-hide, wake, or dismissing Tracks/Speed.
     */
    fun resolveFullscreenRestoreTarget(
        isTelevisionMode: Boolean,
        wasControlsVisible: Boolean,
        controlsVisible: Boolean,
        wasTrackPickerOpen: Boolean,
        showTrackPicker: Boolean,
        wasSpeedStripOpen: Boolean,
        showSpeedStrip: Boolean,
    ): FullscreenTvFocusTarget {
        if (showTrackPicker) return FullscreenTvFocusTarget.NONE
        if (!isTelevisionMode) {
            return if (wasControlsVisible && !controlsVisible) {
                FullscreenTvFocusTarget.ROOT_HIDDEN_ANCHOR
            } else {
                FullscreenTvFocusTarget.NONE
            }
        }
        return when {
            wasTrackPickerOpen -> FullscreenTvFocusTarget.TRACKS_BUTTON
            wasSpeedStripOpen && !showSpeedStrip && controlsVisible -> FullscreenTvFocusTarget.SPEED_BUTTON
            !wasControlsVisible && controlsVisible -> FullscreenTvFocusTarget.PLAY_PAUSE
            wasControlsVisible && !controlsVisible -> FullscreenTvFocusTarget.ROOT_HIDDEN_ANCHOR
            else -> FullscreenTvFocusTarget.NONE
        }
    }

    /**
     * Computes the ordered zero-permission video picker cascade:
     * - On phones/tablets/Waydroid: Android Photo Picker first, then OpenDocument, then GetContent.
     * - On Android TV / Google TV: OpenDocument first (supports USB drives & TV file managers),
     *   then Photo Picker, then GetContent.
     * - If none are resolvable on stripped TV firmware, returns [TvVideoPickerStrategy.UNAVAILABLE].
     */
    fun resolveVideoPickerFallbackOrder(
        isTelevisionMode: Boolean,
        isPhotoPickerAvailable: Boolean,
        canOpenDocument: Boolean,
        canGetContent: Boolean,
    ): List<TvVideoPickerStrategy> {
        val candidates = if (isTelevisionMode) {
            buildList {
                if (canOpenDocument) add(TvVideoPickerStrategy.OPEN_DOCUMENT)
                if (isPhotoPickerAvailable) add(TvVideoPickerStrategy.PHOTO_PICKER)
                if (canGetContent) add(TvVideoPickerStrategy.GET_CONTENT)
            }
        } else {
            buildList {
                if (isPhotoPickerAvailable) add(TvVideoPickerStrategy.PHOTO_PICKER)
                if (canOpenDocument) add(TvVideoPickerStrategy.OPEN_DOCUMENT)
                if (canGetContent) add(TvVideoPickerStrategy.GET_CONTENT)
            }
        }
        return candidates.ifEmpty { listOf(TvVideoPickerStrategy.UNAVAILABLE) }
    }

    /**
     * Converts Compose vertical mouse-wheel `scrollDelta.y` into discrete `+1` (wheel up / increase)
     * or `-1` (wheel down / decrease) steps, ignoring zero/sub-epsilon jitter.
     *
     * In Compose `PointerEventType.Scroll`, scrolling the wheel UP produces a negative `y` delta
     * and scrolling DOWN produces a positive `y` delta.
     */
    fun mouseWheelToStepDelta(scrollDeltaY: Float): Int {
        if (!scrollDeltaY.isFinite() || kotlin.math.abs(scrollDeltaY) < 0.05f) return 0
        return if (scrollDeltaY < 0f) 1 else -1
    }

    /**
     * Returns true when the available Studio content container (after any side NavigationRail)
     * should use the side-by-side two-pane layout:
     * - Medium/large tablets, foldables, ChromeOS, and PCs (`width >= 640dp`)
     * - Rotated landscape phones (`width >= 560dp` and `height < 500dp`)
     */
    fun isTwoPaneStudio(
        availableWidthDp: Int,
        availableHeightDp: Int = Int.MAX_VALUE,
    ): Boolean = availableWidthDp >= TWO_PANE_STUDIO_MIN_WIDTH_DP ||
        (availableWidthDp >= TWO_PANE_LANDSCAPE_MIN_WIDTH_DP && isCompactLandscapeHeight(availableHeightDp))

    /**
     * Returns true on short landscape viewports (such as rotated phones or compact split-screen
     * windows) where a sleek single-row header preserves vertical room for the video preview.
     */
    fun isCompactLandscapeHeight(availableHeightDp: Int): Boolean =
        availableHeightDp in 1 until COMPACT_LANDSCAPE_MAX_HEIGHT_DP

    /**
     * Returns true when the window should render floating centered modal sheets instead of
     * full-width bottom-anchored phone sheets.
     */
    fun isDesktopModalWidth(availableWidthDp: Int): Boolean =
        availableWidthDp >= NAVIGATION_RAIL_MIN_WIDTH_DP

    /**
     * Computes a viewport-safe maximum height for [com.example.ui.components.VideoPlayerStage]
     * so playback controls, trim handles, and action buttons are never pushed off-screen on
     * short landscape phones or resizable 720p Waydroid windows.
     */
    fun resolveVideoStageMaxHeightDp(
        viewportHeightDp: Int,
        isTwoPane: Boolean,
    ): Int {
        val safeViewport = viewportHeightDp.coerceAtLeast(240)
        return if (isTwoPane) {
            (safeViewport * 0.56f).toInt().coerceIn(150, 440)
        } else {
            (safeViewport * 0.44f).toInt().coerceIn(160, 360)
        }
    }

    /**
     * Computes the exact rendered height for [com.example.ui.components.VideoPlayerStage] given
     * its available width and min/max height bounds so wide windows never push the stage taller
     * than [maxHeightDp] into adjacent headers or buttons.
     */
    fun resolveBoundedVideoStageHeightDp(
        availableWidthDp: Float,
        minHeightDp: Float,
        maxHeightDp: Float,
        targetAspectRatio: Float = 4f / 3f,
    ): Float {
        val safeMax = maxHeightDp.coerceAtLeast(120f)
        val safeMin = minHeightDp.coerceIn(80f, safeMax)
        val safeRatio = targetAspectRatio.coerceAtLeast(0.5f)
        if (!availableWidthDp.isFinite() || availableWidthDp <= 0f) return safeMin
        val naturalHeight = availableWidthDp / safeRatio
        return naturalHeight.coerceIn(safeMin, safeMax)
    }
}
