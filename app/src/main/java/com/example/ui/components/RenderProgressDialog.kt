package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.engine.RenderProgress
import com.example.engine.RenderProgressTracker
import com.example.service.BatteryOptimizationHelper
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dreamy strawberry-milk modal overlay shown during optical-flow & GLES 3.0 rendering, featuring
 * a floating sleepy kitten illustration, paw-print progress bar, live frame stats, background
 * minimize option, screen-off battery helper, and safe Cancel.
 */
@Composable
fun RenderProgressDialog(
    progress: RenderProgress,
    queuedWaitingCount: Int = 0,
    onMinimize: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val isTelevisionMode = LocalIsTelevisionMode.current
    val primaryFocusRequester = remember { FocusRequester() }
    val batteryUnrestricted = remember(context) {
        BatteryOptimizationHelper.isBatteryUnrestricted(context)
    }

    LaunchedEffect(isTelevisionMode) {
        if (isTelevisionMode) {
            runCatching { primaryFocusRequester.requestFocus() }
        }
    }

    val floatTransition = rememberInfiniteTransition(label = "cat_float")
    val bobOffsetY by floatTransition.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "cat_bob_y",
    )

    Dialog(
        onDismissRequest = onMinimize,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val isCompactHeight = maxHeight < 500.dp
            val illustrationSize = if (isCompactHeight) 84.dp else 136.dp

            Surface(
                shape = RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 8.dp,
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.92f)
                    .purrModalFocusTrap()
                    .testTag("render_progress_dialog"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(if (isCompactHeight) 18.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_purrmo_rendering_cat),
                        contentDescription = stringResource(R.string.cd_rendering_illustration),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(illustrationSize)
                            .offset(y = bobOffsetY.dp)
                            .clip(RoundedCornerShape(24.dp)),
                    )

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 10.dp else 14.dp))

                    Text(
                        text = stringResource(R.string.render_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = progress.stageLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    PawProgressMeter(progress = progress.fraction)

                    Spacer(modifier = Modifier.height(8.dp))

                    val pct = (progress.fraction * 100f).roundToInt().coerceIn(0, 100)
                    val etaLabel = RenderProgressTracker.formatEtaShort(progress.estimatedRemainingMs)
                    val etaSuffix = if (etaLabel != null) " · $etaLabel" else ""
                    val fpsSuffix = if (progress.currentFps >= 0.5f) {
                        " · ${String.format(Locale.US, "%.1f", progress.currentFps)} fps"
                    } else {
                        ""
                    }
                    val queueSuffix = if (queuedWaitingCount > 0) " · +$queuedWaitingCount queued" else ""
                    Text(
                        text = "$pct%$etaSuffix · ${progress.generatedOutputFrames} frames$fpsSuffix$queueSuffix",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Reassuring background / screen-off notice pill
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = PurrMoIcons.NotificationsActive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.render_background_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            if (!batteryUnrestricted) {
                                TextButton(
                                    onClick = { BatteryOptimizationHelper.openBatterySettings(context) },
                                    modifier = Modifier
                                        .align(Alignment.End)
                                        .purrFocusRing(RoundedCornerShape(50))
                                        .handHoverCursor(),
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.BatteryChargingFull,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.battery_boost_action),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    FilledTonalButton(
                        onClick = onMinimize,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .focusRequester(primaryFocusRequester)
                            .purrFocusRing(RoundedCornerShape(50))
                            .handHoverCursor()
                            .testTag("run_in_background_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_run_in_background),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .purrFocusRing(RoundedCornerShape(50))
                            .handHoverCursor()
                            .testTag("cancel_render_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel_render),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}
