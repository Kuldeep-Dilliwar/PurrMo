package com.example.ui.components

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
        Key.MediaPlayPause -> ShortcutKey.MEDIA_PLAY_PAUSE
        Key.MediaPlay -> ShortcutKey.MEDIA_PLAY
        Key.MediaPause -> ShortcutKey.MEDIA_PAUSE
        Key.MediaRewind -> ShortcutKey.MEDIA_REWIND
        Key.MediaFastForward -> ShortcutKey.MEDIA_FAST_FORWARD
        Key.F -> ShortcutKey.F
        Key.Z -> ShortcutKey.Z
        Key.LeftBracket -> ShortcutKey.LEFT_BRACKET
        Key.RightBracket -> ShortcutKey.RIGHT_BRACKET
        Key.DirectionCenter -> ShortcutKey.DPAD_CENTER
        else -> null
    }
}

/**
 * Returns true when running on Android TV or Google TV (detected via system UI mode or Leanback
 * platform feature). Always returns false on phones, tablets, Waydroid, and ChromeOS.
 */
fun isAndroidTelevision(context: Context): Boolean {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    val configMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    if (configMode == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    return context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

/**
 * CompositionLocal advertising whether PurrMo is currently running on an Android TV / Google TV
 * screen so D-pad focus rings, overscan margins, and TV remote key routing adapt automatically.
 */
val LocalIsTelevisionMode = staticCompositionLocalOf { false }

/**
 * Pure-Kotlin D-pad vertical scrolling & modal focus-trap math used across Android TV popups
 * (Hardware Specs, About & Licenses, Render Queue, Clip Player) and verified by JVM unit tests.
 */
object TvDpadScrollMath {
    const val SHEET_STEP_DP: Int = 160
    const val TEXT_PANEL_STEP_DP: Int = 120
    const val PAGE_STEP_MULTIPLIER: Int = 3

    /**
     * Computes the next clamped scroll offset in pixels when the user presses D-pad Up (`-1`) or
     * D-pad Down (`+1`) inside a scrollable TV popup or long license text reader.
     *
     * Returns `null` when already at the requested boundary (or when the container cannot scroll)
     * so the key event bubbles cleanly and moves D-pad focus to the next button outside the pane.
     */
    fun computeNextScrollPx(
        currentScrollPx: Int,
        maxScrollPx: Int,
        directionDelta: Int,
        stepPx: Int,
    ): Int? {
        if (directionDelta == 0 || maxScrollPx <= 0 || stepPx <= 0) return null
        val safeCurrent = currentScrollPx.coerceIn(0, maxScrollPx)
        return when {
            directionDelta > 0 -> {
                if (safeCurrent >= maxScrollPx) null
                else (safeCurrent + stepPx).coerceAtMost(maxScrollPx)
            }
            else -> {
                if (safeCurrent <= 0) null
                else (safeCurrent - stepPx).coerceAtLeast(0)
            }
        }
    }

    /**
     * Background controls beneath an in-Activity overlay sheet must be excluded from D-pad focus
     * traversal whenever any sheet, time wheel, or blocking modal is visible.
     */
    fun shouldLockBackgroundFocus(hasAnyOverlayOpen: Boolean): Boolean = hasAnyOverlayOpen

    /**
     * Determines whether an outer popup sheet container should directly scroll on a key press.
     * Deliberately ignores D-pad Up/Down (returns `0`) so Compose's native directional focus
     * steps smoothly card-by-card without scrolling to the bottom and yo-yo bouncing back up.
     * Only hardware keyboard PageUp (`-1`) and PageDown (`+1`) scroll the outer sheet directly.
     */
    fun resolveSheetContainerScrollDirection(
        isPageUp: Boolean,
        isPageDown: Boolean,
    ): Int = when {
        isPageDown -> 1
        isPageUp -> -1
        else -> 0
    }
}

/**
 * Draws an unmistakable high-contrast Strawberry Berry focus ring (plus a gentle scale lift on TV)
 * whenever this control receives D-pad or keyboard focus — completely invisible during normal touch.
 * Place BEFORE `.clickable(...)` or directly on a Material 3 `Button` / `IconButton` / `Card`.
 */
fun Modifier.purrFocusRing(
    shape: Shape = RoundedCornerShape(16.dp),
    focusedBorderWidth: Dp = 3.dp,
    scaleOnFocus: Boolean = true,
): Modifier = composed {
    val isTv = LocalIsTelevisionMode.current
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused && isTv && scaleOnFocus) 1.03f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "purrFocusScale",
    )
    val ringColor = MaterialTheme.colorScheme.primary
    this
        .scale(scale)
        .then(
            if (isFocused) {
                Modifier.border(
                    width = focusedBorderWidth,
                    color = ringColor,
                    shape = shape,
                )
            } else {
                Modifier
            },
        )
        .onFocusChanged { state ->
            isFocused = state.isFocused
        }
}

