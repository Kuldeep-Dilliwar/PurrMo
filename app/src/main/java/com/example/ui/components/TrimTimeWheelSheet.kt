package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.TrimBoundTarget
import com.example.engine.TrimTimeWheelHelper
import com.example.engine.WheelFramePreviewExtractor
import com.example.engine.WheelLayoutSpec
import com.example.engine.WheelTimeComponents
import com.example.ui.input.StudioShortcutResolver
import com.example.ui.input.WheelShortcutAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Universal, multi-device alarm-clock-style spinning wheel time picker ("Purr-cise Time Wheel")
 * engineered to work cleanly across every Android display and input method:
 * - Compact & narrow phones (300dp foldable covers up to standard portrait phones)
 * - Large Android accessibility font scales (1.3x–2.0x) with auto-scaled row & card heights
 * - Rotated landscape phones, unfolded foldables, tablets, ChromeOS, and Waydroid/PC windows
 *   via a side-by-side two-column floating modal
 * - Full safe-area cutout, status-bar, gesture-bar, and IME inset protection on all orientations
 * - Effortless touch drag/fling, per-column `▲`/`▼` steppers, `-1s`/`-50ms`/`+50ms`/`+1s` quick
 *   nudge pills, mouse scroll wheel, and keyboard arrows/`Tab`/`Enter`/`Esc`.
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
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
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

    fun stepActiveByMs(deltaMs: Long) {
        val currentMs = if (activeTarget == TrimBoundTarget.START) draftStartMs else draftEndMs
        val targetMs = (currentMs + deltaMs).coerceIn(0L, safeTotalMs)
        val (nextStart, nextEnd) = if (activeTarget == TrimBoundTarget.START) {
            TrimTimeWheelHelper.updateStartMs(
                newStartMs = targetMs,
                currentStartMs = draftStartMs,
                currentEndMs = draftEndMs,
                totalDurationMs = safeTotalMs,
            )
        } else {
            TrimTimeWheelHelper.updateEndMs(
                newEndMs = targetMs,
                currentStartMs = draftStartMs,
                currentEndMs = draftEndMs,
                totalDurationMs = safeTotalMs,
            )
        }
        draftStartMs = nextStart
        draftEndMs = nextEnd
    }

    val isTelevisionMode = LocalIsTelevisionMode.current
    val sheetFocusRequester = remember { FocusRequester() }
    val applyButtonFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTelevisionMode) {
        if (isTelevisionMode) {
            runCatching { applyButtonFocusRequester.requestFocus() }
        } else {
            runCatching { sheetFocusRequester.requestFocus() }
        }
    }

    BackHandler(onBack = onDismiss)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (!isTelevisionMode) {
                    Modifier
                        .focusRequester(sheetFocusRequester)
                        .focusTarget()
                } else {
                    Modifier
                },
            )
            .onPreviewKeyEvent { keyEvent ->
                val action = StudioShortcutResolver.resolveWheelKey(
                    key = keyEvent.toShortcutKeyOrNull(),
                    isShiftPressed = keyEvent.isShiftPressed,
                    isTelevisionMode = isTelevisionMode,
                ) ?: return@onPreviewKeyEvent false
                when (action) {
                    WheelShortcutAction.STEP_UP -> stepActiveByMs(TrimTimeWheelHelper.MS_STEP.toLong())
                    WheelShortcutAction.STEP_DOWN -> stepActiveByMs(-TrimTimeWheelHelper.MS_STEP.toLong())
                    WheelShortcutAction.STEP_UP_COARSE -> stepActiveByMs(1_000L)
                    WheelShortcutAction.STEP_DOWN_COARSE -> stepActiveByMs(-1_000L)
                    WheelShortcutAction.SWITCH_TARGET -> {
                        activeTarget = if (activeTarget == TrimBoundTarget.START) {
                            TrimBoundTarget.END
                        } else {
                            TrimBoundTarget.START
                        }
                    }
                    WheelShortcutAction.APPLY -> {
                        onApplyTrim(draftStartMs, draftEndMs)
                        onDismiss()
                    }
                    WheelShortcutAction.DISMISS -> onDismiss()
                }
                true
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        val layoutSpec = remember(maxWidth, maxHeight, density.fontScale, showHours) {
            TrimTimeWheelHelper.resolveWheelLayoutSpec(
                availableWidthDp = maxWidth.value.toInt(),
                availableHeightDp = maxHeight.value.toInt(),
                fontScale = density.fontScale,
                showHours = showHours,
            )
        }

        // Dimmed full-screen scrim covering TopAppBar & NavigationBar; pointer-only dismiss so D-pad never focuses scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x8C1A0B13))
                .pointerInput(onDismiss) {
                    detectTapGestures { onDismiss() }
                }
                .testTag("wheel_sheet_scrim"),
        )

        val maxSheetHeight = if (layoutSpec.isDesktopModal) maxHeight * 0.92f else maxHeight * 0.92f
        val sheetShape = if (layoutSpec.isDesktopModal) {
            RoundedCornerShape(28.dp)
        } else {
            RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        }

        // Full safe-area protection:
        // - Floating modal (landscape phones, tablets, PCs, Waydroid): `safeDrawingPadding()` guards
        //   top status bar, bottom gesture bar, side camera cutouts, and IME.
        // - Portrait bottom sheet: guards top status bar, side cutouts, and IME outside, while the
        //   pinned bottom footer applies `navigationBarsPadding()` so the sheet surface reaches the
        //   bottom edge seamlessly without clipping buttons behind gesture bars.
        val containerInsetsModifier = if (layoutSpec.isDesktopModal) {
            Modifier
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        } else {
            Modifier
                .statusBarsPadding()
                .displayCutoutPadding()
                .imePadding()
        }

        val clampedPlayheadMs = currentPlayheadMs.coerceIn(0L, safeTotalMs)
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

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(containerInsetsModifier),
            contentAlignment = if (layoutSpec.isDesktopModal) Alignment.Center else Alignment.BottomCenter,
        ) {
            Surface(
                shape = sheetShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 14.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = layoutSpec.maxSheetWidthDp.dp)
                    .heightIn(max = maxSheetHeight)
                    .pointerInput(Unit) {
                        detectTapGestures { /* Absorb background taps inside the sheet */ }
                    }
                    .purrModalFocusTrap(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trim_time_wheel_sheet"),
                ) {
                    // 1. Fixed Top Header (overflow-safe across narrow foldable screens & huge fonts)
                    WheelSheetHeader(
                        safeTotalMs = safeTotalMs,
                        showHours = showHours,
                        isNarrow = layoutSpec.isNarrowViewport,
                        isShort = layoutSpec.isShortViewport,
                    )

                    // 2. Adaptive Body: Side-by-Side 2-Column on Landscape/Tablet/PC, Stacked on Portrait
                    if (layoutSpec.isTwoColumn) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .testTag("wheel_two_column_body"),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            // Left Column: Start/End Live Previews + Summary + Playhead + Quick Lengths
                            Column(
                                modifier = Modifier
                                    .weight(0.95f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(bottom = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WheelPreviewCardsRow(
                                    startTimeLabel = startTimeLabel,
                                    endTimeLabel = endTimeLabel,
                                    startFrameBitmap = startFrameBitmap,
                                    endFrameBitmap = endFrameBitmap,
                                    activeTarget = activeTarget,
                                    cardHeight = layoutSpec.frameCardHeightDp.dp,
                                    onSelectTarget = { activeTarget = it },
                                )

                                WheelClipSummaryPill(
                                    selectedClipMs = selectedClipMs,
                                    projectedOutputMs = projectedOutputMs,
                                )

                                WheelUseCurrentFrameButton(
                                    clampedPlayheadMs = clampedPlayheadMs,
                                    showHours = showHours,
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
                                )

                                WheelQuickLengthSection(
                                    draftStartMs = draftStartMs,
                                    draftEndMs = draftEndMs,
                                    safeTotalMs = safeTotalMs,
                                    onSelectQuickLength = { lengthMs ->
                                        val (nextStart, nextEnd) = TrimTimeWheelHelper.applyQuickLength(
                                            currentStartMs = draftStartMs,
                                            lengthMs = lengthMs,
                                            totalDurationMs = safeTotalMs,
                                        )
                                        draftStartMs = nextStart
                                        draftEndMs = nextEnd
                                    },
                                )
                            }

                            // Right Column: Magnetic Spinning Wheel Drum (with ▲/▼ arrows) + Quick Nudge Bar
                            Column(
                                modifier = Modifier
                                    .weight(1.05f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(bottom = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WheelDrumCard(
                                    showHours = showHours,
                                    components = components,
                                    maxH = maxH,
                                    maxM = maxM,
                                    maxS = maxS,
                                    maxMsStep = maxMsStep,
                                    activeTarget = activeTarget,
                                    layoutSpec = layoutSpec,
                                    absorbWheelOverscroll = absorbWheelOverscroll,
                                    onUpdateComponent = ::updateActiveComponent,
                                )

                                WheelQuickNudgeBar(
                                    activePositionMs = activePositionMs,
                                    safeTotalMs = safeTotalMs,
                                    onNudge = { deltaMs ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        stepActiveByMs(deltaMs)
                                    },
                                )
                            }
                        }
                    } else {
                        // Single-column Portrait Phone & Foldable Cover Layout
                        val horizontalPad = if (layoutSpec.isNarrowViewport) 12.dp else 18.dp
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = horizontalPad, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WheelPreviewCardsRow(
                                startTimeLabel = startTimeLabel,
                                endTimeLabel = endTimeLabel,
                                startFrameBitmap = startFrameBitmap,
                                endFrameBitmap = endFrameBitmap,
                                activeTarget = activeTarget,
                                cardHeight = layoutSpec.frameCardHeightDp.dp,
                                onSelectTarget = { activeTarget = it },
                            )

                            WheelClipSummaryPill(
                                selectedClipMs = selectedClipMs,
                                projectedOutputMs = projectedOutputMs,
                            )

                            WheelDrumCard(
                                showHours = showHours,
                                components = components,
                                maxH = maxH,
                                maxM = maxM,
                                maxS = maxS,
                                maxMsStep = maxMsStep,
                                activeTarget = activeTarget,
                                layoutSpec = layoutSpec,
                                absorbWheelOverscroll = absorbWheelOverscroll,
                                onUpdateComponent = ::updateActiveComponent,
                            )

                            WheelQuickNudgeBar(
                                activePositionMs = activePositionMs,
                                safeTotalMs = safeTotalMs,
                                onNudge = { deltaMs ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    stepActiveByMs(deltaMs)
                                },
                            )

                            WheelUseCurrentFrameButton(
                                clampedPlayheadMs = clampedPlayheadMs,
                                showHours = showHours,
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
                            )

                            WheelQuickLengthSection(
                                draftStartMs = draftStartMs,
                                draftEndMs = draftEndMs,
                                safeTotalMs = safeTotalMs,
                                onSelectQuickLength = { lengthMs ->
                                    val (nextStart, nextEnd) = TrimTimeWheelHelper.applyQuickLength(
                                        currentStartMs = draftStartMs,
                                        lengthMs = lengthMs,
                                        totalDurationMs = safeTotalMs,
                                    )
                                    draftStartMs = nextStart
                                    draftEndMs = nextEnd
                                },
                            )

                            Spacer(modifier = Modifier.height(2.dp))
                        }
                    }

                    // 3. Permanently Pinned Adaptive Footer (1-row standard, 2-row on narrow/large-font)
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )
                    WheelActionFooter(
                        isTrimmed = isTrimmed,
                        useCompactFooter = layoutSpec.useCompactFooter,
                        applyBottomNavInsets = !layoutSpec.isDesktopModal,
                        applyButtonFocusRequester = applyButtonFocusRequester,
                        onResetFull = {
                            draftStartMs = 0L
                            draftEndMs = safeTotalMs
                        },
                        onCancel = onDismiss,
                        onApply = {
                            onApplyTrim(draftStartMs, draftEndMs)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WheelSheetHeader(
    safeTotalMs: Long,
    showHours: Boolean,
    isNarrow: Boolean,
    isShort: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (isNarrow) 14.dp else 18.dp,
                end = if (isNarrow) 14.dp else 18.dp,
                top = if (isShort) 10.dp else 14.dp,
                bottom = if (isShort) 6.dp else 8.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatEarBrandMark(size = if (isShort) 22.dp else 26.dp)
            Text(
                text = stringResource(R.string.trim_wheel_title),
                style = if (isNarrow || isShort) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.titleLarge
                },
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun WheelPreviewCardsRow(
    startTimeLabel: String,
    endTimeLabel: String,
    startFrameBitmap: Bitmap?,
    endFrameBitmap: Bitmap?,
    activeTarget: TrimBoundTarget,
    cardHeight: Dp,
    onSelectTarget: (TrimBoundTarget) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WheelFramePreviewCard(
            label = stringResource(R.string.trim_wheel_tab_start),
            timeText = startTimeLabel,
            frameBitmap = startFrameBitmap,
            selected = activeTarget == TrimBoundTarget.START,
            cardHeight = cardHeight,
            contentDesc = stringResource(R.string.cd_wheel_start_frame, startTimeLabel),
            onClick = { onSelectTarget(TrimBoundTarget.START) },
            modifier = Modifier
                .weight(1f)
                .testTag("wheel_tab_start"),
        )
        WheelFramePreviewCard(
            label = stringResource(R.string.trim_wheel_tab_end),
            timeText = endTimeLabel,
            frameBitmap = endFrameBitmap,
            selected = activeTarget == TrimBoundTarget.END,
            cardHeight = cardHeight,
            contentDesc = stringResource(R.string.cd_wheel_end_frame, endTimeLabel),
            onClick = { onSelectTarget(TrimBoundTarget.END) },
            modifier = Modifier
                .weight(1f)
                .testTag("wheel_tab_end"),
        )
    }
}

@Composable
private fun WheelClipSummaryPill(
    selectedClipMs: Long,
    projectedOutputMs: Long,
) {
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WheelDrumCard(
    showHours: Boolean,
    components: WheelTimeComponents,
    maxH: Int,
    maxM: Int,
    maxS: Int,
    maxMsStep: Int,
    activeTarget: TrimBoundTarget,
    layoutSpec: WheelLayoutSpec,
    absorbWheelOverscroll: NestedScrollConnection,
    onUpdateComponent: (hours: Int?, minutes: Int?, seconds: Int?, millisStep: Int?) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val drumSurface = MaterialTheme.colorScheme.surfaceContainer
    val itemHeight = layoutSpec.wheelItemHeightDp.dp
    val totalHeight = layoutSpec.wheelTotalHeightDp.dp
    val digitFontSize = layoutSpec.digitFontSizeSp.sp
    val sepWidth = layoutSpec.separatorWidthDp.dp
    val arrowHeight = layoutSpec.stepperArrowHeightDp.dp

    val hrLabel = stringResource(R.string.trim_wheel_unit_hr)
    val minLabel = stringResource(R.string.trim_wheel_unit_min)
    val secLabel = stringResource(R.string.trim_wheel_unit_sec)
    val msLabel = stringResource(R.string.trim_wheel_unit_ms)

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
                .padding(horizontal = if (layoutSpec.isNarrowViewport) 6.dp else 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Unit labels row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showHours) {
                    WheelUnitLabel(text = hrLabel, modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(sepWidth))
                }
                WheelUnitLabel(text = minLabel, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(sepWidth))
                WheelUnitLabel(text = secLabel, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(sepWidth))
                WheelUnitLabel(text = msLabel, modifier = Modifier.weight(1.15f))
            }

            // Per-column ▲ Increase steppers (effortless for mouse, trackpad, D-pad & narrow touch)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showHours) {
                    WheelColumnStepButton(
                        isIncrease = true,
                        enabled = components.hours < maxH,
                        height = arrowHeight,
                        contentDescription = stringResource(R.string.cd_wheel_increase_unit, hrLabel),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUpdateComponent((components.hours + 1).coerceAtMost(maxH), null, null, null)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wheel_inc_hours"),
                    )
                    Spacer(modifier = Modifier.width(sepWidth))
                }
                WheelColumnStepButton(
                    isIncrease = true,
                    enabled = components.minutes < maxM,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_increase_unit, minLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, (components.minutes + 1).coerceAtMost(maxM), null, null)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wheel_inc_minutes"),
                )
                Spacer(modifier = Modifier.width(sepWidth))
                WheelColumnStepButton(
                    isIncrease = true,
                    enabled = components.seconds < maxS,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_increase_unit, secLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, null, (components.seconds + 1).coerceAtMost(maxS), null)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wheel_inc_seconds"),
                )
                Spacer(modifier = Modifier.width(sepWidth))
                WheelColumnStepButton(
                    isIncrease = true,
                    enabled = components.millisStepIndex < maxMsStep,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_increase_unit, msLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, null, null, (components.millisStepIndex + 1).coerceAtMost(maxMsStep))
                    },
                    modifier = Modifier
                        .weight(1.15f)
                        .testTag("wheel_inc_millis"),
                )
            }

            // 3-Row Magnetic Cylindrical Wheel Drum
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalHeight),
                contentAlignment = Alignment.Center,
            ) {
                // Centered Strawberry Blush Selection Highlight Band
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight + 2.dp)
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
                            itemHeight = itemHeight,
                            totalHeight = totalHeight,
                            digitFontSize = digitFontSize,
                            nestedScrollBlocker = absorbWheelOverscroll,
                            labelForAccessibility = hrLabel,
                            valueFormatter = { "%02d".format(it) },
                            onValueChanged = { newH -> onUpdateComponent(newH, null, null, null) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wheel_column_hours"),
                        )
                        WheelSeparator(symbol = ":", widthDp = sepWidth, fontSize = digitFontSize)
                    }

                    AlarmWheelColumn(
                        value = components.minutes,
                        maxValue = maxM,
                        syncKey = activeTarget,
                        itemHeight = itemHeight,
                        totalHeight = totalHeight,
                        digitFontSize = digitFontSize,
                        nestedScrollBlocker = absorbWheelOverscroll,
                        labelForAccessibility = minLabel,
                        valueFormatter = { "%02d".format(it) },
                        onValueChanged = { newM -> onUpdateComponent(null, newM, null, null) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wheel_column_minutes"),
                    )

                    WheelSeparator(symbol = ":", widthDp = sepWidth, fontSize = digitFontSize)

                    AlarmWheelColumn(
                        value = components.seconds,
                        maxValue = maxS,
                        syncKey = activeTarget,
                        itemHeight = itemHeight,
                        totalHeight = totalHeight,
                        digitFontSize = digitFontSize,
                        nestedScrollBlocker = absorbWheelOverscroll,
                        labelForAccessibility = secLabel,
                        valueFormatter = { "%02d".format(it) },
                        onValueChanged = { newS -> onUpdateComponent(null, null, newS, null) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wheel_column_seconds"),
                    )

                    WheelSeparator(symbol = ".", widthDp = sepWidth, fontSize = digitFontSize)

                    AlarmWheelColumn(
                        value = components.millisStepIndex,
                        maxValue = maxMsStep,
                        syncKey = activeTarget,
                        itemHeight = itemHeight,
                        totalHeight = totalHeight,
                        digitFontSize = digitFontSize,
                        nestedScrollBlocker = absorbWheelOverscroll,
                        labelForAccessibility = msLabel,
                        valueFormatter = { "%03d".format(it * TrimTimeWheelHelper.MS_STEP) },
                        onValueChanged = { newMsIdx -> onUpdateComponent(null, null, null, newMsIdx) },
                        modifier = Modifier
                            .weight(1.15f)
                            .testTag("wheel_column_millis"),
                    )
                }

                // Top cylindrical edge fade scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight * 0.82f)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    drumSurface,
                                    drumSurface.copy(alpha = 0.50f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )

                // Bottom cylindrical edge fade scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight * 0.82f)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    drumSurface.copy(alpha = 0.50f),
                                    drumSurface,
                                ),
                            ),
                        ),
                )
            }

            // Per-column ▼ Decrease steppers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showHours) {
                    WheelColumnStepButton(
                        isIncrease = false,
                        enabled = components.hours > 0,
                        height = arrowHeight,
                        contentDescription = stringResource(R.string.cd_wheel_decrease_unit, hrLabel),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUpdateComponent((components.hours - 1).coerceAtLeast(0), null, null, null)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wheel_dec_hours"),
                    )
                    Spacer(modifier = Modifier.width(sepWidth))
                }
                WheelColumnStepButton(
                    isIncrease = false,
                    enabled = components.minutes > 0,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_decrease_unit, minLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, (components.minutes - 1).coerceAtLeast(0), null, null)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wheel_dec_minutes"),
                )
                Spacer(modifier = Modifier.width(sepWidth))
                WheelColumnStepButton(
                    isIncrease = false,
                    enabled = components.seconds > 0,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_decrease_unit, secLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, null, (components.seconds - 1).coerceAtLeast(0), null)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wheel_dec_seconds"),
                )
                Spacer(modifier = Modifier.width(sepWidth))
                WheelColumnStepButton(
                    isIncrease = false,
                    enabled = components.millisStepIndex > 0,
                    height = arrowHeight,
                    contentDescription = stringResource(R.string.cd_wheel_decrease_unit, msLabel),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdateComponent(null, null, null, (components.millisStepIndex - 1).coerceAtLeast(0))
                    },
                    modifier = Modifier
                        .weight(1.15f)
                        .testTag("wheel_dec_millis"),
                )
            }
        }
    }
}

