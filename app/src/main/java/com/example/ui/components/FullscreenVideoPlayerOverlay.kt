package com.example.ui.components

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Resources
import android.database.ContentObserver
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.engine.FullscreenGestureMath
import com.example.engine.FullscreenPlayerMath
import com.example.engine.MediaExportHelper
import com.example.engine.ParsedContainerMetadata
import com.example.engine.SubtitleCueWindow
import com.example.engine.SubtitleTrackConverter
import com.example.engine.SwipeControlKind
import com.example.engine.TrimPlaybackController
import com.example.engine.VideoScaleMode
import com.example.ui.input.FullscreenTvFocusTarget
import com.example.ui.input.FullscreenTvKeyAction
import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Launch payload handed from Studio or My PurrMo Clips into the zero-bloat Fullscreen Video Player.
 */
data class FullscreenPlayerRequest(
    val videoUri: Uri,
    val title: String,
    val badgeLabel: String,
    val resolutionLabel: String,
    val initialPositionMs: Long = 0L,
    val initialPlaybackSpeed: Float = 1.0f,
    val initialMute: Boolean = false,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = Long.MAX_VALUE,
)

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@SuppressLint("DiscouragedApi")
private fun readMaxSystemBrightness(): Int {
    val resId = Resources.getSystem().getIdentifier(
        "config_screenBrightnessSettingMaximum",
        "integer",
        "android",
    )
    if (resId == 0) return 255
    return runCatching { Resources.getSystem().getInteger(resId) }
        .getOrDefault(255)
        .let { if (it > 0) it else 255 }
}