/**
 * Makes a read-only info card (such as Hardware Specs or License component cards) smoothly
 * navigable with a TV remote D-pad and automatically scrolls it into view with comfortable
 * vertical breathing room on focus — while remaining a zero-overhead no-op on touch phones
 * and tablets.
 *
 * Set [isTopCard] to `true` on the first card inside a scrollable sheet so stepping back up to
 * the top smoothly brings the sheet's title header and version pill back into view as well.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.purrTvReadableCard(
    shape: Shape = RoundedCornerShape(20.dp),
    isTopCard: Boolean = false,
): Modifier = composed {
    val isTv = LocalIsTelevisionMode.current
    if (!isTv) return@composed this
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val topPaddingPx = remember(density, isTopCard) {
        with(density) { (if (isTopCard) 120.dp else 56.dp).toPx() }
    }
    val bottomPaddingPx = remember(density) {
        with(density) { 32.dp.toPx() }
    }
    this
        .onSizeChanged { cardSize = it }
        .bringIntoViewRequester(bringIntoViewRequester)
        .purrFocusRing(shape = shape, focusedBorderWidth = 2.5.dp, scaleOnFocus = false)
        .onFocusChanged { state ->
            if (state.isFocused) {
                scope.launch {
                    runCatching {
                        val paddedRect = if (cardSize.width > 0 && cardSize.height > 0) {
                            Rect(
                                left = 0f,
                                top = -topPaddingPx,
                                right = cardSize.width.toFloat(),
                                bottom = cardSize.height.toFloat() + bottomPaddingPx,
                            )
                        } else {
                            null
                        }
                        bringIntoViewRequester.bringIntoView(paddedRect)
                    }
                }
            }
        }
        .focusable()
}

/**
 * Turns a vertically scrollable long-text viewer (such as expanded GPLv3 / Apache / OFL license
 * text) into a D-pad-friendly reading viewport: pressing D-pad Up/Down or PageUp/PageDown scrolls
 * smoothly inside the text and hands focus off cleanly once the top or bottom boundary is reached.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.purrTvScrollableTextPanel(
    scrollState: ScrollState,
    shape: Shape = RoundedCornerShape(14.dp),
    stepDp: Dp = TvDpadScrollMath.TEXT_PANEL_STEP_DP.dp,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = remember(density, stepDp) { with(density) { stepDp.roundToPx() }.coerceAtLeast(1) }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }

    this
        .bringIntoViewRequester(bringIntoViewRequester)
        .purrFocusRing(shape = shape, focusedBorderWidth = 2.5.dp, scaleOnFocus = false)
        .onFocusChanged { state ->
            if (state.isFocused) {
                scope.launch {
                    runCatching { bringIntoViewRequester.bringIntoView() }
                }
            }
        }
        .onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val deltaStepPx = when (keyEvent.key) {
                Key.DirectionDown -> stepPx
                Key.DirectionUp -> -stepPx
                Key.PageDown -> stepPx * TvDpadScrollMath.PAGE_STEP_MULTIPLIER
                Key.PageUp -> -stepPx * TvDpadScrollMath.PAGE_STEP_MULTIPLIER
                else -> return@onPreviewKeyEvent false
            }
            val next = TvDpadScrollMath.computeNextScrollPx(
                currentScrollPx = scrollState.value,
                maxScrollPx = scrollState.maxValue,
                directionDelta = if (deltaStepPx > 0) 1 else -1,
                stepPx = kotlin.math.abs(deltaStepPx),
            ) ?: return@onPreviewKeyEvent false
            scope.launch {
                scrollState.animateScrollTo(next)
            }
            true
        }
        .focusable()
}

/**
 * Traps D-pad & Tab focus strictly inside an open modal/sheet so directional presses at the edges
 * never leak onto background controls behind a dimmed scrim.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.purrModalFocusTrap(): Modifier = this
    .focusProperties {
        exit = { FocusRequester.Cancel }
    }
    .focusGroup()

/**
 * Prevents D-pad & keyboard focus from entering background screen controls while an in-Activity
 * overlay sheet or wheel picker is open above them.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.purrBackgroundFocusLock(locked: Boolean): Modifier = this
    .focusProperties {
        if (TvDpadScrollMath.shouldLockBackgroundFocus(locked)) {
            canFocus = false
            enter = { FocusRequester.Cancel }
        }
    }
    .focusGroup()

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
 * Pure-Kotlin placement & pointer eligibility math for PurrMo's in-window hover tooltips.
 */