@Composable
private fun WheelColumnStepButton(
    isIncrease: Boolean,
    enabled: Boolean,
    height: Dp,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.35f)
        },
        modifier = modifier
            .height(height)
            .purrFocusRing(RoundedCornerShape(12.dp))
            .handHoverCursor(enabled = enabled),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (isIncrease) {
                    Icons.Rounded.KeyboardArrowUp
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = contentDescription,
                tint = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                },
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Compact 4-button nudge strip (`-1s`, `-50ms`, `+50ms`, `+1s`) for effortless mouse, trackpad,
 * and one-tap fine positioning that seamlessly rolls across minute and second boundaries.
 */
@Composable
private fun WheelQuickNudgeBar(
    activePositionMs: Long,
    safeTotalMs: Long,
    onNudge: (Long) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wheel_quick_nudge_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TrimTimeWheelHelper.QUICK_NUDGE_PRESETS.forEach { preset ->
            val canNudge = if (preset.deltaMs < 0L) {
                activePositionMs > 0L
            } else {
                activePositionMs < safeTotalMs
            }
            val cd = stringResource(R.string.cd_wheel_nudge, preset.label)
            Surface(
                onClick = { onNudge(preset.deltaMs) },
                enabled = canNudge,
                shape = RoundedCornerShape(14.dp),
                color = if (canNudge) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                },
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (canNudge) 0.85f else 0.35f),
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .purrFocusRing(RoundedCornerShape(14.dp))
                    .handHoverCursor(enabled = canNudge)
                    .semantics { contentDescription = cd }
                    .testTag("wheel_nudge_${preset.label}"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (canNudge) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun WheelUseCurrentFrameButton(
    clampedPlayheadMs: Long,
    showHours: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .purrFocusRing(RoundedCornerShape(50))
            .handHoverCursor()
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WheelQuickLengthSection(
    draftStartMs: Long,
    draftEndMs: Long,
    safeTotalMs: Long,
    onSelectQuickLength: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.trim_wheel_quick_lengths),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
                        if (isAvailable) onSelectQuickLength(preset.durationMs)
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
                        .heightIn(min = 48.dp)
                        .purrFocusRing(RoundedCornerShape(16.dp))
                        .handHoverCursor(enabled = isAvailable)
                        .testTag("wheel_quick_length_${preset.label}"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = when {
                                !isAvailable -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                isSelected -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WheelActionFooter(
    isTrimmed: Boolean,
    useCompactFooter: Boolean,
    applyBottomNavInsets: Boolean,
    applyButtonFocusRequester: FocusRequester,
    onResetFull: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
) {
    val navModifier = if (applyBottomNavInsets) Modifier.navigationBarsPadding() else Modifier

    if (useCompactFooter) {
        // Two-row compact footer for narrow foldable cover screens (<370dp) & large font scales (>=1.3x)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(navModifier)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("wheel_compact_footer"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onResetFull,
                    enabled = isTrimmed,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor(enabled = isTrimmed)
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor()
                        .testTag("wheel_cancel_button"),
                ) {
                    Text(
                        text = stringResource(R.string.trim_wheel_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Button(
                onClick = onApply,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .focusRequester(applyButtonFocusRequester)
                    .purrFocusRing(RoundedCornerShape(50))
                    .handHoverCursor()
                    .testTag("wheel_apply_button"),
            ) {
                Text(
                    text = stringResource(R.string.trim_wheel_apply),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(navModifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onResetFull,
                enabled = isTrimmed,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .purrFocusRing(RoundedCornerShape(50))
                    .handHoverCursor(enabled = isTrimmed)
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
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor()
                        .testTag("wheel_cancel_button"),
                ) {
                    Text(
                        text = stringResource(R.string.trim_wheel_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                Button(
                    onClick = onApply,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .focusRequester(applyButtonFocusRequester)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor()
                        .testTag("wheel_apply_button"),
                ) {
                    Text(
                        text = stringResource(R.string.trim_wheel_apply),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                    )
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
    cardHeight: Dp,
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
            .height(cardHeight)
            .purrFocusRing(RoundedCornerShape(18.dp))
            .handHoverCursor()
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color(0xFFFFEEF4),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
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
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.0.sp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
        textAlign = TextAlign.Center,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

@Composable
private fun WheelSeparator(
    symbol: String,
    widthDp: Dp,
    fontSize: TextUnit,
) {
    Text(
        text = symbol,
        style = MaterialTheme.typography.headlineMedium.copy(
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
        ),
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.Center,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.width(widthDp),
    )
}

/**
 * Single magnetic 3-row alarm-clock wheel column backed by `LazyColumn` + `rememberSnapFlingBehavior`.
 *
 * Emits [onValueChanged] strictly from genuine user drag/fling, tap, or mouse-wheel interactions —
 * never during initial composition, Start↔End card switches, or quick-length shortcut animations.
 */
@Composable
private fun AlarmWheelColumn(
    value: Int,
    maxValue: Int,
    syncKey: Any,
    itemHeight: Dp,
    totalHeight: Dp,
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

    // Instant snap on Start↔End card switch; smooth glide on external shortcuts, ▲/▼ arrows, & nudges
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
        contentPadding = PaddingValues(vertical = itemHeight),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .height(totalHeight)
            .handHoverCursor()
            .onMouseWheelStep(key = safeMax) { step ->
                val nextVal = (latestValue + step).coerceIn(0, safeMax)
                if (nextVal != latestValue) {
                    userTouchActive = false
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnValueChanged(nextVal)
                    coroutineScope.launch {
                        listState.animateScrollToItem(nextVal)
                    }
                }
            }
            .nestedScroll(nestedScrollBlocker)
            .semantics { contentDescription = "$labelForAccessibility ${valueFormatter(clampedValue)}" },
    ) {
        items(count = safeMax + 1, key = { it }) { itemValue ->
            val isCentered = itemValue == centeredIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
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
                    softWrap = false,
                )
            }
        }
    }
}