@SuppressLint("SourceLockedOrientationActivity")
private fun toggleFullscreenOrientation(activity: Activity?, isCurrentlyLandscape: Boolean) {
    activity?.requestedOrientation = if (isCurrentlyLandscape) {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    } else {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
}

/**
 * Zero-bloat immersive Fullscreen Video Player built directly on Android's native [MediaPlayer]
 * + [TextureView] and PurrMo's existing pure-Kotlin container track & subtitle parser.
 */
@Composable
fun FullscreenVideoPlayerOverlay(
    request: FullscreenPlayerRequest,
    onExit: (lastPositionMs: Long) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val viewConfiguration = LocalViewConfiguration.current
    val palette = rememberFullscreenPlayerPalette()
    val isTelevisionMode = LocalIsTelevisionMode.current
    val hostActivity = remember(context) { context.findHostActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val playerHolder = remember { FullscreenPlayerHolder() }
    val seekGate = remember(request.videoUri) { TrimPlaybackController.SeekGate() }
    val rootHiddenFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val tracksButtonFocusRequester = remember { FocusRequester() }
    val speedButtonFocusRequester = remember { FocusRequester() }
    var isSeekSliderFocused by remember { mutableStateOf(false) }

    var isPrepared by remember(request.videoUri) { mutableStateOf(false) }
    var isPlaying by remember(request.videoUri) { mutableStateOf(false) }
    var resumeOnForeground by remember { mutableStateOf(false) }
    var playbackError by remember(request.videoUri) { mutableStateOf<String?>(null) }

    var durationMs by remember(request.videoUri) { mutableLongStateOf(0L) }
    var positionMs by remember(request.videoUri) {
        mutableLongStateOf(request.initialPositionMs.coerceAtLeast(request.trimStartMs.coerceAtLeast(0L)))
    }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(positionMs) }

    val trimWindow = remember(request.trimStartMs, request.trimEndMs, durationMs) {
        FullscreenPlayerMath.resolveTrimWindow(
            rawTrimStartMs = request.trimStartMs,
            rawTrimEndMs = request.trimEndMs,
            totalDurationMs = durationMs,
        )
    }

    var videoAspectRatio by remember(request.videoUri) { mutableFloatStateOf(16f / 9f) }
    var scaleMode by remember { mutableStateOf(VideoScaleMode.FIT) }
    var zoomScale by remember { mutableFloatStateOf(1.0f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    var playbackSpeed by remember(request.videoUri) {
        mutableFloatStateOf(request.initialPlaybackSpeed.coerceIn(0.25f, 2.0f))
    }
    var skipStepSeconds by remember { mutableIntStateOf(FullscreenPlayerMath.DEFAULT_SKIP_STEP_SECONDS) }
    var isMuted by remember(request.videoUri) { mutableStateOf(request.initialMute) }

    var controlsVisible by remember { mutableStateOf(true) }
    var showSpeedStrip by remember { mutableStateOf(false) }
    var showTrackPicker by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableLongStateOf(0L) }

    var burstDirection by remember { mutableIntStateOf(0) }
    var burstSeconds by remember { mutableIntStateOf(0) }
    var burstTick by remember { mutableLongStateOf(0L) }

    // Swipe-to-adjust brightness (left) & system media volume (right) state
    var activeSwipeKind by remember { mutableStateOf(SwipeControlKind.NONE) }
    var isSwipeDragging by remember { mutableStateOf(false) }
    var swipeHudVisible by remember { mutableStateOf(false) }
    var swipeHudTick by remember { mutableLongStateOf(0L) }
    val maxSystemBrightness = remember { readMaxSystemBrightness() }
    var brightnessNormalized by remember {
        val currentWinBrightness = hostActivity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val sysBrightness = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        mutableFloatStateOf(
            FullscreenGestureMath.initialBrightnessNormalized(
                windowBrightness = currentWinBrightness,
                systemBrightness255 = sysBrightness,
                maxSystemBrightness = maxSystemBrightness,
            ),
        )
    }
    var volumeNormalized by remember {
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
        mutableFloatStateOf(FullscreenGestureMath.volumeStepToNormalized(curVol, maxVol))
    }

    // Track discovery & subtitle overlay state
    var containerMeta by remember(request.videoUri) { mutableStateOf<ParsedContainerMetadata?>(null) }
    var audioTrackOptions by remember(request.videoUri) { mutableStateOf<List<FullscreenAudioTrackOption>>(emptyList()) }
    var selectedAudioTrackIndex by remember(request.videoUri) { mutableStateOf<Int?>(null) }
    var subtitleTrackOptions by remember(request.videoUri) { mutableStateOf<List<FullscreenSubtitleTrackOption>>(emptyList()) }
    var selectedSubtitleId by remember(request.videoUri) { mutableStateOf<String?>(null) }
    var loadedSubtitleWindows by remember(request.videoUri) { mutableStateOf<List<SubtitleCueWindow>>(emptyList()) }
    var isLoadingSubtitles by remember { mutableStateOf(false) }
    var closePickerWhenSubtitlesLoaded by remember(request.videoUri) { mutableStateOf(false) }
    var nativeTimedText by remember(request.videoUri) { mutableStateOf<String?>(null) }

    val currentPosState by rememberUpdatedState(positionMs)
    val currentSpeedState by rememberUpdatedState(playbackSpeed)
    val currentMuteState by rememberUpdatedState(isMuted)
    val currentIsScrubbing by rememberUpdatedState(isScrubbing)
    val currentDurationState by rememberUpdatedState(durationMs)
    val currentTrimWindow by rememberUpdatedState(trimWindow)
    val currentSkipStep by rememberUpdatedState(skipStepSeconds)
    val currentOnExit by rememberUpdatedState(onExit)
    val currentZoomScale by rememberUpdatedState(zoomScale)
    val currentOverlaysOpen by rememberUpdatedState(showTrackPicker || showSpeedStrip)
    val currentIsSwipeDragging by rememberUpdatedState(isSwipeDragging)
    val currentIsSeekSliderFocused by rememberUpdatedState(isSeekSliderFocused)

    fun readCurrentBrightness(): Float {
        val winBrightness = hostActivity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val sysBrightness = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        return FullscreenGestureMath.initialBrightnessNormalized(
            windowBrightness = winBrightness,
            systemBrightness255 = sysBrightness,
            maxSystemBrightness = maxSystemBrightness,
        )
    }

    fun applyWindowBrightness(normalized: Float) {
        val target = FullscreenGestureMath.normalizedToWindowBrightness(normalized)
        val win = hostActivity?.window ?: return
        val attrs = win.attributes
        if (abs(attrs.screenBrightness - target) > 0.001f) {
            attrs.screenBrightness = target
            win.attributes = attrs
        }
    }

    fun readCurrentVolumeNormalized(): Float {
        val am = audioManager ?: return volumeNormalized
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return FullscreenGestureMath.volumeStepToNormalized(curVol, maxVol)
    }

    fun applySystemMediaVolume(normalized: Float) {
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVol <= 0) return
        val targetStep = FullscreenGestureMath.normalizedToVolumeStep(normalized, maxVol)
        val currentStep = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (targetStep != currentStep) {
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0) }
        }
        if (targetStep > 0 && currentMuteState) {
            isMuted = false
        }
    }

    fun bumpInteraction() {
        interactionTick += 1L
        controlsVisible = true
    }

    fun exitFullscreen() {
        currentOnExit(currentPosState)
    }

    fun applyVolume(mp: MediaPlayer) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val v = if (currentMuteState) 0f else 1f
        runCatching { mp.setVolume(v, v) }
    }

    fun applySpeedIfStarted(mp: MediaPlayer) {
        if (!playerHolder.isPrepared || !playerHolder.isStarted || playerHolder.isReleased) return
        val speed = currentSpeedState.coerceIn(0.25f, 2.0f)
        if (playerHolder.appliedSpeed == speed) return
        runCatching {
            mp.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1.0f)
            playerHolder.appliedSpeed = speed
        }
    }

    fun seekAbsolute(mp: MediaPlayer, targetMs: Long) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val window = currentTrimWindow
        val clamped = if (window.isTrimmed && window.durationMs > 0L) {
            targetMs.coerceIn(window.startMs, window.endMs)
        } else {
            val maxMs = currentDurationState.takeIf { it > 0L } ?: targetMs.coerceAtLeast(0L)
            targetMs.coerceIn(0L, maxMs)
        }
        val dispatchMs = seekGate.requestSeek(clamped, SystemClock.elapsedRealtime())
        positionMs = clamped
        if (dispatchMs != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mp.seekTo(dispatchMs, MediaPlayer.SEEK_CLOSEST)
                } else {
                    mp.seekTo(dispatchMs.toInt())
                }
            }
        }
    }

    fun startPlayback(mp: MediaPlayer) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        if (playerHolder.surface == null) {
            playerHolder.pendingAutoStart = true
            return
        }
        applyVolume(mp)
        runCatching {
            mp.start()
            playerHolder.isStarted = true
            playerHolder.pendingAutoStart = false
            isPlaying = true
            applySpeedIfStarted(mp)
        }
    }

    fun pausePlayback(mp: MediaPlayer) {
        playerHolder.pendingAutoStart = false
        if (playerHolder.isPrepared && playerHolder.isStarted && !playerHolder.isReleased) {
            runCatching { mp.pause() }
        }
        playerHolder.isStarted = false
        isPlaying = false
    }

    fun togglePlayPause() {
        val mp = playerHolder.player ?: return
        if (!playerHolder.isPrepared) return
        bumpInteraction()
        if (playerHolder.isStarted) {
            pausePlayback(mp)
        } else {
            val window = currentTrimWindow
            if (window.isTrimmed && FullscreenPlayerMath.shouldLoopAtTrimEnd(currentPosState, window)) {
                seekAbsolute(mp, window.startMs)
            }
            startPlayback(mp)
        }
    }

    fun seekByDelta(deltaMs: Long, showBurst: Boolean = false) {
        val mp = playerHolder.player ?: return
        if (!playerHolder.isPrepared) return
        val window = currentTrimWindow
        val minBound = if (window.isTrimmed) window.startMs else 0L
        val maxBound = if (window.isTrimmed) window.endMs else currentDurationState
        val target = FullscreenPlayerMath.clampSeekTargetMs(
            currentPosMs = currentPosState,
            deltaMs = deltaMs,
            minBoundMs = minBound,
            maxBoundMs = maxBound,
        )
        seekAbsolute(mp, target)
        if (showBurst) {
            val dir = if (deltaMs < 0L) -1 else 1
            val stepSec = (kotlin.math.abs(deltaMs) / 1000L).toInt().coerceAtLeast(1)
            val (nextDir, nextSec) = FullscreenPlayerMath.accumulateSeekBurst(
                previousDirection = burstDirection,
                previousAccumulatedSeconds = burstSeconds,
                newDirection = dir,
                stepSeconds = stepSec,
            )
            burstDirection = nextDir
            burstSeconds = nextSec
            burstTick += 1L
        } else {
            bumpInteraction()
        }
    }

    fun refreshDiscoveredTracks(mp: MediaPlayer, meta: ParsedContainerMetadata?) {
        val trackInfos = runCatching { mp.trackInfo }.getOrNull().orEmpty()
        val audioOpts = mutableListOf<FullscreenAudioTrackOption>()
        val subOpts = mutableListOf<FullscreenSubtitleTrackOption>()
        var audioOrdinal = 0
        var timedTextOrdinal = 0

        for ((index, info) in trackInfos.withIndex()) {
            when (info.trackType) {
                MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO -> {
                    val parsed = meta?.audioTracks?.getOrNull(audioOrdinal)
                    val iso3 = parsed?.languageIso3?.takeIf { it != "und" }
                        ?: SubtitleTrackConverter.normalizeLanguageToIso639_2(info.language)
                    val badge = SubtitleTrackConverter.shortLanguageBadge(iso3)
                    val title = parsed?.resolveDisplayTitle(audioOrdinal + 1)
                        ?: SubtitleTrackConverter.displayLanguageName(info.language, audioOrdinal + 1)
                    audioOpts.add(
                        FullscreenAudioTrackOption(
                            mediaPlayerTrackIndex = index,
                            label = title,
                            languageBadge = badge,
                        ),
                    )
                    audioOrdinal++
                }
                MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT -> {
                    timedTextOrdinal++
                    if (meta == null || meta.textSubtitleTracks.isEmpty()) {
                        val iso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(info.language)
                        val badge = SubtitleTrackConverter.shortLanguageBadge(iso3)
                        val title = SubtitleTrackConverter.displayLanguageName(info.language, timedTextOrdinal)
                        subOpts.add(
                            FullscreenSubtitleTrackOption(
                                id = "mp_$index",
                                label = title,
                                languageBadge = badge,
                                isContainerParsed = false,
                                mediaPlayerTrackIndex = index,
                            ),
                        )
                    }
                }
                else -> Unit
            }
        }

        if (meta != null && meta.textSubtitleTracks.isNotEmpty()) {
            meta.textSubtitleTracks.forEachIndexed { idx, ct ->
                subOpts.add(
                    FullscreenSubtitleTrackOption(
                        id = "ct_${ct.containerTrackId}",
                        label = ct.resolveDisplayTitle(idx + 1),
                        languageBadge = SubtitleTrackConverter.shortLanguageBadge(ct.languageIso3),
                        isContainerParsed = true,
                        containerTrackId = ct.containerTrackId,
                    ),
                )
            }
        }

        audioTrackOptions = audioOpts
        if (selectedAudioTrackIndex == null && audioOpts.isNotEmpty()) {
            val nativeSelected = runCatching {
                mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)
            }.getOrDefault(-1)
            selectedAudioTrackIndex = if (nativeSelected >= 0 &&
                audioOpts.any { it.mediaPlayerTrackIndex == nativeSelected }
            ) {
                nativeSelected
            } else {
                audioOpts.first().mediaPlayerTrackIndex
            }
        }
        subtitleTrackOptions = subOpts
    }

    // Manage true edge-to-edge window, cutout mode, immersive system bars, brightness restore, & orientation
    DisposableEffect(hostActivity, view, palette.isDark) {
        val window = hostActivity?.window
        val originalOrientation = hostActivity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val originalActivityBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val originalCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window?.attributes?.layoutInDisplayCutoutMode
                ?: WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        } else {
            0
        }

        window?.let { tw ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val attrs = tw.attributes
                attrs.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                tw.attributes = attrs
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tw.isNavigationBarContrastEnforced = false
            }
        }

        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val originalLightStatus = controller?.isAppearanceLightStatusBars ?: false
        val originalLightNav = controller?.isAppearanceLightNavigationBars ?: false
        controller?.isAppearanceLightStatusBars = !palette.isDark
        controller?.isAppearanceLightNavigationBars = !palette.isDark
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller?.isAppearanceLightStatusBars = originalLightStatus
            controller?.isAppearanceLightNavigationBars = originalLightNav
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && window != null) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = originalCutoutMode
                window.attributes = attrs
            }
            if (window != null) {
                val attrs = window.attributes
                attrs.screenBrightness = originalActivityBrightness
                window.attributes = attrs
            }
            if (hostActivity != null && hostActivity.requestedOrientation != originalOrientation) {
                hostActivity.requestedOrientation = originalOrientation
            }
        }
    }

    // Keep volume level synced when the user presses physical volume keys
    DisposableEffect(context, audioManager) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val isMusicVolume = uri == null || uri.lastPathSegment?.startsWith("volume_music") == true
                if (isMusicVolume && !currentIsSwipeDragging) {
                    volumeNormalized = readCurrentVolumeNormalized()
                }
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                observer,
            )
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    // Zero-copy container track inspection for real names & MKV/MP4 subtitle lists
    LaunchedEffect(request.videoUri) {
        val meta = withContext(Dispatchers.IO) {
            runCatching { MediaExportHelper.inspectContainerMetadata(context, request.videoUri) }.getOrNull()
        }
        containerMeta = meta
        playerHolder.player?.takeIf { playerHolder.isPrepared && !playerHolder.isReleased }?.let { mp ->
            refreshDiscoveredTracks(mp, meta)
        }
    }

    // Auto-hide controls while playing uninterrupted
    LaunchedEffect(controlsVisible, isPlaying, isScrubbing, showTrackPicker, showSpeedStrip, interactionTick) {
        if (controlsVisible && isPlaying && !isScrubbing && !showTrackPicker && !showSpeedStrip) {
            delay(FullscreenPlayerMath.CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    // Auto-dismiss double-tap burst indicator
    LaunchedEffect(burstTick) {
        if (burstTick > 0L) {
            delay(FullscreenPlayerMath.DOUBLE_TAP_BURST_TIMEOUT_MS)
            burstDirection = 0
            burstSeconds = 0
        }
    }

    // Auto-fade glowing vertical brightness/volume pill after finger lift
    LaunchedEffect(swipeHudVisible, isSwipeDragging, swipeHudTick) {
        if (swipeHudVisible && !isSwipeDragging) {
            delay(FullscreenGestureMath.HUD_AUTO_HIDE_MS)
            swipeHudVisible = false
            activeSwipeKind = SwipeControlKind.NONE
        }
    }

    // Hide swipe HUD immediately if user opens Track Picker or Speed Strip
    LaunchedEffect(showTrackPicker, showSpeedStrip) {
        if (showTrackPicker || showSpeedStrip) {
            swipeHudVisible = false
            activeSwipeKind = SwipeControlKind.NONE
            isSwipeDragging = false
        }
    }

    // Request focus cleanly on open (Play/Pause on TV, root key anchor on non-TV)
    LaunchedEffect(isTelevisionMode) {
        val targetRequester = if (isTelevisionMode) {
            playPauseFocusRequester
        } else {
            rootHiddenFocusRequester
        }
        repeat(5) {
            if (runCatching { targetRequester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
            delay(20L)
        }
    }

    // Track previous control/sub-panel state so TV focus restores deterministically
    var prevControlsVisible by remember { mutableStateOf(controlsVisible) }
    var prevTrackPickerOpen by remember { mutableStateOf(showTrackPicker) }
    var prevSpeedStripOpen by remember { mutableStateOf(showSpeedStrip) }

    LaunchedEffect(isTelevisionMode, controlsVisible, showTrackPicker, showSpeedStrip) {
        if (!controlsVisible || showTrackPicker) {
            isSeekSliderFocused = false
        }
        val target = StudioShortcutResolver.resolveFullscreenRestoreTarget(
            isTelevisionMode = isTelevisionMode,
            wasControlsVisible = prevControlsVisible,
            controlsVisible = controlsVisible,
            wasTrackPickerOpen = prevTrackPickerOpen,
            showTrackPicker = showTrackPicker,
            wasSpeedStripOpen = prevSpeedStripOpen,
            showSpeedStrip = showSpeedStrip,
        )
        prevControlsVisible = controlsVisible
        prevTrackPickerOpen = showTrackPicker
        prevSpeedStripOpen = showSpeedStrip

        val requester = when (target) {
            FullscreenTvFocusTarget.NONE -> return@LaunchedEffect
            FullscreenTvFocusTarget.ROOT_HIDDEN_ANCHOR -> rootHiddenFocusRequester
            FullscreenTvFocusTarget.PLAY_PAUSE -> playPauseFocusRequester
            FullscreenTvFocusTarget.TRACKS_BUTTON -> tracksButtonFocusRequester
            FullscreenTvFocusTarget.SPEED_BUTTON -> speedButtonFocusRequester
        }
        repeat(6) {
            if (runCatching { requester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
            delay(24L)
        }
    }

    // Prepare dedicated fullscreen MediaPlayer
    DisposableEffect(request.videoUri) {
        val mp = MediaPlayer()
        playerHolder.attachPlayer(mp)
        isPrepared = false
        isPlaying = false
        playbackError = null

        runCatching {
            mp.setDataSource(context, request.videoUri)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoAspectRatio = w.toFloat() / h.toFloat()
                }
            }
            mp.setOnSeekCompleteListener {
                val (pending, _) = seekGate.onSeekComplete(SystemClock.elapsedRealtime())
                if (pending != null && !playerHolder.isReleased) {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            mp.seekTo(pending, MediaPlayer.SEEK_CLOSEST)
                        } else {
                            mp.seekTo(pending.toInt())
                        }
                    }
                }
            }
            mp.setOnCompletionListener { completed ->
                if (playerHolder.isReleased || playerHolder.player !== completed) return@setOnCompletionListener
                val window = currentTrimWindow
                if (window.isTrimmed && window.durationMs > 0L) {
                    seekAbsolute(completed, window.startMs)
                    startPlayback(completed)
                } else {
                    playerHolder.isStarted = false
                    isPlaying = false
                    controlsVisible = true
                    if (durationMs > 0L) {
                        positionMs = durationMs
                    }
                }
            }
            mp.setOnTimedTextListener { _, text ->
                nativeTimedText = text?.text?.trim()?.takeIf { it.isNotEmpty() }
            }
            mp.setOnErrorListener { _, _, _ ->
                playbackError = context.getString(R.string.fullscreen_error_playback)
                isPlaying = false
                true
            }
            mp.setOnPreparedListener { prepared ->
                if (playerHolder.isReleased || playerHolder.player !== prepared) return@setOnPreparedListener
                playerHolder.isPrepared = true
                isPrepared = true
                val realDurationMs = prepared.duration.toLong().coerceAtLeast(0L)
                durationMs = realDurationMs
                if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
                    videoAspectRatio = prepared.videoWidth.toFloat() / prepared.videoHeight.toFloat()
                }
                applyVolume(prepared)
                refreshDiscoveredTracks(prepared, containerMeta)

                val preparedWindow = FullscreenPlayerMath.resolveTrimWindow(
                    rawTrimStartMs = request.trimStartMs,
                    rawTrimEndMs = request.trimEndMs,
                    totalDurationMs = realDurationMs,
                )
                val initialPos = FullscreenPlayerMath.resolveInitialTrimPositionMs(
                    initialPositionMs = request.initialPositionMs,
                    window = preparedWindow,
                )
                positionMs = initialPos
                if (initialPos > 0L) {
                    val dispatchMs = seekGate.requestSeek(initialPos, SystemClock.elapsedRealtime())
                    if (dispatchMs != null) {
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                prepared.seekTo(dispatchMs, MediaPlayer.SEEK_CLOSEST)
                            } else {
                                prepared.seekTo(dispatchMs.toInt())
                            }
                        }
                    }
                }
                startPlayback(prepared)
            }
            mp.prepareAsync()
        }.onFailure {
            playbackError = context.getString(R.string.fullscreen_error_playback)
        }

        onDispose {
            playerHolder.detachAndReleasePlayer(mp)
        }
    }

    // Lifecycle auto-pause / resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val mp = playerHolder.player ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    if (playerHolder.isStarted) {
                        resumeOnForeground = true
                        pausePlayback(mp)
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (resumeOnForeground) {
                        resumeOnForeground = false
                        startPlayback(mp)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // React to mute / speed changes immediately
    LaunchedEffect(isMuted, isPrepared) {
        playerHolder.player?.let { applyVolume(it) }
    }
    LaunchedEffect(playbackSpeed, isPlaying, isPrepared) {
        playerHolder.player?.let { applySpeedIfStarted(it) }
    }

    // Poll playhead smoothly for scrub bar, trim-window looping, & subtitle sync
    LaunchedEffect(isPrepared, isPlaying) {
        while (isPrepared && isPlaying) {
            val mp = playerHolder.player
            val window = currentTrimWindow
            if (mp != null && !playerHolder.isReleased && !currentIsScrubbing && !seekGate.isSeekInFlight(SystemClock.elapsedRealtime())) {
                val polled = runCatching { mp.currentPosition.toLong() }.getOrNull()
                if (polled != null) {
                    if (FullscreenPlayerMath.shouldLoopAtTrimEnd(polled, window)) {
                        seekAbsolute(mp, window.startMs)
                    } else if (window.isTrimmed && window.durationMs > 0L) {
                        positionMs = polled.coerceIn(window.startMs, window.endMs)
                    } else {
                        positionMs = polled.coerceAtLeast(0L)
                    }
                }
            }
            delay(if (window.isTrimmed) 40L else 80L)
        }
    }

    val activeSubtitleText = remember(positionMs, loadedSubtitleWindows, nativeTimedText, selectedSubtitleId) {
        when {
            selectedSubtitleId == null -> null
            loadedSubtitleWindows.isNotEmpty() ->
                FullscreenPlayerMath.findActiveSubtitleText(loadedSubtitleWindows, positionMs * 1000L)
            else -> nativeTimedText
        }
    }

    BackHandler {
        when {
            showTrackPicker -> {
                closePickerWhenSubtitlesLoaded = false
                showTrackPicker = false
            }
            showSpeedStrip -> showSpeedStrip = false
            else -> exitFullscreen()
        }
    }

    val isTrimmedPreview = trimWindow.isTrimmed
    val trackBadgeCount = (audioTrackOptions.size.takeIf { it > 1 } ?: 0) + subtitleTrackOptions.size

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.backdrop)
            .clipToBounds()
            .focusRequester(rootHiddenFocusRequester)
            .focusTarget()
            .purrModalFocusTrap()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        // Only wake controls on unpressed mouse/stylus hover — never on touch drags
                        // so brightness/volume swipes stay quiet when controls are hidden.
                        val isHoverMove = event.changes.any {
                            (it.type == PointerType.Mouse || it.type == PointerType.Stylus) && !it.pressed
                        }
                        if (event.type == PointerEventType.Move && isHoverMove) {
                            bumpInteraction()
                        }
                    }
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                val shortcutKey = keyEvent.toShortcutKeyOrNull() ?: return@onPreviewKeyEvent false
                if (!showTrackPicker) {
                    when (shortcutKey) {
                        ShortcutKey.M -> {
                            isMuted = !isMuted
                            bumpInteraction()
                            return@onPreviewKeyEvent true
                        }
                        ShortcutKey.Z -> {
                            scaleMode = if (scaleMode == VideoScaleMode.FIT) VideoScaleMode.FILL else VideoScaleMode.FIT
                            zoomScale = 1f
                            panX = 0f
                            panY = 0f
                            bumpInteraction()
                            return@onPreviewKeyEvent true
                        }
                        ShortcutKey.LEFT_BRACKET -> {
                            playbackSpeed = FullscreenPlayerMath.stepSpeed(playbackSpeed, -1)
                            bumpInteraction()
                            return@onPreviewKeyEvent true
                        }
                        ShortcutKey.RIGHT_BRACKET -> {
                            playbackSpeed = FullscreenPlayerMath.stepSpeed(playbackSpeed, 1)
                            bumpInteraction()
                            return@onPreviewKeyEvent true
                        }
                        else -> Unit
                    }
                }

                when (
                    StudioShortcutResolver.resolveFullscreenTvKey(
                        key = shortcutKey,
                        isTelevisionMode = isTelevisionMode,
                        controlsVisible = controlsVisible,
                        showTrackPicker = showTrackPicker,
                        isSeekSliderFocused = currentIsSeekSliderFocused,
                    )
                ) {
                    FullscreenTvKeyAction.DISMISS_OVERLAY_OR_EXIT -> {
                        when {
                            showTrackPicker -> {
                                closePickerWhenSubtitlesLoaded = false
                                showTrackPicker = false
                            }
                            showSpeedStrip -> showSpeedStrip = false
                            else -> exitFullscreen()
                        }
                        true
                    }
                    FullscreenTvKeyAction.TOGGLE_PLAY_PAUSE -> {
                        togglePlayPause()
                        true
                    }
                    FullscreenTvKeyAction.SEEK_BACKWARD -> {
                        seekByDelta(-currentSkipStep * 1000L, showBurst = true)
                        true
                    }
                    FullscreenTvKeyAction.SEEK_FORWARD -> {
                        seekByDelta(currentSkipStep * 1000L, showBurst = true)
                        true
                    }
                    FullscreenTvKeyAction.WAKE_CONTROLS -> {
                        bumpInteraction()
                        true
                    }
                    FullscreenTvKeyAction.PASS_THROUGH_AND_BUMP -> {
                        bumpInteraction()
                        false
                    }
                    FullscreenTvKeyAction.PASS_THROUGH -> false
                }
            }
            .testTag("fullscreen_video_player"),
    ) {
        val containerWPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerHPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val (baseW, baseH) = FullscreenPlayerMath.computeBaseContentSize(
            containerWidth = containerWPx,
            containerHeight = containerHPx,
            videoAspectRatio = videoAspectRatio,
            scaleMode = scaleMode,
        )
        val baseWDp = with(density) { baseW.toDp() }
        val baseHDp = with(density) { baseH.toDp() }

        LaunchedEffect(containerWPx, containerHPx, baseW, baseH) {
            if (zoomScale > 1.01f) {
                val (clampedX, clampedY) = FullscreenPlayerMath.clampPanOffset(
                    panX = panX,
                    panY = panY,
                    containerWidth = containerWPx,
                    containerHeight = containerHPx,
                    baseWidth = baseW,
                    baseHeight = baseH,
                    zoomScale = zoomScale,
                )
                panX = clampedX
                panY = clampedY
            }
        }

        val edgeDeadZonePx = with(density) { 24.dp.toPx() }
        val touchSlopPx = viewConfiguration.touchSlop

        // Video Surface + Touch Gesture Layer (Tap, Double-Tap Seek, Vertical Swipe Brightness/Volume, Pinch Zoom & Pan)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(containerWPx, containerHPx, baseW, baseH, skipStepSeconds) {
                    detectTapGestures(
                        onTap = {
                            if (showSpeedStrip) {
                                showSpeedStrip = false
                            } else {
                                controlsVisible = !controlsVisible
                                if (controlsVisible) interactionTick += 1L
                            }
                        },
                        onDoubleTap = { offset ->
                            val dir = FullscreenPlayerMath.resolveDoubleTapDirection(offset.x, containerWPx)
                            seekByDelta(dir * currentSkipStep * 1000L, showBurst = true)
                        },
                    )
                }
                .pointerInput(containerWPx, containerHPx, edgeDeadZonePx, touchSlopPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val zone = FullscreenGestureMath.resolveSwipeZone(
                            startX = down.position.x,
                            containerWidth = containerWPx,
                            edgeDeadZonePx = edgeDeadZonePx,
                            zoomScale = currentZoomScale,
                            overlaysOpen = currentOverlaysOpen,
                        )
                        if (zone == SwipeControlKind.NONE) return@awaitEachGesture

                        var totalDx = 0f
                        var totalDy = 0f
                        var lastY = down.position.y
                        var locked = false
                        var workingLevel = 0.5f
                        var boundaryLatch = 0

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount == 0) {
                                break
                            }
                            if (pressedCount > 1 || currentZoomScale > 1.01f || currentOverlaysOpen) {
                                // Yield immediately to pinch-to-zoom or open overlay sheets
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break

                            val dx = change.position.x - change.previousPosition.x
                            val dy = change.position.y - lastY
                            lastY = change.position.y
                            totalDx += dx
                            totalDy += dy

                            if (!locked) {
                                if (FullscreenGestureMath.isHorizontalDragAborted(totalDx, totalDy, touchSlopPx)) {
                                    break
                                }
                                if (FullscreenGestureMath.isVerticalDragLocked(totalDx, totalDy, touchSlopPx)) {
                                    locked = true
                                    isSwipeDragging = true
                                    activeSwipeKind = zone
                                    swipeHudVisible = true
                                    swipeHudTick += 1L
                                    workingLevel = if (zone == SwipeControlKind.BRIGHTNESS) {
                                        readCurrentBrightness()
                                    } else {
                                        readCurrentVolumeNormalized()
                                    }
                                    val updated = FullscreenGestureMath.applyVerticalDelta(
                                        currentNormalized = workingLevel,
                                        deltaYPx = totalDy,
                                        containerHeightPx = containerHPx,
                                    )
                                    val (shouldPulse, nextLatch) = FullscreenGestureMath.evaluateBoundaryHaptic(
                                        previousNormalized = workingLevel,
                                        nextNormalized = updated,
                                        previousLatch = boundaryLatch,
                                    )
                                    boundaryLatch = nextLatch
                                    workingLevel = updated
                                    if (zone == SwipeControlKind.BRIGHTNESS) {
                                        brightnessNormalized = updated
                                        applyWindowBrightness(updated)
                                    } else {
                                        volumeNormalized = updated
                                        applySystemMediaVolume(updated)
                                    }
                                    if (shouldPulse) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    change.consume()
                                }
                            } else {
                                val updated = FullscreenGestureMath.applyVerticalDelta(
                                    currentNormalized = workingLevel,
                                    deltaYPx = dy,
                                    containerHeightPx = containerHPx,
                                )
                                val (shouldPulse, nextLatch) = FullscreenGestureMath.evaluateBoundaryHaptic(
                                    previousNormalized = workingLevel,
                                    nextNormalized = updated,
                                    previousLatch = boundaryLatch,
                                )
                                boundaryLatch = nextLatch
                                workingLevel = updated
                                if (zone == SwipeControlKind.BRIGHTNESS) {
                                    brightnessNormalized = updated
                                    applyWindowBrightness(updated)
                                } else {
                                    volumeNormalized = updated
                                    applySystemMediaVolume(updated)
                                }
                                if (shouldPulse) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                swipeHudTick += 1L
                                change.consume()
                            }
                        }

                        if (locked) {
                            isSwipeDragging = false
                            swipeHudTick += 1L
                        }
                    }
                }
                .pointerInput(containerWPx, containerHPx, baseW, baseH) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextZoom = FullscreenPlayerMath.clampZoom(zoomScale * zoom)
                        if (nextZoom > 1.01f || zoom != 1f) {
                            val (clampedX, clampedY) = FullscreenPlayerMath.clampPanOffset(
                                panX = panX + pan.x,
                                panY = panY + pan.y,
                                containerWidth = containerWPx,
                                containerHeight = containerHPx,
                                baseWidth = baseW,
                                baseHeight = baseH,
                                zoomScale = nextZoom,
                            )
                            zoomScale = nextZoom
                            panX = if (nextZoom <= 1.01f) 0f else clampedX
                            panY = if (nextZoom <= 1.01f) 0f else clampedY
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = false
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                playerHolder.attachSurfaceTexture(st)
                                val mp = playerHolder.player
                                if (mp != null && playerHolder.pendingAutoStart) {
                                    startPlayback(mp)
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                val mp = playerHolder.player
                                if (mp != null && playerHolder.isStarted) {
                                    pausePlayback(mp)
                                    playerHolder.pendingAutoStart = true
                                }
                                playerHolder.releaseSurface()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                update = { textureView ->
                    textureView.keepScreenOn = isPlaying
                },
                onRelease = { viewRef ->
                    viewRef.keepScreenOn = false
                    viewRef.surfaceTextureListener = null
                    playerHolder.releaseSurface()
                },
                modifier = Modifier
                    .requiredSize(baseWDp, baseHDp)
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panX
                        translationY = panY
                    },
            )
        }

        // Loading Spinner
        if (!isPrepared && playbackError == null) {
            CircularProgressIndicator(
                color = palette.activeAccentTint,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp),
            )
        }

        // Playback Error State
        playbackError?.let { msg ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.glassSurface,
                border = BorderStroke(1.dp, palette.glassBorder),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.contentPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
        }

        // Double-Tap Seek Burst Indicator (Left / Right)
        AnimatedVisibility(
            visible = burstDirection != 0 && burstSeconds > 0,
            enter = fadeIn() + scaleIn(spring()),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(if (burstDirection < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 42.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = palette.glassSurface,
                border = BorderStroke(1.dp, palette.glassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.testTag("fullscreen_seek_burst"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = if (burstDirection < 0) PurrMoIcons.ReplayIcon else PurrMoIcons.ForwardIcon,
                        contentDescription = null,
                        tint = palette.contentPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                    Text(
                        text = if (burstDirection < 0) "-${burstSeconds}s" else "+${burstSeconds}s",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = palette.contentPrimary,
                    )
                }
            }
        }

        // Vertical Glowing Brightness HUD Pill (appears on RIGHT side, opposite left thumb)
        FullscreenSwipeHudPill(
            kind = SwipeControlKind.BRIGHTNESS,
            normalizedLevel = brightnessNormalized,
            visible = swipeHudVisible && activeSwipeKind == SwipeControlKind.BRIGHTNESS && !showTrackPicker && !showSpeedStrip,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(end = 22.dp),
        )

        // Vertical Glowing Volume HUD Pill (appears on LEFT side, opposite right thumb)
        FullscreenSwipeHudPill(
            kind = SwipeControlKind.VOLUME,
            normalizedLevel = volumeNormalized,
            visible = swipeHudVisible && activeSwipeKind == SwipeControlKind.VOLUME && !showTrackPicker && !showSpeedStrip,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .safeDrawingPadding()
                .padding(start = 22.dp),
        )

        // Soft Subtitle Overlay Pill
        AnimatedVisibility(
            visible = !activeSubtitleText.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    bottom = if (controlsVisible) 136.dp else 28.dp,
                ),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.subtitleBg,
                border = if (!palette.isDark) BorderStroke(1.dp, palette.glassBorder) else null,
                modifier = Modifier.testTag("fullscreen_subtitle_pill"),
            ) {
                Text(
                    text = activeSubtitleText.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = palette.subtitleText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        // Auto-Hiding Immersive Controls Overlay
        AnimatedVisibility(
            visible = controlsVisible && !showTrackPicker,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim gradient
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(palette.topScrim, Color.Transparent),
                            ),
                        ),
                )
                // Bottom scrim gradient
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, palette.bottomScrim),
                            ),
                        ),
                )

                // Top Bar: Back, Title/Badge, Audio & Subtitles, Landscape Lock
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .safeDrawingPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = { exitFullscreen() },
                        modifier = Modifier
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_exit_fullscreen),
                            tint = palette.contentPrimary,
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = request.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${request.badgeLabel} · ${request.resolutionLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.contentSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isTrimmedPreview) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.fullscreen_trim_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Audio & Subtitle Picker Button
                    val tracksActive = selectedSubtitleId != null
                    Surface(
                        onClick = {
                            bumpInteraction()
                            showTrackPicker = true
                        },
                        shape = CircleShape,
                        color = if (tracksActive) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                        } else {
                            palette.glassSurfaceSubtle
                        },
                        border = if (!tracksActive && !palette.isDark) {
                            BorderStroke(1.dp, palette.glassBorder)
                        } else {
                            null
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .focusRequester(tracksButtonFocusRequester)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_tracks_button"),
                    ) {
                        val tracksTint = if (tracksActive) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            palette.contentPrimary
                        }
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = if (tracksActive) {
                                    PurrMoIcons.Subtitles
                                } else {
                                    PurrMoIcons.SubtitlesOff
                                },
                                contentDescription = stringResource(R.string.cd_open_tracks),
                                tint = tracksTint,
                                modifier = Modifier.size(18.dp),
                            )
                            if (trackBadgeCount > 0) {
                                Text(
                                    text = "$trackBadgeCount",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = tracksTint,
                                )
                            }
                        }
                    }

                    // One-Tap Portrait ↔ Landscape Rotation Toggle (no Activity restart!)
                    val isCurrentlyLandscape = containerWPx > containerHPx
                    IconButton(
                        onClick = {
                            toggleFullscreenOrientation(hostActivity, isCurrentlyLandscape)
                            bumpInteraction()
                        },
                        modifier = Modifier
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_rotate_lock_button"),
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.ScreenRotation,
                            contentDescription = stringResource(
                                if (isCurrentlyLandscape) {
                                    R.string.fullscreen_rotate_to_portrait
                                } else {
                                    R.string.fullscreen_rotate_to_landscape
                                },
                            ),
                            tint = if (isCurrentlyLandscape) {
                                palette.activeAccentTint
                            } else {
                                palette.contentPrimary
                            },
                        )
                    }
                }

                // Center Transport Controls: -Step, Play/Pause, +Step
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Surface(
                        onClick = { seekByDelta(-skipStepSeconds * 1000L, showBurst = true) },
                        shape = CircleShape,
                        color = palette.glassSurface,
                        border = BorderStroke(1.dp, palette.glassBorder),
                        shadowElevation = if (palette.isDark) 0.dp else 4.dp,
                        modifier = Modifier
                            .size(58.dp)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_rewind_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = PurrMoIcons.ReplayIcon,
                                contentDescription = stringResource(R.string.cd_skip_backward, skipStepSeconds),
                                tint = palette.contentPrimary,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "$skipStepSeconds",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    lineHeight = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.contentPrimary,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }

                    Surface(
                        onClick = { togglePlayPause() },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.94f),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .size(72.dp)
                            .focusRequester(playPauseFocusRequester)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_play_pause_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) PurrMoIcons.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }

                    Surface(
                        onClick = { seekByDelta(skipStepSeconds * 1000L, showBurst = true) },
                        shape = CircleShape,
                        color = palette.glassSurface,
                        border = BorderStroke(1.dp, palette.glassBorder),
                        shadowElevation = if (palette.isDark) 0.dp else 4.dp,
                        modifier = Modifier
                            .size(58.dp)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_forward_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = PurrMoIcons.ForwardIcon,
                                contentDescription = stringResource(R.string.cd_skip_forward, skipStepSeconds),
                                tint = palette.contentPrimary,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "$skipStepSeconds",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    lineHeight = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.contentPrimary,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }

                // Bottom Control Dock: Speed strip, Seek Slider, Timecodes & Quick Actions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .safeDrawingPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Optional Zoom Reset Pill when pinched in
                    AnimatedVisibility(visible = zoomScale > 1.05f) {
                        Surface(
                            onClick = {
                                zoomScale = 1f
                                panX = 0f
                                panY = 0f
                                bumpInteraction()
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .purrFocusRing(CircleShape)
                                .handHoverCursor()
                                .testTag("fullscreen_zoom_reset_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.fullscreen_zoom_reset_label, zoomScale),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Expandable Playback Speed Strip (0.25x .. 2x)
                    AnimatedVisibility(visible = showSpeedStrip) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.glassSurfaceStrong,
                            border = BorderStroke(1.dp, palette.glassBorder),
                            shadowElevation = if (palette.isDark) 0.dp else 6.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("fullscreen_speed_strip"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FullscreenPlayerMath.SPEED_OPTIONS.forEach { option ->
                                    val selected = kotlin.math.abs(option - playbackSpeed) < 0.02f
                                    Surface(
                                        onClick = {
                                            playbackSpeed = option
                                            showSpeedStrip = false
                                            bumpInteraction()
                                        },
                                        shape = CircleShape,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            palette.chipUnselected
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .purrFocusRing(CircleShape)
                                            .handHoverCursor()
                                            .testTag("fullscreen_speed_option_${option}"),
                                    ) {
                                        Text(
                                            text = FullscreenPlayerMath.formatSpeedLabel(option),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                palette.contentPrimary
                                            },
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Timecode + Seek Bar (shows 0:00..clipLength when trimmed)
                    val activeAbsolutePos = if (isScrubbing) scrubTargetMs else positionMs
                    val displayPosMs = FullscreenPlayerMath.toTrimRelativeMs(activeAbsolutePos, trimWindow)
                    val displayDurationMs = if (trimWindow.isTrimmed) {
                        trimWindow.durationMs
                    } else {
                        durationMs
                    }
                    val maxSlider = displayDurationMs.coerceAtLeast(1L).toFloat()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = FullscreenPlayerMath.formatTimecode(displayPosMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.contentPrimary,
                            maxLines = 1,
                        )
                        Slider(
                            value = displayPosMs.toFloat().coerceIn(0f, maxSlider),
                            onValueChange = { value ->
                                isScrubbing = true
                                scrubTargetMs = FullscreenPlayerMath.toAbsoluteFromTrimRelativeMs(
                                    relativePosMs = value.toLong(),
                                    window = trimWindow,
                                )
                                bumpInteraction()
                            },
                            onValueChangeFinished = {
                                val target = scrubTargetMs
                                isScrubbing = false
                                playerHolder.player?.let { seekAbsolute(it, target) }
                                bumpInteraction()
                            },
                            valueRange = 0f..maxSlider,
                            colors = SliderDefaults.colors(
                                thumbColor = if (palette.isDark) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = palette.trackInactive,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .purrFocusRing(RoundedCornerShape(16.dp), scaleOnFocus = false)
                                .onFocusChanged { state ->
                                    isSeekSliderFocused = state.isFocused || state.hasFocus
                                }
                                .testTag("fullscreen_seek_slider"),
                        )
                        Text(
                            text = FullscreenPlayerMath.formatTimecode(displayDurationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.contentSecondary,
                            maxLines = 1,
                        )
                    }

                    // Bottom Action Strip: Mute, Speed, Skip Step, Fit/Fill, Exit
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            IconButton(
                                onClick = {
                                    isMuted = !isMuted
                                    bumpInteraction()
                                },
                                modifier = Modifier
                                    .purrFocusRing(CircleShape)
                                    .handHoverCursor()
                                    .testTag("fullscreen_mute_button"),
                            ) {
                                Icon(
                                    imageVector = if (isMuted) PurrMoIcons.VolumeOff else PurrMoIcons.VolumeUp,
                                    contentDescription = stringResource(R.string.cd_toggle_mute),
                                    tint = palette.contentPrimary,
                                )
                            }

                            // Playback Speed Toggle Pill
                            val speedActive = showSpeedStrip || kotlin.math.abs(playbackSpeed - 1f) > 0.02f
                            Surface(
                                onClick = {
                                    showSpeedStrip = !showSpeedStrip
                                    bumpInteraction()
                                },
                                shape = CircleShape,
                                color = if (speedActive) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                                } else {
                                    palette.glassSurfaceSubtle
                                },
                                border = if (!speedActive && !palette.isDark) {
                                    BorderStroke(1.dp, palette.glassBorder)
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .focusRequester(speedButtonFocusRequester)
                                    .purrFocusRing(CircleShape)
                                    .handHoverCursor()
                                    .testTag("fullscreen_speed_button"),
                            ) {
                                Text(
                                    text = FullscreenPlayerMath.formatSpeedLabel(playbackSpeed),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (speedActive) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        palette.contentPrimary
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }

                            // Skip Step Toggle (5s / 10s)
                            Surface(
                                onClick = {
                                    skipStepSeconds = FullscreenPlayerMath.toggleSkipStepSeconds(skipStepSeconds)
                                    bumpInteraction()
                                },
                                shape = CircleShape,
                                color = palette.glassSurfaceSubtle,
                                border = if (!palette.isDark) BorderStroke(1.dp, palette.glassBorder) else null,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .purrFocusRing(CircleShape)
                                    .handHoverCursor()
                                    .testTag("fullscreen_skip_step_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.fullscreen_skip_step_badge, skipStepSeconds),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.contentPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }

                            // Fit / Fill Toggle
                            Surface(
                                onClick = {
                                    scaleMode = if (scaleMode == VideoScaleMode.FIT) {
                                        VideoScaleMode.FILL
                                    } else {
                                        VideoScaleMode.FIT
                                    }
                                    zoomScale = 1f
                                    panX = 0f
                                    panY = 0f
                                    bumpInteraction()
                                },
                                shape = CircleShape,
                                color = palette.glassSurfaceSubtle,
                                border = if (!palette.isDark) BorderStroke(1.dp, palette.glassBorder) else null,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .purrFocusRing(CircleShape)
                                    .handHoverCursor()
                                    .testTag("fullscreen_fit_fill_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.FitScreen,
                                        contentDescription = stringResource(R.string.cd_toggle_fit_fill),
                                        tint = palette.contentPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            if (scaleMode == VideoScaleMode.FIT) {
                                                R.string.fullscreen_scale_fit
                                            } else {
                                                R.string.fullscreen_scale_fill
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.contentPrimary,
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = { exitFullscreen() },
                            modifier = Modifier
                                .purrFocusRing(CircleShape)
                                .handHoverCursor()
                                .testTag("fullscreen_exit_button"),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.FullscreenExit,
                                contentDescription = stringResource(R.string.cd_exit_fullscreen),
                                tint = palette.contentPrimary,
                            )
                        }
                    }
                }
            }
        }

        // Audio & Subtitle Picker Panel
        if (showTrackPicker) {
            FullscreenTrackPickerPanel(
                audioTracks = audioTrackOptions,
                selectedAudioTrackIndex = selectedAudioTrackIndex,
                subtitleTracks = subtitleTrackOptions,
                selectedSubtitleId = selectedSubtitleId,
                isLoadingSubtitles = isLoadingSubtitles,
                onSelectAudio = { track ->
                    selectedAudioTrackIndex = track.mediaPlayerTrackIndex
                    playerHolder.player?.let { mp ->
                        if (playerHolder.isPrepared && !playerHolder.isReleased) {
                            runCatching { mp.selectTrack(track.mediaPlayerTrackIndex) }
                        }
                    }
                    closePickerWhenSubtitlesLoaded = false
                    showTrackPicker = false
                    bumpInteraction()
                },
                onSelectSubtitle = { track ->
                    nativeTimedText = null
                    if (track == null) {
                        selectedSubtitleId = null
                        loadedSubtitleWindows = emptyList()
                        closePickerWhenSubtitlesLoaded = false
                        showTrackPicker = false
                        bumpInteraction()
                    } else if (track.isContainerParsed) {
                        if (track.id == selectedSubtitleId) {
                            closePickerWhenSubtitlesLoaded = false
                            showTrackPicker = false
                        } else {
                            selectedSubtitleId = track.id
                            closePickerWhenSubtitlesLoaded = true
                        }
                        bumpInteraction()
                    } else {
                        selectedSubtitleId = track.id
                        loadedSubtitleWindows = emptyList()
                        playerHolder.player?.let { mp ->
                            if (playerHolder.isPrepared && !playerHolder.isReleased) {
                                runCatching { mp.selectTrack(track.mediaPlayerTrackIndex) }
                            }
                        }
                        closePickerWhenSubtitlesLoaded = false
                        showTrackPicker = false
                        bumpInteraction()
                    }
                },
                onDismiss = {
                    closePickerWhenSubtitlesLoaded = false
                    showTrackPicker = false
                },
            )
        }
    }

    // Lazily load selected container subtitle track cues off the main thread (zero-copy!)
    LaunchedEffect(selectedSubtitleId, containerMeta, durationMs) {
        val id = selectedSubtitleId ?: run {
            loadedSubtitleWindows = emptyList()
            isLoadingSubtitles = false
            return@LaunchedEffect
        }
        val option = subtitleTrackOptions.firstOrNull { it.id == id }
        val meta = containerMeta
        if (option == null || !option.isContainerParsed || meta == null) {
            isLoadingSubtitles = false
            return@LaunchedEffect
        }
        val targetTrack = meta.textSubtitleTracks.firstOrNull {
            it.containerTrackId == option.containerTrackId
        } ?: return@LaunchedEffect

        isLoadingSubtitles = true
        val windows = withContext(Dispatchers.IO) {
            val singleMeta = meta.copy(textSubtitleTracks = listOf(targetTrack))
            val endUs = (durationMs.coerceAtLeast(60_000L) + 5_000L) * 1000L
            val cueMap = MediaExportHelper.extractContainerSubtitleCues(
                context = context,
                uri = request.videoUri,
                metadata = singleMeta,
                windowStartUs = 0L,
                windowEndUs = endUs,
            )
            FullscreenPlayerMath.buildSubtitleWindows(cueMap[option.containerTrackId].orEmpty())
        }
        if (selectedSubtitleId == id) {
            loadedSubtitleWindows = windows
            if (closePickerWhenSubtitlesLoaded) {
                showTrackPicker = false
                closePickerWhenSubtitlesLoaded = false
                bumpInteraction()
            }
        }
        isLoadingSubtitles = false
    }
}

private class FullscreenPlayerHolder {
    var player: MediaPlayer? = null
    var surface: Surface? = null
    var isPrepared: Boolean = false
    var isStarted: Boolean = false
    var pendingAutoStart: Boolean = false
    var isReleased: Boolean = false
    var appliedSpeed: Float = 1.0f

    fun attachPlayer(newPlayer: MediaPlayer) {
        player = newPlayer
        isPrepared = false
        isStarted = false
        pendingAutoStart = false
        isReleased = false
        appliedSpeed = 1.0f
    }

    fun detachAndReleasePlayer(target: MediaPlayer) {
        if (player === target) {
            player = null
            isPrepared = false
            isStarted = false
            pendingAutoStart = false
            isReleased = true
        }
        runCatching { target.setOnPreparedListener(null) }
        runCatching { target.setOnSeekCompleteListener(null) }
        runCatching { target.setOnCompletionListener(null) }
        runCatching { target.setOnErrorListener(null) }
        runCatching { target.setOnVideoSizeChangedListener(null) }
        runCatching { target.setOnTimedTextListener(null) }
        runCatching { target.setSurface(null) }
        runCatching { target.release() }
    }

    fun attachSurfaceTexture(st: SurfaceTexture) {
        releaseSurface()
        val s = Surface(st)
        surface = s
        val mp = player
        if (mp != null && !isReleased) {
            runCatching { mp.setSurface(s) }
        }
    }

    fun releaseSurface() {
        val mp = player
        if (mp != null && !isReleased) {
            runCatching { mp.setSurface(null) }
        }
        runCatching { surface?.release() }
        surface = null
    }
}
