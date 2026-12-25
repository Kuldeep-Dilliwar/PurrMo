package com.example.engine

import kotlin.math.abs
import kotlin.math.roundToInt

enum class SwipeControlKind {
    NONE,
    BRIGHTNESS,
    VOLUME,
}

/**
 * Pure-Kotlin gesture arbitration, smooth float accumulation, brightness mapping, and
 * `STREAM_MUSIC` discrete step math for PurrMo's Fullscreen Video Player swipe controls.
 *
 * Zero Android framework dependencies for fast JVM unit testing.
 */
object FullscreenGestureMath {

    /** Portion of viewport height required to drag smoothly from 0% to 100%. */
    const val FULL_RANGE_HEIGHT_FRACTION: Float = 0.65f

    /** Minimum non-zero window brightness so the screen never goes completely black while dragging. */
    const val MIN_WINDOW_BRIGHTNESS: Float = 0.01f
    const val MAX_WINDOW_BRIGHTNESS: Float = 1.0f

    /** Duration the glowing vertical HUD pill stays visible after lifting the finger. */
    const val HUD_AUTO_HIDE_MS: Long = 850L

    /** Vertical movement must beat horizontal movement by this ratio before locking a drag. */
    const val VERTICAL_DOMINANCE_RATIO: Float = 1.25f

    /**
     * Resolves whether a touch starting at [startX] belongs to the left brightness zone,
     * the right volume zone, or [SwipeControlKind.NONE] if it starts inside the outer
     * system back-gesture dead-zone or when zoom/overlays block swipe controls.
     */
    fun resolveSwipeZone(
        startX: Float,
        containerWidth: Float,
        edgeDeadZonePx: Float,
        zoomScale: Float,
        overlaysOpen: Boolean,
    ): SwipeControlKind {
        if (overlaysOpen || zoomScale > 1.01f) return SwipeControlKind.NONE
        if (!startX.isFinite() || !containerWidth.isFinite() || containerWidth <= 1f) {
            return SwipeControlKind.NONE
        }
        val safeDeadZone = edgeDeadZonePx.coerceAtLeast(0f).coerceAtMost(containerWidth * 0.25f)
        if (startX < safeDeadZone || startX > containerWidth - safeDeadZone) {
            return SwipeControlKind.NONE
        }
        return if (startX < containerWidth / 2f) {
            SwipeControlKind.BRIGHTNESS
        } else {
            SwipeControlKind.VOLUME
        }
    }

    /**
     * Returns true once cumulative drag distance exceeds [touchSlopPx] and is clearly vertical.
     */
    fun isVerticalDragLocked(
        totalDx: Float,
        totalDy: Float,
        touchSlopPx: Float,
    ): Boolean {
        val absDy = abs(totalDy)
        val absDx = abs(totalDx)
        val minSlop = touchSlopPx.coerceAtLeast(1f)
        return absDy >= minSlop && absDy >= absDx * VERTICAL_DOMINANCE_RATIO
    }

    /**
     * Returns true once horizontal drag distance exceeds [touchSlopPx] and dominates vertical
     * movement so we can cancel vertical swipe tracking early for that gesture.
     */
    fun isHorizontalDragAborted(
        totalDx: Float,
        totalDy: Float,
        touchSlopPx: Float,
    ): Boolean {
        val absDx = abs(totalDx)
        val absDy = abs(totalDy)
        val minSlop = touchSlopPx.coerceAtLeast(1f)
        return absDx >= minSlop && absDx > absDy * VERTICAL_DOMINANCE_RATIO
    }

