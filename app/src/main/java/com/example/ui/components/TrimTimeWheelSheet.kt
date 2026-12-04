package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.R
import com.example.engine.TrimBoundTarget
import com.example.engine.TrimTimeWheelHelper
import com.example.engine.WheelFramePreviewExtractor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

private val WHEEL_ITEM_HEIGHT = 44.dp
private const val WHEEL_VISIBLE_ROWS = 3
private val WHEEL_TOTAL_HEIGHT = WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE_ROWS

/**
 * Swipe-proof alarm-clock-style spinning wheel time picker for PurrMo with side-by-side live
 * Start (In) & End (Out) frame preview cards, a compact 3-row magnetic wheel drum, and a
 * permanently pinned bottom action bar.
 *
 * Key architecture choices:
 * - Rendered inside a safe-area-constrained bottom-anchored [Dialog] (`decorFitsSystemWindows = true`)
 *   with ZERO swipe-to-dismiss gesture, so spinning downward on any wheel can never accidentally
 *   dismiss the sheet AND the bottom footer is never pushed below the system navigation bar on
 *   Xiaomi HyperOS / Samsung One UI / Android 14–16 devices.
 * - Uses a 3-zone vertical flex layout (fixed header + scrollable middle body + pinned bottom
 *   action footer with `navigationBarsPadding()`) so `Full Clip`, `Cancel`, and `Apply Trim` are
 *   always 100% visible and comfortably tappable.
 * - [AlarmWheelColumn] gates emissions strictly on genuine user [DragInteraction.Start] / tap
 *   gestures so switching between Start and End or tapping shortcuts (`20s`, `Use current frame`)
 *   never overwrites the newly selected timestamp.
 */
