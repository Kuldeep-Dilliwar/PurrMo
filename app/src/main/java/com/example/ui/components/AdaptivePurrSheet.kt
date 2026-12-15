package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.input.StudioShortcutResolver
import kotlinx.coroutines.launch

/**
 * Viewport-safe, multi-display adaptive overlay sheet for PurrMo:
 * - On compact phones (`maxWidth < 600.dp`): bottom-anchored rounded sheet with exact
 *   in-Activity `statusBarsPadding()`, `displayCutoutPadding()`, and `navigationBarsPadding()`
 *   so footer buttons never clip behind OEM gesture bars (Xiaomi HyperOS, Samsung One UI, Android 14–16).
 * - On tablets, ChromeOS, PCs, Android TV, and Waydroid (`maxWidth >= 600.dp`): centered floating
 *   card modal inside `safeDrawingPadding()` with strictly bounded width (`widthIn` before `fillMaxWidth`)
 *   and post-inset height cap so it never stretches edge-to-edge or clips behind system taskbars.
 * - Uses a 3-zone flex layout (optional pinned header + scrollable middle body + optional pinned
 *   footer) with non-focusable tap-outside scrim, strict TV modal focus trapping, and D-pad Up/Down
 *   smooth scroll fallback so no popup can ever trap or freeze a TV remote.
 */
@Composable
fun AdaptivePurrSheet(
    onDismiss: () -> Unit,
    sheetTestTag: String,
    maxDesktopWidth: Dp = 600.dp,
    initialFocusRequester: FocusRequester? = null,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismiss)

    val isTelevisionMode = LocalIsTelevisionMode.current
    val bodyScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dpadScrollStepPx = remember(density) {
        with(density) { TvDpadScrollMath.SHEET_STEP_DP.dp.roundToPx() }.coerceAtLeast(1)
    }

    LaunchedEffect(initialFocusRequester, isTelevisionMode) {
        if (initialFocusRequester != null && isTelevisionMode) {
            runCatching { initialFocusRequester.requestFocus() }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val isDesktopModal = StudioShortcutResolver.isDesktopModalWidth(maxWidth.value.toInt())
        val sheetShape = if (isDesktopModal) {
            RoundedCornerShape(28.dp)
        } else {
            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        }

        // Dimmed full-screen scrim; pointer-only tap-outside dismiss so D-pad NEVER focuses the scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x8C1A0B13))
                .pointerInput(onDismiss) {
                    detectTapGestures { onDismiss() }
                }
                .testTag("${sheetTestTag}_scrim"),
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isDesktopModal) {
                        Modifier
                            .safeDrawingPadding()
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                    } else {
                        Modifier
                            .statusBarsPadding()
                            .displayCutoutPadding()
                            .imePadding()
                    },
                ),
            contentAlignment = if (isDesktopModal) Alignment.Center else Alignment.BottomCenter,
        ) {
            val maxSheetHeight = if (isDesktopModal) maxHeight * 0.94f else maxHeight * 0.92f

            Surface(
                shape = sheetShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 14.dp,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                ),
                modifier = Modifier
                    .then(
                        if (isDesktopModal) {
                            Modifier
                                .widthIn(max = maxDesktopWidth)
                                .fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    )
                    .heightIn(max = maxSheetHeight)
                    .pointerInput(Unit) {
                        detectTapGestures { /* Absorb taps inside sheet */ }
                    }
                    .purrModalFocusTrap()
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val deltaPx = when (keyEvent.key) {
                            Key.DirectionDown -> dpadScrollStepPx
                            Key.DirectionUp -> -dpadScrollStepPx
                            Key.PageDown -> dpadScrollStepPx * TvDpadScrollMath.PAGE_STEP_MULTIPLIER
                            Key.PageUp -> -dpadScrollStepPx * TvDpadScrollMath.PAGE_STEP_MULTIPLIER
                            else -> return@onKeyEvent false
                        }
                        val nextScroll = TvDpadScrollMath.computeNextScrollPx(
                            currentScrollPx = bodyScrollState.value,
                            maxScrollPx = bodyScrollState.maxValue,
                            directionDelta = if (deltaPx > 0) 1 else -1,
                            stepPx = kotlin.math.abs(deltaPx),
                        ) ?: return@onKeyEvent false
                        coroutineScope.launch {
                            bodyScrollState.animateScrollTo(nextScroll)
                        }
                        true
                    }
                    .testTag(sheetTestTag),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (header != null) {
                        header()
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(bodyScrollState),
                        content = body,
                    )

                    val showTvScrollHint = isTelevisionMode &&
                        (bodyScrollState.canScrollForward || bodyScrollState.canScrollBackward)
                    AnimatedVisibility(visible = showTvScrollHint) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f))
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (bodyScrollState.canScrollBackward) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                text = stringResource(R.string.tv_sheet_scroll_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                            if (bodyScrollState.canScrollForward) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    if (footer != null) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isDesktopModal) Modifier else Modifier.navigationBarsPadding(),
                                ),
                        ) {
                            footer()
                        }
                    } else if (!isDesktopModal) {
                        Box(modifier = Modifier.navigationBarsPadding())
                    }
                }
            }
        }
    }
}