object PurrTooltipPlacementMath {
    const val HOVER_DWELL_MS: Long = 450L

    /**
     * Only hardware hover pointers (mouse or stylus) should trigger hover tooltips — never finger
     * touches so touch-screen taps and long-presses remain 100% untouched.
     */
    fun isHoverPointerEligible(pointerType: PointerType): Boolean {
        return pointerType == PointerType.Mouse || pointerType == PointerType.Stylus
    }

    /**
     * Resolves exact `(x, y)` coordinates in host-local pixels:
     * - Centers horizontally over the anchor button, clamped inside `[edgeMarginPx, hostWidth - tooltipWidth - edgeMarginPx]`.
     * - Places above the anchor with `gapPx` clearance by default; flips cleanly below the anchor
     *   if there isn't room above (e.g. top-bar icons), then clamps inside the host height.
     */
    fun resolvePositionPx(
        anchorLeftPx: Int,
        anchorTopPx: Int,
        anchorRightPx: Int,
        anchorBottomPx: Int,
        tooltipWidthPx: Int,
        tooltipHeightPx: Int,
        hostWidthPx: Int,
        hostHeightPx: Int,
        gapPx: Int,
        edgeMarginPx: Int,
    ): IntOffset {
        val anchorCenterX = (anchorLeftPx + anchorRightPx) / 2
        val desiredX = anchorCenterX - (tooltipWidthPx / 2)
        val maxX = (hostWidthPx - tooltipWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedX = desiredX.coerceIn(edgeMarginPx, maxX)

        val aboveY = anchorTopPx - tooltipHeightPx - gapPx
        val belowY = anchorBottomPx + gapPx
        val preferredY = if (aboveY >= edgeMarginPx) {
            aboveY
        } else if (belowY + tooltipHeightPx + edgeMarginPx <= hostHeightPx) {
            belowY
        } else {
            aboveY
        }
        val maxY = (hostHeightPx - tooltipHeightPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedY = preferredY.coerceIn(edgeMarginPx, maxY)
        return IntOffset(x = clampedX, y = clampedY)
    }
}

data class PurrTooltipRequest(
    val anchorKey: Any,
    val text: String,
    val anchorBoundsInRoot: Rect,
)

@Stable
class PurrTooltipController(
    private val scope: CoroutineScope,
) {
    var activeTooltip by mutableStateOf<PurrTooltipRequest?>(null)
        private set

    private var dwellJob: Job? = null
    private var pendingAnchorKey: Any? = null

    fun scheduleHoverShow(
        anchorKey: Any,
        text: String,
        anchorBoundsInRoot: Rect,
        dwellMs: Long = PurrTooltipPlacementMath.HOVER_DWELL_MS,
    ) {
        if (text.isBlank() || anchorBoundsInRoot.isEmpty) return
        val current = activeTooltip
        if (current != null && current.anchorKey === anchorKey) {
            activeTooltip = current.copy(text = text, anchorBoundsInRoot = anchorBoundsInRoot)
            return
        }
        dwellJob?.cancel()
        pendingAnchorKey = anchorKey
        // Dismiss any previous tooltip immediately when hovering onto a different anchor
        if (current != null && current.anchorKey !== anchorKey) {
            activeTooltip = null
        }
        dwellJob = scope.launch {
            delay(dwellMs)
            if (pendingAnchorKey === anchorKey) {
                activeTooltip = PurrTooltipRequest(
                    anchorKey = anchorKey,
                    text = text,
                    anchorBoundsInRoot = anchorBoundsInRoot,
                )
            }
        }
    }

    fun dismiss(anchorKey: Any? = null) {
        if (anchorKey == null || pendingAnchorKey === anchorKey) {
            dwellJob?.cancel()
            dwellJob = null
            pendingAnchorKey = null
        }
        if (anchorKey == null || activeTooltip?.anchorKey === anchorKey) {
            activeTooltip = null
        }
    }
}

val LocalPurrTooltipController = staticCompositionLocalOf<PurrTooltipController?> { null }

/**
 * In-window passive hover tooltip host.
 *
 * Unlike Material 3's `TooltipBox`, this creates **zero** Android `PopupWindow` sub-windows:
 * it never steals window focus, never triggers Waydroid/mouse `HOVER_EXIT` flicker loops,
 * never intercepts or swallows clicks, and automatically clears when the Activity pauses
 * (e.g. when launching Android Photo Picker) or when any modal overlay opens.
 */
@Composable
fun PurrTooltipHost(
    dismissTrigger: Any? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(scope) { PurrTooltipController(scope) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var hostOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                controller.dismiss()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.dismiss()
        }
    }

    DisposableEffect(dismissTrigger, controller) {
        controller.dismiss()
        onDispose { }
    }

    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.roundToPx() }
    val edgeMarginPx = with(density) { 10.dp.roundToPx() }

