package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.TrimBoundTarget
import com.example.engine.TrimTimeWheelHelper
import com.example.ui.input.StudioShortcutResolver
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Scroll-safe interactive filmstrip trimmer.
 *
 * Unlike Material 3's `RangeSlider` (which intercepts taps anywhere on the track and snaps handles
 * unexpectedly while scrolling a parent `verticalScroll`), this trimmer scopes horizontal-only
 * drag gestures strictly to the left ("In") and right ("Out") blush-pink handles. Vertical swipes
 * anywhere on the bar pass straight through to the parent scroll container without moving handles.
 */
@Composable
fun TrimFilmstripBar(
    thumbnails: List<Bitmap>,
    totalDurationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    projectedOutputDurationMs: Long,
    onTrimChanged: (Long, Long) -> Unit,
    onScrubbingChanged: ((Long?) -> Unit)? = null,
    onTrimCommitted: ((Long, Long) -> Unit)? = null,
    onOpenTimeWheel: ((TrimBoundTarget) -> Unit)? = null,
    onWheelSeekDeltaMs: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val safeTotalMs = totalDurationMs.coerceAtLeast(500L)
    val minSpanMs = 500L.coerceAtMost(safeTotalMs)
    val startFrac = (trimStartMs.toFloat() / safeTotalMs.toFloat()).coerceIn(0f, 1f)
    val endFrac = (trimEndMs.toFloat() / safeTotalMs.toFloat()).coerceIn(startFrac, 1f)
    val trimmedMs = (trimEndMs - trimStartMs).coerceAtLeast(0L)
    val isTrimmed = trimStartMs > 20L || trimEndMs < safeTotalMs - 20L
    val forceHours = TrimTimeWheelHelper.shouldShowHours(safeTotalMs)

    // Latest state references so continuous horizontal drag gestures never use stale bounds
    val currentStartMs by rememberUpdatedState(trimStartMs)
    val currentEndMs by rememberUpdatedState(trimEndMs)
    val currentOnTrimChanged by rememberUpdatedState(onTrimChanged)
    val currentOnScrubbingChanged by rememberUpdatedState(onScrubbingChanged)
    val currentOnTrimCommitted by rememberUpdatedState(onTrimCommitted)

    var draggingStart by remember { mutableStateOf(false) }
    var draggingEnd by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.label_trim_range),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    text = "${formatDurationMs(trimmedMs)} → ${formatDurationMs(projectedOutputDurationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        val handleVisualWidthDp = 18.dp
        val handleHitWidthDp = 48.dp
        val trackHeightDp = 64.dp
        val density = LocalDensity.current

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeightDp + 10.dp)
                .testTag("trim_range_slider"),
        ) {
            val totalWidthPx = with(density) { maxWidth.toPx() }
            val handleVisualPx = with(density) { handleVisualWidthDp.toPx() }
            val handleHitPx = with(density) { handleHitWidthDp.toPx() }
            // Inner filmstrip horizontal span between the two resting handle centers
            val insetPx = handleVisualPx
            val trackUsablePx = (totalWidthPx - insetPx * 2f).coerceAtLeast(1f)

            val startEdgePx = insetPx + startFrac * trackUsablePx
            val endEdgePx = insetPx + endFrac * trackUsablePx

            // Filmstrip visual track (touch-scroll-safe; supports mouse wheel scrubbing on PC/Waydroid)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = handleVisualWidthDp / 2)
                    .height(trackHeightDp)
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(16.dp),
                    )
                    .onMouseWheelStep(
                        key = "trim_track_$safeTotalMs",
                        enabled = onWheelSeekDeltaMs != null,
                    ) { step ->
                        onWheelSeekDeltaMs?.invoke(step * StudioShortcutResolver.WHEEL_SEEK_STEP_MS)
                    },
            ) {
                if (thumbnails.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        thumbnails.forEach { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    }
                }

                // Shaded excluded wings + crisp blush-pink active frame border
                Row(modifier = Modifier.fillMaxSize()) {
                    if (startFrac > 0.002f) {
                        Box(
                            modifier = Modifier
                                .weight(startFrac)
                                .fillMaxHeight()
                                .background(Color(0xAD210D17)),
                        )
                    }
                    val activeWeight = (endFrac - startFrac).coerceAtLeast(0.01f)
                    Box(
                        modifier = Modifier
                            .weight(activeWeight)
                            .fillMaxHeight()
                            .border(
                                width = 3.dp,
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(6.dp),
                            ),
                    )
                    val rightWeight = (1f - endFrac)
                    if (rightWeight > 0.002f) {
                        Box(
                            modifier = Modifier
                                .weight(rightWeight)
                                .fillMaxHeight()
                                .background(Color(0xAD210D17)),
                        )
                    }
                }
            }

            // Left ("In") Handle — horizontal drag ONLY; vertical swipes fall through to page scroll
            val startHandleDesc = stringResource(R.string.cd_trim_start_handle)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (startEdgePx - handleHitPx / 2f).roundToInt(),
                            y = 0,
                        )
                    }
                    .width(handleHitWidthDp)
                    .fillMaxHeight()
                    .handHoverCursor()
                    .semantics { contentDescription = startHandleDesc }
                    .onMouseWheelStep(key = "trim_start_wheel_$safeTotalMs") { step ->
                        val maxAllowedStart = (currentEndMs - minSpanMs).coerceAtLeast(0L)
                        val nextStart = (currentStartMs + step * StudioShortcutResolver.WHEEL_TRIM_HANDLE_STEP_MS)
                            .coerceIn(0L, maxAllowedStart)
                        if (nextStart != currentStartMs) {
                            val commit = currentOnTrimCommitted
                            if (commit != null) {
                                commit(nextStart, currentEndMs)
                            } else {
                                currentOnTrimChanged(nextStart, currentEndMs)
                            }
                        }
                    }
                    .pointerInput(safeTotalMs, trackUsablePx) {
                        var dragStartMs = 0L
                        var lastStartMs = 0L
                        var cumulativePx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                draggingStart = true
                                dragStartMs = currentStartMs
                                lastStartMs = currentStartMs
                                cumulativePx = 0f
                                currentOnScrubbingChanged?.invoke(currentStartMs)
                            },
                            onDragEnd = {
                                draggingStart = false
                                currentOnScrubbingChanged?.invoke(null)
                                currentOnTrimCommitted?.invoke(lastStartMs, currentEndMs)
                            },
                            onDragCancel = {
                                draggingStart = false
                                currentOnScrubbingChanged?.invoke(null)
                                currentOnTrimCommitted?.invoke(lastStartMs, currentEndMs)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                cumulativePx += dragAmount
                                val deltaMs = ((cumulativePx / trackUsablePx) * safeTotalMs).roundToLong()
                                val maxAllowedStart = (currentEndMs - minSpanMs).coerceAtLeast(0L)
                                val nextStart = (dragStartMs + deltaMs).coerceIn(0L, maxAllowedStart)
                                lastStartMs = nextStart
                                currentOnTrimChanged(nextStart, currentEndMs)
                                currentOnScrubbingChanged?.invoke(nextStart)
                            },
                        )
                    }
                    .testTag("trim_handle_start"),
            ) {
                TrimHandlePill(
                    isDragging = draggingStart,
                    isStart = true,
                )
            }

            // Right ("Out") Handle — horizontal drag ONLY; vertical swipes fall through to page scroll
            val endHandleDesc = stringResource(R.string.cd_trim_end_handle)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (endEdgePx - handleHitPx / 2f).roundToInt(),
                            y = 0,
                        )
                    }
                    .width(handleHitWidthDp)
                    .fillMaxHeight()
                    .handHoverCursor()
                    .semantics { contentDescription = endHandleDesc }
                    .onMouseWheelStep(key = "trim_end_wheel_$safeTotalMs") { step ->
                        val minAllowedEnd = (currentStartMs + minSpanMs).coerceAtMost(safeTotalMs)
                        val nextEnd = (currentEndMs + step * StudioShortcutResolver.WHEEL_TRIM_HANDLE_STEP_MS)
                            .coerceIn(minAllowedEnd, safeTotalMs)
                        if (nextEnd != currentEndMs) {
                            val commit = currentOnTrimCommitted
                            if (commit != null) {
                                commit(currentStartMs, nextEnd)
                            } else {
                                currentOnTrimChanged(currentStartMs, nextEnd)
                            }
                        }
                    }
                    .pointerInput(safeTotalMs, trackUsablePx) {
                        var dragEndMs = safeTotalMs
                        var lastEndMs = safeTotalMs
                        var cumulativePx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                draggingEnd = true
                                dragEndMs = currentEndMs
                                lastEndMs = currentEndMs
                                cumulativePx = 0f
                                currentOnScrubbingChanged?.invoke(currentEndMs)
                            },
                            onDragEnd = {
                                draggingEnd = false
                                currentOnScrubbingChanged?.invoke(null)
                                currentOnTrimCommitted?.invoke(currentStartMs, lastEndMs)
                            },
                            onDragCancel = {
                                draggingEnd = false
                                currentOnScrubbingChanged?.invoke(null)
                                currentOnTrimCommitted?.invoke(currentStartMs, lastEndMs)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                cumulativePx += dragAmount
                                val deltaMs = ((cumulativePx / trackUsablePx) * safeTotalMs).roundToLong()
                                val minAllowedEnd = (currentStartMs + minSpanMs).coerceAtMost(safeTotalMs)
                                val nextEnd = (dragEndMs + deltaMs).coerceIn(minAllowedEnd, safeTotalMs)
                                lastEndMs = nextEnd
                                currentOnTrimChanged(currentStartMs, nextEnd)
                                currentOnScrubbingChanged?.invoke(nextEnd)
                            },
                        )
                    }
                    .testTag("trim_handle_end"),
            ) {
                TrimHandlePill(
                    isDragging = draggingEnd,
                    isStart = false,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PurrTooltipBox(
                tooltipText = stringResource(R.string.tooltip_trim_in),
                modifier = Modifier.wrapContentSize(),
            ) {
                TrimTimePillButton(
                    prefix = "In",
                    timeText = TrimTimeWheelHelper.formatClockTime(
                        ms = trimStartMs,
                        forceHours = forceHours,
                        showMillis = (trimStartMs % 1000L) != 0L,
                    ),
                    highlighted = draggingStart,
                    contentDesc = stringResource(R.string.cd_trim_start_pill),
                    onClick = { onOpenTimeWheel?.invoke(TrimBoundTarget.START) },
                    enabled = onOpenTimeWheel != null,
                    modifier = Modifier.testTag("trim_in_time_pill"),
                )
            }

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (isTrimmed) {
                    Surface(
                        onClick = {
                            currentOnScrubbingChanged?.invoke(null)
                            val commit = currentOnTrimCommitted
                            if (commit != null) {
                                commit(0L, safeTotalMs)
                            } else {
                                currentOnTrimChanged(0L, safeTotalMs)
                            }
                        },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .purrFocusRing(RoundedCornerShape(50))
                            .handHoverCursor()
                            .testTag("trim_reset_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.RestartAlt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.trim_reset_full),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            PurrTooltipBox(
                tooltipText = stringResource(R.string.tooltip_trim_out),
                modifier = Modifier.wrapContentSize(),
            ) {
                TrimTimePillButton(
                    prefix = "Out",
                    timeText = TrimTimeWheelHelper.formatClockTime(
                        ms = trimEndMs,
                        forceHours = forceHours,
                        showMillis = (trimEndMs % 1000L) != 0L,
                    ),
                    highlighted = draggingEnd,
                    contentDesc = stringResource(R.string.cd_trim_end_pill),
                    onClick = { onOpenTimeWheel?.invoke(TrimBoundTarget.END) },
                    enabled = onOpenTimeWheel != null,
                    modifier = Modifier.testTag("trim_out_time_pill"),
                )
            }
        }

        if (!isTrimmed) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.trim_drag_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TrimTimePillButton(
    prefix: String,
    timeText: String,
    highlighted: Boolean,
    contentDesc: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            },
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .purrFocusRing(RoundedCornerShape(50))
            .handHoverCursor(enabled = enabled)
            .semantics { contentDescription = "$contentDesc ($timeText)" },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = PurrMoIcons.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "$prefix $timeText",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun TrimHandlePill(
    isDragging: Boolean,
    isStart: Boolean,
) {
    val pillShape = if (isStart) {
        RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 6.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 12.dp, bottomEnd = 12.dp)
    }

    Surface(
        shape = pillShape,
        color = if (isDragging) {
            MaterialTheme.colorScheme.tertiary
        } else {
            MaterialTheme.colorScheme.primary
        },
        shadowElevation = if (isDragging) 6.dp else 3.dp,
        modifier = Modifier
            .width(if (isDragging) 20.dp else 18.dp)
            .height(68.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                repeat(3) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)),
                    )
                }
            }
        }
    }
}
