package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.TrimBoundTarget
import com.example.engine.TrimTimeWheelHelper
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

private val WHEEL_ITEM_HEIGHT = 46.dp
private const val WHEEL_VISIBLE_ROWS = 5
private val WHEEL_TOTAL_HEIGHT = WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE_ROWS

/**
 * Cute alarm-clock-style vertical spinning wheel time picker bottom sheet for PurrMo.
 *
 * Designed specifically for precision trimming on both short and long videos:
 * - Automatically displays `MM : SS . MS` under 1 hour or `HH : MM : SS . MS` for 1h+ videos
 *   (with crisp 50ms millisecond steps: `000`, `050`, ..., `950`).
 * - Blocks nested vertical overscroll & fling leakage inside the wheel drum so swiping down on any
 *   wheel NEVER pulls down or dismisses the bottom sheet.
 * - Instant Start (In) / End (Out) switcher, one-tap "Use current frame" playhead capture,
 *   and quick clip length chips (`10s`, `20s`, `30s`, `1m`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimTimeWheelBottomSheet(
    totalDurationMs: Long,
    initialStartMs: Long,
    initialEndMs: Long,
    initialTarget: TrimBoundTarget,
    currentPlayheadMs: Long,
    speedFactor: Float,
    onApplyTrim: (Long, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val safeTotalMs = totalDurationMs.coerceAtLeast(500L)
    val showHours = remember(safeTotalMs) { TrimTimeWheelHelper.shouldShowHours(safeTotalMs) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var activeTarget by remember(initialTarget) { mutableStateOf(initialTarget) }
    var draftStartMs by remember(initialStartMs, safeTotalMs) {
        mutableLongStateOf(initialStartMs.coerceIn(0L, safeTotalMs))
    }
    var draftEndMs by remember(initialEndMs, safeTotalMs) {
        mutableLongStateOf(initialEndMs.coerceIn(draftStartMs, safeTotalMs))
    }

    val activePositionMs = if (activeTarget == TrimBoundTarget.START) draftStartMs else draftEndMs
    val components = remember(activePositionMs, safeTotalMs) {
        TrimTimeWheelHelper.decompose(activePositionMs, safeTotalMs)
    }

    val maxH = remember(safeTotalMs) { TrimTimeWheelHelper.maxHours(safeTotalMs) }
    val maxM = remember(components.hours, safeTotalMs) {
        TrimTimeWheelHelper.maxMinutes(components.hours, safeTotalMs)
    }
    val maxS = remember(components.hours, components.minutes, safeTotalMs) {
        TrimTimeWheelHelper.maxSeconds(components.hours, components.minutes, safeTotalMs)
    }
    val maxMsStep = remember(components.hours, components.minutes, components.seconds, safeTotalMs) {
        TrimTimeWheelHelper.maxMillisStepIndex(
            selectedHours = components.hours,
            selectedMinutes = components.minutes,
            selectedSeconds = components.seconds,
            totalDurationMs = safeTotalMs,
        )
    }

    val selectedClipMs = (draftEndMs - draftStartMs).coerceAtLeast(0L)
    val projectedOutputMs = (selectedClipMs.toFloat() / speedFactor.coerceAtLeast(0.125f))
        .roundToLong()
        .coerceAtLeast(0L)
    val isTrimmed = draftStartMs > 20L || draftEndMs < safeTotalMs - 20L

    // Consumes all unconsumed vertical scroll & fling deltas so spinning downward on any wheel
    // (even at index 00) NEVER leaks upward into ModalBottomSheet's swipe-to-dismiss gesture.
    val blockSheetDismissScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset(0f, available.y)

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity = Velocity(0f, available.y)
        }
    }

    fun applyWheelChange(
        newHours: Int,
        newMinutes: Int,
        newSeconds: Int,
        newMillisStep: Int,
    ) {
        val composedMs = TrimTimeWheelHelper.composeToMs(
            hours = newHours,
            minutes = newMinutes,
            seconds = newSeconds,
            millisStepIndex = newMillisStep,
            totalDurationMs = safeTotalMs,
        )
        val (nextStart, nextEnd) = if (activeTarget == TrimBoundTarget.START) {
            TrimTimeWheelHelper.updateStartMs(
                newStartMs = composedMs,
                currentStartMs = draftStartMs,
                currentEndMs = draftEndMs,
                totalDurationMs = safeTotalMs,
            )
        } else {
            TrimTimeWheelHelper.updateEndMs(
                newEndMs = composedMs,
                currentStartMs = draftStartMs,
                currentEndMs = draftEndMs,
                totalDurationMs = safeTotalMs,
            )
        }
        draftStartMs = nextStart
        draftEndMs = nextEnd
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(44.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            )
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(blockSheetDismissScroll)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                    }
                }
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 18.dp)
                    .testTag("trim_time_wheel_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header row with cute cat-ear brand mark + total video duration pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CatEarBrandMark(size = 28.dp)
                        Text(
                            text = stringResource(R.string.trim_wheel_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.trim_wheel_video_length,
                                TrimTimeWheelHelper.formatClockTime(safeTotalMs, forceHours = showHours),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                // Start (In) / End (Out) Plush Segmented Pill Switcher
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WheelBoundTabPill(
                            label = stringResource(R.string.trim_wheel_tab_start),
                            timeText = TrimTimeWheelHelper.formatClockTime(
                                ms = draftStartMs,
                                forceHours = showHours,
                                showMillis = true,
                            ),
                            selected = activeTarget == TrimBoundTarget.START,
                            onClick = { activeTarget = TrimBoundTarget.START },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wheel_tab_start"),
                        )
                        WheelBoundTabPill(
                            label = stringResource(R.string.trim_wheel_tab_end),
                            timeText = TrimTimeWheelHelper.formatClockTime(
                                ms = draftEndMs,
                                forceHours = showHours,
                                showMillis = true,
                            ),
                            selected = activeTarget == TrimBoundTarget.END,
                            onClick = { activeTarget = TrimBoundTarget.END },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wheel_tab_end"),
                        )
                    }
                }

                // Live Clip & Projected Output Summary Pill
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wheel_summary_pill"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                R.string.trim_wheel_clip_summary,
                                TrimTimeWheelHelper.formatCompactSpan(selectedClipMs),
                                TrimTimeWheelHelper.formatCompactSpan(projectedOutputMs),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }

                // Cute Alarm-Style Cylindrical Spinning Wheel Drum
                // Double-shielded against bottom-sheet swipe-down:
                // 1) nestedScroll absorbs all LazyColumn overscroll/fling deltas
                // 2) pointerInput absorbs vertical drags started on separators or drum padding
                val drumSurface = MaterialTheme.colorScheme.surfaceContainer
                val digitFontSize = if (showHours) 22.sp else 26.sp
                val sepWidth = if (showHours) 12.dp else 16.dp
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = drumSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .nestedScroll(blockSheetDismissScroll)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { change, _ ->
                                change.consume()
                            }
                        },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Unit header row (HR / MIN / SEC / MS)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showHours) {
                                WheelUnitLabel(
                                    text = stringResource(R.string.trim_wheel_unit_hr),
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(sepWidth))
                            }
                            WheelUnitLabel(
                                text = stringResource(R.string.trim_wheel_unit_min),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(sepWidth))
                            WheelUnitLabel(
                                text = stringResource(R.string.trim_wheel_unit_sec),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(sepWidth))
                            WheelUnitLabel(
                                text = stringResource(R.string.trim_wheel_unit_ms),
                                modifier = Modifier.weight(1.15f),
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // Wheel drum + center blush highlight band + top/bottom soft fade scrims
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(WHEEL_TOTAL_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            // Centered Strawberry Blush Selection Highlight Band
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(WHEEL_ITEM_HEIGHT + 4.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.68f))
                                    .border(
                                        width = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(18.dp),
                                    ),
                            )

                            // Spinning Wheel Columns (HH : MM : SS . MS  or  MM : SS . MS)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (showHours) {
                                    AlarmWheelColumn(
                                        value = components.hours,
                                        maxValue = maxH,
                                        syncKey = activeTarget,
                                        digitFontSize = digitFontSize,
                                        nestedScrollBlocker = blockSheetDismissScroll,
                                        labelForAccessibility = stringResource(R.string.trim_wheel_unit_hr),
                                        valueFormatter = { "%02d".format(it) },
                                        onValueChanged = { newH ->
                                            applyWheelChange(
                                                newH,
                                                components.minutes,
                                                components.seconds,
                                                components.millisStepIndex,
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("wheel_column_hours"),
                                    )
                                    WheelSeparator(symbol = ":", widthDp = sepWidth)
                                }

                                AlarmWheelColumn(
                                    value = components.minutes,
                                    maxValue = maxM,
                                    syncKey = activeTarget,
                                    digitFontSize = digitFontSize,
                                    nestedScrollBlocker = blockSheetDismissScroll,
                                    labelForAccessibility = stringResource(R.string.trim_wheel_unit_min),
                                    valueFormatter = { "%02d".format(it) },
                                    onValueChanged = { newM ->
                                        applyWheelChange(
                                            components.hours,
                                            newM,
                                            components.seconds,
                                            components.millisStepIndex,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("wheel_column_minutes"),
                                )

                                WheelSeparator(symbol = ":", widthDp = sepWidth)

                                AlarmWheelColumn(
                                    value = components.seconds,
                                    maxValue = maxS,
                                    syncKey = activeTarget,
                                    digitFontSize = digitFontSize,
                                    nestedScrollBlocker = blockSheetDismissScroll,
                                    labelForAccessibility = stringResource(R.string.trim_wheel_unit_sec),
                                    valueFormatter = { "%02d".format(it) },
                                    onValueChanged = { newS ->
                                        applyWheelChange(
                                            components.hours,
                                            components.minutes,
                                            newS,
                                            components.millisStepIndex,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("wheel_column_seconds"),
                                )

                                WheelSeparator(symbol = ".", widthDp = sepWidth)

                                AlarmWheelColumn(
                                    value = components.millisStepIndex,
                                    maxValue = maxMsStep,
                                    syncKey = activeTarget,
                                    digitFontSize = digitFontSize,
                                    nestedScrollBlocker = blockSheetDismissScroll,
                                    labelForAccessibility = stringResource(R.string.trim_wheel_unit_ms),
                                    valueFormatter = { "%03d".format(it * TrimTimeWheelHelper.MS_STEP) },
                                    onValueChanged = { newMsIdx ->
                                        applyWheelChange(
                                            components.hours,
                                            components.minutes,
                                            components.seconds,
                                            newMsIdx,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1.15f)
                                        .testTag("wheel_column_millis"),
                                )
                            }

                            // Top cylindrical edge fade scrim (non-blocking)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(WHEEL_ITEM_HEIGHT * 1.45f)
                                    .align(Alignment.TopCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                drumSurface,
                                                drumSurface.copy(alpha = 0.65f),
                                                Color.Transparent,
                                            ),
                                        ),
                                    ),
                            )

                            // Bottom cylindrical edge fade scrim (non-blocking)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(WHEEL_ITEM_HEIGHT * 1.45f)
                                    .align(Alignment.BottomCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                drumSurface.copy(alpha = 0.65f),
                                                drumSurface,
                                            ),
                                        ),
                                    ),
                            )
                        }
                    }
                }

                // Shortcut 1: Use Current Video Frame (Live Playhead Capture)
                val clampedPlayheadMs = currentPlayheadMs.coerceIn(0L, safeTotalMs)
                FilledTonalButton(
                    onClick = {
                        val (nextStart, nextEnd) = if (activeTarget == TrimBoundTarget.START) {
                            TrimTimeWheelHelper.updateStartMs(
                                newStartMs = clampedPlayheadMs,
                                currentStartMs = draftStartMs,
                                currentEndMs = draftEndMs,
                                totalDurationMs = safeTotalMs,
                            )
                        } else {
                            TrimTimeWheelHelper.updateEndMs(
                                newEndMs = clampedPlayheadMs,
                                currentStartMs = draftStartMs,
                                currentEndMs = draftEndMs,
                                totalDurationMs = safeTotalMs,
                            )
                        }
                        draftStartMs = nextStart
                        draftEndMs = nextEnd
                    },
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("wheel_use_current_frame_button"),
                ) {
                    Icon(
                        imageVector = PurrMoIcons.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.trim_wheel_use_current_frame,
                            TrimTimeWheelHelper.formatClockTime(
                                ms = clampedPlayheadMs,
                                forceHours = showHours,
                                showMillis = true,
                            ),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                // Shortcut 2: Quick Clip Length Chips (10s, 20s, 30s, 1m)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.trim_wheel_quick_lengths),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TrimTimeWheelHelper.QUICK_LENGTH_PRESETS.forEach { preset ->
                            val isAvailable = preset.durationMs <= safeTotalMs
                            val isSelected = isAvailable && TrimTimeWheelHelper.matchesQuickLength(
                                startMs = draftStartMs,
                                endMs = draftEndMs,
                                presetDurationMs = preset.durationMs,
                            )
                            Surface(
                                onClick = {
                                    if (isAvailable) {
                                        val (nextStart, nextEnd) = TrimTimeWheelHelper.applyQuickLength(
                                            currentStartMs = draftStartMs,
                                            lengthMs = preset.durationMs,
                                            totalDurationMs = safeTotalMs,
                                        )
                                        draftStartMs = nextStart
                                        draftEndMs = nextEnd
                                    }
                                },
                                enabled = isAvailable,
                                shape = RoundedCornerShape(16.dp),
                                color = when {
                                    !isAvailable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.secondaryContainer
                                },
                                border = if (isSelected) {
                                    null
                                } else {
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(
                                            alpha = if (isAvailable) 1f else 0.4f,
                                        ),
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("wheel_quick_length_${preset.label}"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = when {
                                            !isAvailable -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                            isSelected -> MaterialTheme.colorScheme.onPrimary
                                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Action Row: Full Clip Reset + Cancel + Apply Trim
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            draftStartMs = 0L
                            draftEndMs = safeTotalMs
                        },
                        enabled = isTrimmed,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("wheel_reset_full_button"),
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.trim_reset_full),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("wheel_cancel_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.trim_wheel_cancel),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        Button(
                            onClick = {
                                onApplyTrim(draftStartMs, draftEndMs)
                                onDismiss()
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("wheel_apply_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.trim_wheel_apply),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WheelBoundTabPill(
    label: String,
    timeText: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            Color.Transparent
        },
        shadowElevation = if (selected) 2.dp else 0.dp,
        modifier = modifier.height(54.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WheelUnitLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Composable
private fun WheelSeparator(
    symbol: String,
    widthDp: androidx.compose.ui.unit.Dp,
) {
    Text(
        text = symbol,
        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.Center,
        modifier = Modifier.width(widthDp),
    )
}

/**
 * Single magnetic alarm-clock wheel column backed by `LazyColumn` + `rememberSnapFlingBehavior`.
 *
 * Attaches `nestedScroll(nestedScrollBlocker)` so swiping or flinging downward (including at
 * index `0`) stays strictly inside the wheel and never pulls down the parent `ModalBottomSheet`.
 */