@Composable
fun TrimTimeWheelBottomSheet(
    videoUri: Uri,
    totalDurationMs: Long,
    initialStartMs: Long,
    initialEndMs: Long,
    initialTarget: TrimBoundTarget,
    currentPlayheadMs: Long,
    speedFactor: Float,
    onApplyTrim: (Long, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val safeTotalMs = totalDurationMs.coerceAtLeast(500L)
    val showHours = remember(safeTotalMs) { TrimTimeWheelHelper.shouldShowHours(safeTotalMs) }

    var activeTarget by remember(initialTarget) { mutableStateOf(initialTarget) }
    var draftStartMs by remember(initialStartMs, safeTotalMs) {
        mutableLongStateOf(initialStartMs.coerceIn(0L, safeTotalMs))
    }
    var draftEndMs by remember(initialEndMs, safeTotalMs) {
        mutableLongStateOf(initialEndMs.coerceIn(draftStartMs, safeTotalMs))
    }

    // Lifecycle-scoped frame preview extractor for the Start & End side-by-side cinema cards
    val frameExtractor = remember(context, videoUri) {
        WheelFramePreviewExtractor(context.applicationContext, videoUri)
    }
    DisposableEffect(frameExtractor) {
        onDispose { frameExtractor.release() }
    }

    var startFrameBitmap by remember(videoUri) { mutableStateOf<Bitmap?>(null) }
    var endFrameBitmap by remember(videoUri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(frameExtractor, draftStartMs) {
        if (startFrameBitmap != null) {
            delay(35L)
        }
        val fast = frameExtractor.loadFrame(draftStartMs, exactFrame = false)
        if (fast != null) startFrameBitmap = fast
        delay(90L)
        val exact = frameExtractor.loadFrame(draftStartMs, exactFrame = true)
        if (exact != null) startFrameBitmap = exact
    }

    LaunchedEffect(frameExtractor, draftEndMs) {
        if (endFrameBitmap != null) {
            delay(35L)
        }
        val fast = frameExtractor.loadFrame(draftEndMs, exactFrame = false)
        if (fast != null) endFrameBitmap = fast
        delay(90L)
        val exact = frameExtractor.loadFrame(draftEndMs, exactFrame = true)
        if (exact != null) endFrameBitmap = exact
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

    // Absorbs wheel overscroll/fling deltas so spinning a wheel never scrolls the sheet container
    val absorbWheelOverscroll = remember {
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

    // Reads fresh snapshot state so concurrent ticks across columns never overwrite each other
    fun updateActiveComponent(
        hours: Int? = null,
        minutes: Int? = null,
        seconds: Int? = null,
        millisStep: Int? = null,
    ) {
        val currentMs = if (activeTarget == TrimBoundTarget.START) draftStartMs else draftEndMs
        val latest = TrimTimeWheelHelper.decompose(currentMs, safeTotalMs)
        val composedMs = TrimTimeWheelHelper.composeToMs(
            hours = hours ?: latest.hours,
            minutes = minutes ?: latest.minutes,
            seconds = seconds ?: latest.seconds,
            millisStepIndex = millisStep ?: latest.millisStepIndex,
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            decorFitsSystemWindows = true,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.let { w ->
                w.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                w.setGravity(Gravity.BOTTOM)
                w.setDimAmount(0.56f)
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val maxSheetHeight = maxHeight * 0.94f

            // Transparent full-viewport outside-tap catcher (system window dim shades seamlessly)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                    .testTag("wheel_sheet_scrim"),
            )

            // Bottom-anchored Strawberry Milk / Velvet Berry sheet surface (zero swipe-to-dismiss)
            Surface(
                shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 14.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = maxSheetHeight)
                    .pointerInput(Unit) {
                        detectTapGestures { /* Absorb background taps inside the sheet */ }
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trim_time_wheel_sheet"),
                ) {
                    // 1. Fixed Top Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CatEarBrandMark(size = 26.dp)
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

                    // 2. Scrollable Middle Body (fits cleanly without scrolling on normal phones,
                    //    and scrolls smoothly on compact/landscape screens without moving the footer)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Side-by-Side Live Start (In) & End (Out) Frame Preview Cards
                        val startTimeLabel = TrimTimeWheelHelper.formatClockTime(
                            ms = draftStartMs,
                            forceHours = showHours,
                            showMillis = true,
                        )
                        val endTimeLabel = TrimTimeWheelHelper.formatClockTime(
                            ms = draftEndMs,
                            forceHours = showHours,
                            showMillis = true,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WheelFramePreviewCard(
                                label = stringResource(R.string.trim_wheel_tab_start),
                                timeText = startTimeLabel,
                                frameBitmap = startFrameBitmap,
                                selected = activeTarget == TrimBoundTarget.START,
                                contentDesc = stringResource(R.string.cd_wheel_start_frame, startTimeLabel),
                                onClick = { activeTarget = TrimBoundTarget.START },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("wheel_tab_start"),
                            )
                            WheelFramePreviewCard(
                                label = stringResource(R.string.trim_wheel_tab_end),
                                timeText = endTimeLabel,
                                frameBitmap = endFrameBitmap,
                                selected = activeTarget == TrimBoundTarget.END,
                                contentDesc = stringResource(R.string.cd_wheel_end_frame, endTimeLabel),
                                onClick = { activeTarget = TrimBoundTarget.END },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("wheel_tab_end"),
                            )
                        }

                        // Live Clip & Projected Output Summary Pill
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wheel_summary_pill"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = PurrMoIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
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

                        // Compact 3-Row Alarm-Style Cylindrical Spinning Wheel Drum (HR : MIN : SEC . MS)
                        val drumSurface = MaterialTheme.colorScheme.surfaceContainer
                        val digitFontSize = if (showHours) 22.sp else 26.sp
                        val sepWidth = if (showHours) 12.dp else 16.dp
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = drumSurface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .nestedScroll(absorbWheelOverscroll),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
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

                                Spacer(modifier = Modifier.height(2.dp))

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
                                            .height(WHEEL_ITEM_HEIGHT + 2.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.68f))
                                            .border(
                                                width = 1.5.dp,
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                                shape = RoundedCornerShape(16.dp),
                                            ),
                                    )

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
                                                nestedScrollBlocker = absorbWheelOverscroll,
                                                labelForAccessibility = stringResource(R.string.trim_wheel_unit_hr),
                                                valueFormatter = { "%02d".format(it) },
                                                onValueChanged = { newH -> updateActiveComponent(hours = newH) },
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
                                            nestedScrollBlocker = absorbWheelOverscroll,
                                            labelForAccessibility = stringResource(R.string.trim_wheel_unit_min),
                                            valueFormatter = { "%02d".format(it) },
                                            onValueChanged = { newM -> updateActiveComponent(minutes = newM) },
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
                                            nestedScrollBlocker = absorbWheelOverscroll,
                                            labelForAccessibility = stringResource(R.string.trim_wheel_unit_sec),
                                            valueFormatter = { "%02d".format(it) },
                                            onValueChanged = { newS -> updateActiveComponent(seconds = newS) },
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
                                            nestedScrollBlocker = absorbWheelOverscroll,
                                            labelForAccessibility = stringResource(R.string.trim_wheel_unit_ms),
                                            valueFormatter = { "%03d".format(it * TrimTimeWheelHelper.MS_STEP) },
                                            onValueChanged = { newMsIdx -> updateActiveComponent(millisStep = newMsIdx) },
                                            modifier = Modifier
                                                .weight(1.15f)
                                                .testTag("wheel_column_millis"),
                                        )
                                    }

                                    // Top cylindrical edge fade scrim
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(WHEEL_ITEM_HEIGHT * 0.85f)
                                            .align(Alignment.TopCenter)
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(
                                                        drumSurface,
                                                        drumSurface.copy(alpha = 0.52f),
                                                        Color.Transparent,
                                                    ),
                                                ),
                                            ),
                                    )

                                    // Bottom cylindrical edge fade scrim
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(WHEEL_ITEM_HEIGHT * 0.85f)
                                            .align(Alignment.BottomCenter)
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(
                                                        Color.Transparent,
                                                        drumSurface.copy(alpha = 0.52f),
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
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    // 3. Permanently Pinned Bottom Action Footer (never scrolls off-screen or hides behind nav bar)
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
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
}

/**
 * Cinema-framed Start / End preview card showing the decoded video frame at that bound.
 * Tapping switches the active spinning wheels to edit that bound.
 */
@Composable
private fun WheelFramePreviewCard(
    label: String,
    timeText: String,
    frameBitmap: Bitmap?,
    selected: Boolean,
    contentDesc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF1F1218),
        border = BorderStroke(
            width = if (selected) 2.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        shadowElevation = if (selected) 4.dp else 0.dp,
        modifier = modifier
            .height(94.dp)
            .semantics { contentDescription = contentDesc },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (frameBitmap != null && !frameBitmap.isRecycled) {
                val frameImage = remember(frameBitmap) { frameBitmap.asImageBitmap() }
                Image(
                    bitmap = frameImage,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = PurrMoIcons.MovieCreation,
                    contentDescription = null,
                    tint = Color(0x66FFDAE8),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(26.dp),
                )
            }

            // Soft top & bottom gradient scrim so badges and timestamps pop over bright footage
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x701B0D14),
                            0.42f to Color.Transparent,
                            0.62f to Color.Transparent,
                            1.0f to Color(0xCC1B0D14),
                        ),
                    ),
            )

            // Top row: Start / End pill + active cat paw marker
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color(0xB826141D)
                    },
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            Color(0xFFFFEEF4)
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }

                if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
                        modifier = Modifier.size(20.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = PurrMoIcons.Pets,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }

            // Bottom tabular timestamp readout
            Surface(
                shape = CircleShape,
                color = if (selected) {
                    Color(0xD926141D)
                } else {
                    Color(0xA626141D)
                },
                border = if (selected) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                } else {
                    null
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp),
            ) {
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color(0xFFFFEEF4),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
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
    widthDp: Dp,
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
 * Single magnetic 3-row alarm-clock wheel column backed by `LazyColumn` + `rememberSnapFlingBehavior`.
 *
 * Emits [onValueChanged] strictly from genuine user drag/fling or tap interactions — never during
 * initial composition, Start↔End card switches, or quick-length shortcut animations.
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
    var userTouchActive by remember { mutableStateOf(false) }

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

    // Detect genuine user touch drags so programmatic scrolls/tab switches never emit stale updates
    LaunchedEffect(listState.interactionSource) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> userTouchActive = true
                is DragInteraction.Stop,
                is DragInteraction.Cancel,
                -> {
                    if (!listState.isScrollInProgress) {
                        userTouchActive = false
                    }
                }
            }
        }
    }

    // Emit user-driven wheel changes + subtle tactile haptic click on each centered tick
    LaunchedEffect(listState, safeMax) {
        snapshotFlow { centeredIndex to listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (idx, scrolling) ->
                if (userTouchActive) {
                    if (idx != latestValue) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnValueChanged(idx)
                    }
                    if (!scrolling) {
                        userTouchActive = false
                    }
                }
            }
    }

    // Instant snap on Start↔End card switch; smooth glide on external shortcuts (20s, Use current frame, etc.)
    var lastSyncKey by remember { mutableStateOf(syncKey) }
    LaunchedEffect(syncKey, clampedValue, safeMax) {
        val targetSwitched = lastSyncKey != syncKey
        lastSyncKey = syncKey
        if (targetSwitched) {
            userTouchActive = false
            if (centeredIndex != clampedValue) {
                listState.scrollToItem(clampedValue)
            }
        } else if (!userTouchActive && !listState.isScrollInProgress && centeredIndex != clampedValue) {
            listState.animateScrollToItem(clampedValue)
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(vertical = WHEEL_ITEM_HEIGHT),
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
                            userTouchActive = false
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnValueChanged(itemValue)
                            coroutineScope.launch {
                                listState.animateScrollToItem(itemValue)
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
                                .coerceIn(0f, 1.5f)
                            val scale = (1f - distRows * 0.16f).coerceIn(0.76f, 1f)
                            scaleX = scale
                            scaleY = scale
                            alpha = (1f - distRows * 0.45f).coerceIn(0.28f, 1f)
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
                        primaryColor.copy(alpha = 0.78f)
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
