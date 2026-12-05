package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.input.StudioShortcutResolver

/**
 * Viewport-safe, multi-display adaptive overlay sheet for PurrMo:
 * - On compact phones (`maxWidth < 600.dp`): bottom-anchored rounded sheet with exact
 *   in-Activity `statusBarsPadding()`, `displayCutoutPadding()`, and `navigationBarsPadding()`
 *   so footer buttons never clip behind OEM gesture bars (Xiaomi HyperOS, Samsung One UI, Android 14–16).
 * - On tablets, ChromeOS, PCs, and Waydroid (`maxWidth >= 600.dp`): centered floating card modal
 *   inside `safeDrawingPadding()` with strictly bounded width (`widthIn` before `fillMaxWidth`)
 *   and post-inset height cap so it never stretches edge-to-edge or clips behind system taskbars.
 * - Uses a 3-zone flex layout (optional pinned header + scrollable middle body + optional pinned
 *   footer) so primary dismiss/action buttons remain 100% visible at every resolution.
 */
@Composable
fun AdaptivePurrSheet(
    onDismiss: () -> Unit,
    sheetTestTag: String,
    maxDesktopWidth: Dp = 600.dp,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismiss)

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val isDesktopModal = StudioShortcutResolver.isDesktopModalWidth(maxWidth.value.toInt())
        val sheetShape = if (isDesktopModal) {
            RoundedCornerShape(28.dp)
        } else {
            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        }

        // Dimmed full-screen scrim; tapping outside closes cleanly
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x8C1A0B13))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .testTag("${sheetTestTag}_scrim"),
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isDesktopModal) {
                        Modifier
                            .safeDrawingPadding()
                            .imePadding()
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
                            .verticalScroll(rememberScrollState()),
                        content = body,
                    )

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