    CompositionLocalProvider(LocalPurrTooltipController provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    hostOriginInRoot = coords.positionInRoot()
                },
        ) {
            content()

            val active = controller.activeTooltip
            var lastRendered by remember { mutableStateOf<PurrTooltipRequest?>(null) }
            if (active != null) {
                lastRendered = active
            }

            AnimatedVisibility(
                visible = active != null,
                enter = fadeIn(animationSpec = tween(durationMillis = 140)),
                exit = fadeOut(animationSpec = tween(durationMillis = 90)),
                modifier = Modifier.fillMaxSize(),
            ) {
                val tooltip = active ?: lastRendered
                if (tooltip != null) {
                    val localLeft = (tooltip.anchorBoundsInRoot.left - hostOriginInRoot.x).roundToInt()
                    val localTop = (tooltip.anchorBoundsInRoot.top - hostOriginInRoot.y).roundToInt()
                    val localRight = (tooltip.anchorBoundsInRoot.right - hostOriginInRoot.x).roundToInt()
                    val localBottom = (tooltip.anchorBoundsInRoot.bottom - hostOriginInRoot.y).roundToInt()

                    val pillShape = RoundedCornerShape(12.dp)
                    Layout(
                        modifier = Modifier.fillMaxSize(),
                        content = {
                            Box(
                                modifier = Modifier
                                    .shadow(elevation = 4.dp, shape = pillShape, clip = false)
                                    .background(
                                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f),
                                        shape = pillShape,
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = tooltip.text,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                    ) { measurables, constraints ->
                        val maxTooltipW = (constraints.maxWidth - edgeMarginPx * 2)
                            .coerceAtLeast(0)
                        val placeable = measurables.first().measure(
                            constraints.copy(
                                minWidth = 0,
                                minHeight = 0,
                                maxWidth = maxTooltipW,
                            ),
                        )
                        val pos = PurrTooltipPlacementMath.resolvePositionPx(
                            anchorLeftPx = localLeft,
                            anchorTopPx = localTop,
                            anchorRightPx = localRight,
                            anchorBottomPx = localBottom,
                            tooltipWidthPx = placeable.width,
                            tooltipHeightPx = placeable.height,
                            hostWidthPx = constraints.maxWidth,
                            hostHeightPx = constraints.maxHeight,
                            gapPx = gapPx,
                            edgeMarginPx = edgeMarginPx,
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(pos.x, pos.y)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Passive, zero-flicker hover tooltip anchor for icon-only buttons and compact controls.
 * Observes hover on [PointerEventPass.Final] without consuming any clicks or touches.
 */
@Composable
fun PurrTooltipBox(
    tooltipText: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val controller = LocalPurrTooltipController.current
    if (controller == null) {
        Box(modifier = modifier) { content() }
        return
    }

    val anchorKey = remember { Any() }
    val latestText by rememberUpdatedState(tooltipText)
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }

    DisposableEffect(controller, anchorKey) {
        onDispose {
            controller.dismiss(anchorKey)
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                anchorBounds = coords.boundsInRoot()
            }
            .pointerInput(controller, anchorKey) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        when (event.type) {
                            PointerEventType.Enter -> {
                                val isHoverPointer = event.changes.any { change ->
                                    PurrTooltipPlacementMath.isHoverPointerEligible(change.type)
                                }
                                if (isHoverPointer && !anchorBounds.isEmpty) {
                                    controller.scheduleHoverShow(
                                        anchorKey = anchorKey,
                                        text = latestText,
                                        anchorBoundsInRoot = anchorBounds,
                                    )
                                }
                            }
                            PointerEventType.Exit,
                            PointerEventType.Press,
                            PointerEventType.Release,
                            PointerEventType.Scroll,
                            -> {
                                controller.dismiss(anchorKey)
                            }
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        content()
    }
}