@Composable
private fun AlarmWheelColumn(
    value: Int,
    maxValue: Int,
    syncKey: Any,
    digitFontSize: TextUnit,
    nestedScrollBlocker: NestedScrollConnection,
    labelForAccessibility: String,
    valueFormatter: (Int) -> String,
    onValueChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeMax = maxValue.coerceAtLeast(0)
    val clampedValue = value.coerceIn(0, safeMax)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = clampedValue)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val latestOnValueChanged by rememberUpdatedState(onValueChanged)
    val latestValue by rememberUpdatedState(clampedValue)
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    val centeredIndex by remember(safeMax) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                listState.firstVisibleItemIndex.coerceIn(0, safeMax)
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index?.coerceIn(0, safeMax) ?: clampedValue
            }
        }
    }

    // Emit user-driven wheel changes + subtle tactile haptic click on each centered tick
    LaunchedEffect(listState, safeMax) {
        snapshotFlow { centeredIndex to listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (idx, scrolling) ->
                if (!isProgrammaticScroll && (scrolling || idx != latestValue)) {
                    if (idx != latestValue) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnValueChanged(idx)
                    }
                }
            }
    }

    // Smoothly align wheel when external state changes (tab switch, Use current frame, 20s chip, or max cap)
    LaunchedEffect(clampedValue, safeMax, syncKey) {
        if (!listState.isScrollInProgress && centeredIndex != clampedValue) {
            isProgrammaticScroll = true
            try {
                listState.animateScrollToItem(clampedValue)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(vertical = WHEEL_ITEM_HEIGHT * 2),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .height(WHEEL_TOTAL_HEIGHT)
            .nestedScroll(nestedScrollBlocker)
            .semantics { contentDescription = "$labelForAccessibility ${valueFormatter(clampedValue)}" },
    ) {
        items(count = safeMax + 1, key = { it }) { itemValue ->
            val isCentered = itemValue == centeredIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WHEEL_ITEM_HEIGHT)
                    .clickable {
                        if (itemValue != centeredIndex) {
                            coroutineScope.launch {
                                isProgrammaticScroll = true
                                try {
                                    listState.animateScrollToItem(itemValue)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    latestOnValueChanged(itemValue)
                                } finally {
                                    isProgrammaticScroll = false
                                }
                            }
                        }
                    }
                    .graphicsLayer {
                        val layoutInfo = listState.layoutInfo
                        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == itemValue }
                        if (itemInfo != null && itemInfo.size > 0) {
                            val viewportCenter =
                                (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
                            val itemCenter = itemInfo.offset + itemInfo.size / 2f
                            val distRows = (abs(itemCenter - viewportCenter) / itemInfo.size.toFloat())
                                .coerceIn(0f, 2.5f)
                            val scale = (1f - distRows * 0.14f).coerceIn(0.68f, 1f)
                            scaleX = scale
                            scaleY = scale
                            alpha = (1f - distRows * 0.36f).coerceIn(0.22f, 1f)
                        }
                    },
            ) {
                Text(
                    text = valueFormatter(itemValue),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = digitFontSize,
                        fontWeight = if (isCentered) FontWeight.Bold else FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (isCentered) {
                        onPrimaryContainer
                    } else if (abs(itemValue - centeredIndex) == 1) {
                        primaryColor.copy(alpha = 0.72f)
                    } else {
                        mutedColor
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}