    /**
     * Applies a vertical pixel delta (`deltaY < 0` = finger dragged UP = increase level)
     * to a normalized `[0f..1f]` value smoothly relative to `FULL_RANGE_HEIGHT_FRACTION` of viewport height.
     */
    fun applyVerticalDelta(
        currentNormalized: Float,
        deltaYPx: Float,
        containerHeightPx: Float,
    ): Float {
        if (!deltaYPx.isFinite() || !containerHeightPx.isFinite() || containerHeightPx <= 1f) {
            return currentNormalized.coerceIn(0f, 1f)
        }
        val travelPx = (containerHeightPx * FULL_RANGE_HEIGHT_FRACTION).coerceAtLeast(120f)
        val deltaNormalized = -deltaYPx / travelPx
        return (currentNormalized + deltaNormalized).coerceIn(0f, 1f)
    }

    /**
     * Maps normalized `[0f..1f]` HUD value into a safe Android `WindowManager.LayoutParams.screenBrightness`.
     */
    fun normalizedToWindowBrightness(normalized: Float): Float {
        val clamped = if (normalized.isFinite()) normalized.coerceIn(0f, 1f) else 0.5f
        return MIN_WINDOW_BRIGHTNESS + clamped * (MAX_WINDOW_BRIGHTNESS - MIN_WINDOW_BRIGHTNESS)
    }

    /**
     * Maps a raw Android window brightness (`0f..1f` or negative system-default sentinel)
     * together with optional system brightness (`0..maxSystemBrightness`) into a normalized
     * `[0f..1f]` HUD value.
     */
    fun initialBrightnessNormalized(
        windowBrightness: Float,
        systemBrightness255: Int?,
        maxSystemBrightness: Int = 255,
    ): Float {
        if (windowBrightness.isFinite() && windowBrightness >= 0f) {
            val clamped = windowBrightness.coerceIn(MIN_WINDOW_BRIGHTNESS, MAX_WINDOW_BRIGHTNESS)
            return ((clamped - MIN_WINDOW_BRIGHTNESS) / (MAX_WINDOW_BRIGHTNESS - MIN_WINDOW_BRIGHTNESS))
                .coerceIn(0f, 1f)
        }
        if (systemBrightness255 != null) {
            val safeMax = if (maxSystemBrightness > 0) maxSystemBrightness else 255
            return (systemBrightness255.coerceIn(0, safeMax).toFloat() / safeMax.toFloat())
                .coerceIn(0f, 1f)
        }
        return 0.5f
    }

    /**
     * Converts a normalized `[0f..1f]` volume value to an integer `AudioManager.STREAM_MUSIC` step.
     */
    fun normalizedToVolumeStep(normalized: Float, maxVolume: Int): Int {
        if (maxVolume <= 0) return 0
        val clamped = if (normalized.isFinite()) normalized.coerceIn(0f, 1f) else 0f
        return (clamped * maxVolume).roundToInt().coerceIn(0, maxVolume)
    }

    /**
     * Converts an integer `AudioManager.STREAM_MUSIC` step back into normalized `[0f..1f]`.
     */
    fun volumeStepToNormalized(currentVolume: Int, maxVolume: Int): Float {
        if (maxVolume <= 0) return 0f
        return (currentVolume.coerceIn(0, maxVolume).toFloat() / maxVolume.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Formats normalized `[0f..1f]` as a clean integer percentage (`0`..`100`).
     */
    fun toPercent(normalized: Float): Int {
        val clamped = if (normalized.isFinite()) normalized.coerceIn(0f, 1f) else 0f
        return (clamped * 100f).roundToInt().coerceIn(0, 100)
    }

    /**
     * Returns true if a boundary haptic pulse should fire when crossing into exact `0%` or `100%`
     * (and resets cleanly via [nextBoundaryLatch] when moving back inside `(0%, 100%)`).
     */
    fun evaluateBoundaryHaptic(
        previousNormalized: Float,
        nextNormalized: Float,
        previousLatch: Int,
    ): Pair<Boolean, Int> {
        val nextPercent = toPercent(nextNormalized)
        val prevPercent = toPercent(previousNormalized)
        return when {
            nextPercent <= 0 -> (previousLatch != -1 && prevPercent > 0) to -1
            nextPercent >= 100 -> (previousLatch != 1 && prevPercent < 100) to 1
            else -> false to 0
        }
    }
}
