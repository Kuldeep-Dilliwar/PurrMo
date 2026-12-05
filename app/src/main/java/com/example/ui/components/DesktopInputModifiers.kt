package com.example.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutResolver

/**
 * Imperative playback command delivered from keyboard shortcuts or mouse-wheel scrubbers to
 * [VideoPlayerStage] without coupling `MediaPlayer` internals to `MainActivity`.
 */
sealed interface VideoStageCommand {
    data object TogglePlayPause : VideoStageCommand
    data class SeekRelative(val deltaMs: Long) : VideoStageCommand
}

data class VideoStageCommandEvent(
    val id: Long,
    val command: VideoStageCommand,
)

/**
 * Maps a Jetpack Compose [KeyEvent] (on [KeyEventType.KeyDown]) to a pure-Kotlin [ShortcutKey].
 */
fun KeyEvent.toShortcutKeyOrNull(): ShortcutKey? {
    if (type != KeyEventType.KeyDown) return null
    return when (key) {
        Key.Spacebar -> ShortcutKey.SPACE
        Key.K -> ShortcutKey.K
        Key.DirectionLeft -> ShortcutKey.LEFT
        Key.DirectionRight -> ShortcutKey.RIGHT
        Key.DirectionUp -> ShortcutKey.UP
        Key.DirectionDown -> ShortcutKey.DOWN
        Key.I -> ShortcutKey.I
        Key.O -> ShortcutKey.O
        Key.M -> ShortcutKey.M
        Key.Enter, Key.NumPadEnter -> ShortcutKey.ENTER
        Key.Escape -> ShortcutKey.ESCAPE
        Key.Tab -> ShortcutKey.TAB
        else -> null
    }
}

/**
 * Applies a pointer hand cursor when hovered with a mouse/trackpad on tablets, ChromeOS,
 * Waydroid, or emulators — completely zero-overhead and invisible on touch-only phones.
 */
fun Modifier.handHoverCursor(enabled: Boolean = true): Modifier =
    if (enabled) this.pointerHoverIcon(PointerIcon.Hand) else this

/**
 * Listens for mouse-wheel / trackpad [PointerEventType.Scroll] ticks over this element and emits
 * discrete `+1` (scroll up) or `-1` (scroll down) step impulses while consuming the scroll event
 * so the surrounding page doesn't accidentally scroll simultaneously.
 */
fun Modifier.onMouseWheelStep(
    key: Any = Unit,
    enabled: Boolean = true,
    onStep: (deltaSteps: Int) -> Unit,
): Modifier = composed {
    if (!enabled) return@composed this
    val latestOnStep by rememberUpdatedState(onStep)
    this.pointerInput(key) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Scroll) {
                    val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    val step = StudioShortcutResolver.mouseWheelToStepDelta(deltaY)
                    if (step != 0) {
                        event.changes.forEach { it.consume() }
                        latestOnStep(step)
                    }
                }
            }
        }
    }
}

/**
 * Subtle Material 3 hover tooltip for PC, ChromeOS, and Waydroid pointer users.
 * Touch taps continue working immediately on phones with zero interference.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurrTooltipBox(
    tooltipText: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip(
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                Text(
                    text = tooltipText,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        state = rememberTooltipState(),
        enableUserInput = true,
        modifier = modifier,
        content = content,
    )
}
