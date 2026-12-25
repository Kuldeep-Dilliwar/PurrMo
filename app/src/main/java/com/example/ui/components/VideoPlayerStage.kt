package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.engine.TrimPlaybackController
import com.example.ui.input.StudioShortcutResolver
import kotlinx.coroutines.delay

/**
 * Zero-dependency native [MediaPlayer] + [TextureView] video stage supporting seek-gated trimmed
 * loop bounds, live handle scrubbing, live slow-motion speed preview, dynamic aspect-ratio
 * fitting, instant tap-to-play/pause, and lifecycle-aware auto-pause on screen-off so hardware
 * video decoders are freed immediately for background slow-motion rendering.
 */
@Composable
fun VideoPlayerStage(
    videoUri: Uri,
    badgeLabel: String,
    resolutionLabel: String,
    trimStartMs: Long = 0L,
    trimEndMs: Long = Long.MAX_VALUE,
    trimCommitVersion: Long = 0L,
    scrubPreviewMs: Long? = null,
    playbackSpeed: Float = 1.0f,
    muteAudio: Boolean = false,
    suspendHardwareDecoder: Boolean = false,
    posterBitmap: Bitmap? = null,
    suspendedBadgeText: String? = null,
    onRequestResumeFromSuspended: (() -> Unit)? = null,
    onAbsolutePositionChanged: ((Long) -> Unit)? = null,
    resumePositionMs: Long? = null,
    onResumePositionConsumed: (() -> Unit)? = null,
    onEnterFullscreen: ((Long) -> Unit)? = null,
    externalCommand: VideoStageCommandEvent? = null,
    minStageHeight: Dp = 180.dp,
    maxStageHeight: Dp = 380.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isPlaying by remember { mutableStateOf(false) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var resumeAfterForeground by remember { mutableStateOf(false) }
    var absolutePosMs by remember(videoUri) { mutableLongStateOf(trimStartMs.coerceAtLeast(0L)) }
    var totalDurationMs by remember(videoUri) { mutableLongStateOf(0L) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(4f / 3f) }

    val currentTrimStart by rememberUpdatedState(trimStartMs)
    val currentTrimEnd by rememberUpdatedState(trimEndMs)
    val currentScrubPreviewMs by rememberUpdatedState(scrubPreviewMs)
    val currentSpeed by rememberUpdatedState(playbackSpeed)
    val currentMute by rememberUpdatedState(muteAudio)
    val latestOnAbsolutePos by rememberUpdatedState(onAbsolutePositionChanged)
    val currentResumePositionMs by rememberUpdatedState(resumePositionMs)
    val latestOnResumeConsumed by rememberUpdatedState(onResumePositionConsumed)

    val playerHolder = remember { MediaPlayerHolder() }
    val seekGate = remember(videoUri) { TrimPlaybackController.SeekGate() }

    fun applyVolumeOnly(mp: MediaPlayer) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val vol = if (currentMute) 0f else 1f
        runCatching { mp.setVolume(vol, vol) }
    }

    /**
     * Applies [PlaybackParams.setSpeed] ONLY while [MediaPlayer] is actively started.
     * Avoids querying native `mp.isPlaying`, which triggers Android NuPlayer's
     * `internal/external state mismatch corrected` during async start/seek/EOS transitions.
     */
    fun applyPlaybackSpeedIfStarted(mp: MediaPlayer) {
        if (!playerHolder.isPrepared || playerHolder.isReleased || !playerHolder.isStarted) return

        val targetSpeed = currentSpeed.coerceIn(0.125f, 2.0f)
        if (kotlin.math.abs(playerHolder.appliedSpeed - targetSpeed) < 0.005f) return

        val candidates = if (targetSpeed < 0.25f) {
            floatArrayOf(targetSpeed, 0.25f, 0.5f, 1.0f)
        } else if (targetSpeed < 0.5f) {
            floatArrayOf(targetSpeed, 0.5f, 1.0f)
        } else {
            floatArrayOf(targetSpeed, 1.0f)
        }
        for (speed in candidates) {
            val applied = runCatching {
                val params = try {
                    mp.playbackParams
                } catch (_: Throwable) {
                    PlaybackParams()
                }
                params.speed = speed
                mp.playbackParams = params
                playerHolder.appliedSpeed = speed
                true
            }.getOrDefault(false)
            if (applied) break
        }
    }

    fun seekSafely(mp: MediaPlayer, positionMs: Long) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val clamped = positionMs.coerceAtLeast(0L)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(clamped, MediaPlayer.SEEK_CLOSEST)
            } else {
                mp.seekTo(clamped.toInt())
            }
        }
    }

    fun updateLoopingFlag(mp: MediaPlayer, durationMs: Long, startMs: Long, endMs: Long) {
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val coversFullClip = startMs <= 0L && (
            endMs == Long.MAX_VALUE || (durationMs > 0L && endMs >= durationMs - 60L)
            )
        runCatching { mp.isLooping = coversFullClip }
    }

    fun startPlaybackIfReady(mp: MediaPlayer) {
        if (playerHolder.player !== mp || !playerHolder.isPrepared || playerHolder.isReleased) return
        if (playerHolder.isStarted) return
        if (playerHolder.surface?.isValid != true) {
            playerHolder.pendingAutoStart = true
            return
        }
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            resumeAfterForeground = true
            isPlaying = false
            return
        }
        playerHolder.pendingAutoStart = false
        runCatching {
            applyVolumeOnly(mp)
            mp.start()
            playerHolder.isStarted = true
            isPlaying = true
            applyPlaybackSpeedIfStarted(mp)
        }.onFailure {
            playerHolder.isStarted = false
            isPlaying = false
        }
    }

    fun pausePlayback(mp: MediaPlayer) {
        if (playerHolder.player !== mp || !playerHolder.isPrepared || playerHolder.isReleased) return
        playerHolder.pendingAutoStart = false
        if (!playerHolder.isStarted) {
            isPlaying = false
            return
        }
        playerHolder.isStarted = false
        isPlaying = false
        val pausedPos = runCatching { mp.currentPosition.toLong() }.getOrNull()
        if (pausedPos != null && pausedPos >= 0L) {
            latestOnAbsolutePos?.invoke(pausedPos)
        }
        runCatching { mp.pause() }
    }

    fun togglePlayPause() {
        if (suspendHardwareDecoder) {
            onRequestResumeFromSuspended?.invoke()
            return
        }
        val mp = playerHolder.player ?: return
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        if (playerHolder.isStarted) {
            seekGate.cancelPendingResume()
            pausePlayback(mp)
        } else {
            val effectiveStart = currentTrimStart.coerceAtLeast(0L)
            val effectiveEnd = currentTrimEnd
            val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(absolutePosMs)
            val outsideWindow = pos < effectiveStart ||
                TrimPlaybackController.shouldLoopToStart(
                    absolutePosMs = pos,
                    trimStartMs = effectiveStart,
                    trimEndMs = effectiveEnd,
                    isSeekInFlight = false,
                )
            if (outsideWindow) {
                val now = SystemClock.elapsedRealtime()
                seekGate.requestSeek(
                    targetMs = effectiveStart,
                    nowMs = now,
                    resumeOnComplete = true,
                    forceImmediate = true,
                )
                absolutePosMs = effectiveStart
                latestOnAbsolutePos?.invoke(effectiveStart)
                seekSafely(mp, effectiveStart)
            } else {
                startPlaybackIfReady(mp)
            }
        }
    }

    fun seekRelativeBy(deltaMs: Long) {
        if (suspendHardwareDecoder) return
        val mp = playerHolder.player ?: return
        if (!playerHolder.isPrepared || playerHolder.isReleased) return
        val effectiveStart = currentTrimStart.coerceAtLeast(0L)
        val rawEnd = if (currentTrimEnd == Long.MAX_VALUE) totalDurationMs else currentTrimEnd
        val effectiveEnd = rawEnd.coerceAtLeast(effectiveStart)
        val currentPos = runCatching { mp.currentPosition.toLong() }.getOrDefault(absolutePosMs)
        val targetPos = (currentPos + deltaMs).coerceIn(effectiveStart, effectiveEnd)
        val wasStarted = playerHolder.isStarted
        seekGate.requestSeek(
            targetMs = targetPos,
            nowMs = SystemClock.elapsedRealtime(),
            resumeOnComplete = wasStarted,
            forceImmediate = true,
        )
        absolutePosMs = targetPos
        latestOnAbsolutePos?.invoke(targetPos)
        seekSafely(mp, targetPos)
    }

    // Handle external keyboard & mouse-wheel commands (Space/K play/pause, Left/Right step)
    LaunchedEffect(externalCommand?.id) {
        val cmd = externalCommand?.command ?: return@LaunchedEffect
        when (cmd) {
            VideoStageCommand.TogglePlayPause -> togglePlayPause()
            is VideoStageCommand.SeekRelative -> seekRelativeBy(cmd.deltaMs)
        }
    }

    // Prepare a fresh MediaPlayer whenever the source URI changes — or immediately release
    // the hardware video decoder whenever suspendHardwareDecoder is true for peak render speed.
    DisposableEffect(videoUri, context, suspendHardwareDecoder) {
        if (suspendHardwareDecoder) {
            isPrepared = false
            isPlaying = false
            seekGate.reset()
            return@DisposableEffect onDispose { }
        }
        isPrepared = false
        isPlaying = false
        seekGate.reset()
        val mp = MediaPlayer()
        playerHolder.attachPlayer(mp)

        runCatching {
            mp.setDataSource(context, videoUri)
            playerHolder.surface?.let { surface ->
                if (surface.isValid) mp.setSurface(surface)
            }
            mp.setOnVideoSizeChangedListener { sizePlayer, width, height ->
                if (playerHolder.player !== sizePlayer || playerHolder.isReleased) return@setOnVideoSizeChangedListener
                if (width > 0 && height > 0) {
                    val ratio = width.toFloat() / height.toFloat()
                    if (ratio.isFinite() && ratio in 0.2f..5.0f) {
                        videoAspectRatio = ratio
                    }
                }
            }
            mp.setOnSeekCompleteListener { seekPlayer ->
                if (playerHolder.player !== seekPlayer || !playerHolder.isPrepared || playerHolder.isReleased) {
                    return@setOnSeekCompleteListener
                }
                val now = SystemClock.elapsedRealtime()
                val (nextQueuedMs, shouldResume) = seekGate.onSeekComplete(now)
                if (nextQueuedMs != null) {
                    seekSafely(seekPlayer, nextQueuedMs)
                    absolutePosMs = nextQueuedMs
                    latestOnAbsolutePos?.invoke(nextQueuedMs)
                } else if (shouldResume && currentScrubPreviewMs == null) {
                    updateLoopingFlag(seekPlayer, totalDurationMs, currentTrimStart, currentTrimEnd)
                    startPlaybackIfReady(seekPlayer)
                }
            }
            mp.setOnPreparedListener { preparedPlayer ->
                if (playerHolder.player !== preparedPlayer || playerHolder.isReleased) return@setOnPreparedListener
                playerHolder.isPrepared = true
                playerHolder.isStarted = false
                playerHolder.appliedSpeed = 1.0f
                seekGate.reset()
                isPrepared = true
                val dur = runCatching { preparedPlayer.duration.toLong() }.getOrDefault(0L)
                if (dur > 0L) totalDurationMs = dur
                val startTarget = currentTrimStart.coerceAtLeast(0L)
                updateLoopingFlag(preparedPlayer, dur, startTarget, currentTrimEnd)
                applyVolumeOnly(preparedPlayer)
                val scrubPreviewSnapshot = currentScrubPreviewMs
                val resumeSnapshot = currentResumePositionMs
                if (scrubPreviewSnapshot != null) {
                    absolutePosMs = startTarget
                    latestOnAbsolutePos?.invoke(startTarget)
                    val scrubTarget = scrubPreviewSnapshot.coerceAtLeast(0L)
                    seekGate.requestSeek(
                        targetMs = scrubTarget,
                        nowMs = SystemClock.elapsedRealtime(),
                        resumeOnComplete = false,
                        forceImmediate = true,
                    )
                    seekSafely(preparedPlayer, scrubTarget)
                } else if (resumeSnapshot != null) {
                    val resumeTarget = if (dur > 0L) {
                        val rawEnd = if (currentTrimEnd == Long.MAX_VALUE) dur else currentTrimEnd
                        val effectiveEnd = if (rawEnd > startTarget) rawEnd else dur.coerceAtLeast(startTarget)
                        resumeSnapshot.coerceIn(startTarget, effectiveEnd)
                    } else {
                        resumeSnapshot.coerceAtLeast(startTarget)
                    }
                    absolutePosMs = resumeTarget
                    latestOnAbsolutePos?.invoke(resumeTarget)
                    latestOnResumeConsumed?.invoke()
                    if (resumeTarget > 0L) {
                        seekGate.requestSeek(
                            targetMs = resumeTarget,
                            nowMs = SystemClock.elapsedRealtime(),
                            resumeOnComplete = true,
                            forceImmediate = true,
                        )
                        seekSafely(preparedPlayer, resumeTarget)
                    } else {
                        startPlaybackIfReady(preparedPlayer)
                    }
                } else if (startTarget > 0L) {
                    absolutePosMs = startTarget
                    latestOnAbsolutePos?.invoke(startTarget)
                    seekGate.requestSeek(
                        targetMs = startTarget,
                        nowMs = SystemClock.elapsedRealtime(),
                        resumeOnComplete = true,
                        forceImmediate = true,
                    )
                    seekSafely(preparedPlayer, startTarget)
                } else {
                    absolutePosMs = startTarget
                    latestOnAbsolutePos?.invoke(startTarget)
                    startPlaybackIfReady(preparedPlayer)
                }
            }
            mp.setOnCompletionListener { completedPlayer ->
                if (playerHolder.player !== completedPlayer || !playerHolder.isPrepared || playerHolder.isReleased) {
                    return@setOnCompletionListener
                }
                playerHolder.isStarted = false
                val startTarget = currentTrimStart.coerceAtLeast(0L)
                seekGate.requestSeek(
                    targetMs = startTarget,
                    nowMs = SystemClock.elapsedRealtime(),
                    resumeOnComplete = currentScrubPreviewMs == null,
                    forceImmediate = true,
                )
                absolutePosMs = startTarget
                latestOnAbsolutePos?.invoke(startTarget)
                seekSafely(completedPlayer, startTarget)
            }
            mp.setOnErrorListener { errorPlayer, _, _ ->
                if (playerHolder.player === errorPlayer) {
                    playerHolder.isPrepared = false
                    playerHolder.isStarted = false
                    playerHolder.pendingAutoStart = false
                    seekGate.reset()
                    isPrepared = false
                    isPlaying = false
                }
                true
            }
            mp.prepareAsync()
        }

        onDispose {
            isPrepared = false
            isPlaying = false
            seekGate.reset()
            playerHolder.detachAndReleasePlayer(mp)
        }
    }

    // React to speed or audio mute changes immediately without waking a paused player
    LaunchedEffect(playbackSpeed, muteAudio, isPrepared) {
        val mp = playerHolder.player ?: return@LaunchedEffect
        if (isPrepared && playerHolder.isPrepared && !playerHolder.isReleased) {
            applyVolumeOnly(mp)
            applyPlaybackSpeedIfStarted(mp)
        }
    }

    // Keep native isLooping flag aligned whenever trim bounds change
    LaunchedEffect(trimStartMs, trimEndMs, isPrepared) {
        val mp = playerHolder.player ?: return@LaunchedEffect
        if (isPrepared && playerHolder.isPrepared && !playerHolder.isReleased) {
            updateLoopingFlag(mp, totalDurationMs, trimStartMs, trimEndMs)
        }
    }

    // Live frame scrubbing while dragging filmstrip handles (coalesced single-in-flight seeks)
    LaunchedEffect(scrubPreviewMs, isPrepared) {
        val targetMs = scrubPreviewMs ?: return@LaunchedEffect
        val mp = playerHolder.player ?: return@LaunchedEffect
        if (!isPrepared || !playerHolder.isPrepared || playerHolder.isReleased) return@LaunchedEffect
        seekGate.cancelPendingResume()
        if (playerHolder.isStarted) {
            pausePlayback(mp)
        }
        val clampedTarget = targetMs.coerceAtLeast(0L)
        absolutePosMs = clampedTarget
        latestOnAbsolutePos?.invoke(clampedTarget)
        val toSeek = seekGate.requestSeek(
            targetMs = clampedTarget,
            nowMs = SystemClock.elapsedRealtime(),
            resumeOnComplete = false,
            forceImmediate = false,
        )
        if (toSeek != null) {
            seekSafely(mp, toSeek)
        }
    }

    // Committed trim (handle release, Full Clip reset, or wheel Apply Trim):
    // Always jump straight to the new Start and resume looping strictly inside [trimStartMs, trimEndMs]
    LaunchedEffect(trimCommitVersion, isPrepared) {
        if (trimCommitVersion <= 0L) return@LaunchedEffect
        val mp = playerHolder.player ?: return@LaunchedEffect
        if (!isPrepared || !playerHolder.isPrepared || playerHolder.isReleased) return@LaunchedEffect
        if (currentScrubPreviewMs != null) return@LaunchedEffect

        val startTarget = currentTrimStart.coerceAtLeast(0L)
        updateLoopingFlag(mp, totalDurationMs, startTarget, currentTrimEnd)
        if (playerHolder.isStarted) {
            pausePlayback(mp)
        }
        seekGate.requestSeek(
            targetMs = startTarget,
            nowMs = SystemClock.elapsedRealtime(),
            resumeOnComplete = true,
            forceImmediate = true,
        )
        absolutePosMs = startTarget
        latestOnAbsolutePos?.invoke(startTarget)
        seekSafely(mp, startTarget)
    }

    // Lifecycle-aware auto-pause on screen-off / background so hardware decoders are freed
    DisposableEffect(lifecycleOwner) {
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            val mp = playerHolder.player ?: return@LifecycleEventObserver
            if (!playerHolder.isPrepared || playerHolder.isReleased) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val wasPlaying = playerHolder.isStarted || playerHolder.pendingAutoStart
                    resumeAfterForeground = wasPlaying
                    if (wasPlaying) {
                        pausePlayback(mp)
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (resumeAfterForeground) {
                        resumeAfterForeground = false
                        startPlaybackIfReady(mp)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        }
    }

    // Seek-gated live timecode polling + tight trim-end loop enforcement (never calls mp.isPlaying)
    LaunchedEffect(videoUri, isPrepared, suspendHardwareDecoder) {
        if (suspendHardwareDecoder) return@LaunchedEffect
        while (true) {
            val mp = playerHolder.player
            if (mp != null && isPrepared && playerHolder.isPrepared && !playerHolder.isReleased) {
                val now = SystemClock.elapsedRealtime()
                val seekInFlight = seekGate.isSeekInFlight(now)
                // OEM safety net: if OnSeekComplete was dropped past SEEK_TIMEOUT_MS, resume cleanly
                if (!seekInFlight && seekGate.pendingResumeAfterSeek && currentScrubPreviewMs == null) {
                    val (_, shouldResume) = seekGate.onSeekComplete(now)
                    if (shouldResume) {
                        updateLoopingFlag(mp, totalDurationMs, currentTrimStart, currentTrimEnd)
                        startPlaybackIfReady(mp)
                    }
                }
                if (playerHolder.isStarted && currentScrubPreviewMs == null && !seekInFlight) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(absolutePosMs)
                    val effectiveEnd = currentTrimEnd
                    val effectiveStart = currentTrimStart.coerceAtLeast(0L)
                    if (
                        TrimPlaybackController.shouldLoopToStart(
                            absolutePosMs = pos,
                            trimStartMs = effectiveStart,
                            trimEndMs = effectiveEnd,
                            isSeekInFlight = false,
                        )
                    ) {
                        seekGate.requestSeek(
                            targetMs = effectiveStart,
                            nowMs = now,
                            resumeOnComplete = false,
                            forceImmediate = true,
                        )
                        seekSafely(mp, effectiveStart)
                        absolutePosMs = effectiveStart
                        latestOnAbsolutePos?.invoke(effectiveStart)
                    } else {
                        val safePos = pos.coerceAtLeast(0L)
                        absolutePosMs = safePos
                        latestOnAbsolutePos?.invoke(safePos)
                    }
                }
            }
            delay(50L)
        }
    }

    val displayedTotalMs = remember(totalDurationMs, trimStartMs, trimEndMs) {
        TrimPlaybackController.computeDisplayedClipDurationMs(
            totalDurationMs = totalDurationMs,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
        )
    }
    val relativeDisplayPosMs = remember(absolutePosMs, trimStartMs, trimEndMs, totalDurationMs) {
        TrimPlaybackController.computeRelativeDisplayPosMs(
            absolutePosMs = absolutePosMs,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            totalDurationMs = totalDurationMs,
        )
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val stageWidthDp = maxWidth
        val resolvedStageHeightDp = StudioShortcutResolver.resolveBoundedVideoStageHeightDp(
            availableWidthDp = stageWidthDp.value,
            minHeightDp = minStageHeight.value,
            maxHeightDp = maxStageHeight.value,
            targetAspectRatio = 4f / 3f,
        ).dp
        val stageAspectRatio = (stageWidthDp.value / resolvedStageHeightDp.value.coerceAtLeast(1f))
            .coerceAtLeast(0.25f)

        val isTelevisionMode = LocalIsTelevisionMode.current
        val latestTogglePlayPause by androidx.compose.runtime.rememberUpdatedState(::togglePlayPause)

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(resolvedStageHeightDp)
                .clip(RoundedCornerShape(26.dp))
                .clipToBounds()
                .background(Color(0xFF1F1218))
                .handHoverCursor()
                .then(
                    if (isTelevisionMode) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures {
                                latestTogglePlayPause()
                            }
                        }
                    } else {
                        Modifier.clickable { togglePlayPause() }
                    },
                )
                .testTag("video_player_stage"),
        ) {
        // Fit-inside TextureView OR lightweight resting poster frame while hardware decoder is released
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (suspendHardwareDecoder) {
                if (posterBitmap != null && !posterBitmap.isRecycled) {
                    val posterImage = remember(posterBitmap) { posterBitmap.asImageBitmap() }
                    Image(
                        bitmap = posterImage,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x661F1218)),
                )
            } else {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surfaceTexture: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) {
                                    playerHolder.attachSurfaceTexture(surfaceTexture)
                                    val mp = playerHolder.player
                                    if (mp != null && playerHolder.pendingAutoStart) {
                                        startPlaybackIfReady(mp)
                                    }
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    surfaceTexture: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) = Unit

                                override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                                    val mp = playerHolder.player
                                    if (mp != null && playerHolder.isStarted) {
                                        pausePlayback(mp)
                                        playerHolder.pendingAutoStart = true
                                    }
                                    playerHolder.releaseSurface()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
                            }
                        }
                    },
                    onRelease = { view ->
                        view.surfaceTextureListener = null
                        playerHolder.releaseSurface()
                    },
                    modifier = Modifier.aspectRatio(
                        ratio = videoAspectRatio,
                        matchHeightConstraintsFirst = videoAspectRatio < stageAspectRatio,
                    ),
                )
            }
        }

        // Top metadata badges — strictly single-line & top-aligned so narrow widths or large
        // accessibility font scales never wrap vertically into the video or Pause button.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.TopStart,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.90f),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = Color(0xAA26141D),
            ) {
                Text(
                    text = resolutionLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFEEF4),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
        }

        // Center tactile play/pause indicator OR hardware-priority resting pill
        if (suspendHardwareDecoder) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp)
                    .testTag("preview_hardware_suspended_overlay"),
            ) {
                if (onRequestResumeFromSuspended != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(62.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                    if (!suspendedBadgeText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
                if (!suspendedBadgeText.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xCC26141D),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = suspendedBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFFEEF4),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        } else {
            AnimatedVisibility(
                visible = isPrepared && !isPlaying && scrubPreviewMs == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(62.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
            }
        }

        // Bottom live timecode + small pause/play pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0xAA26141D),
            ) {
                val durText = if (displayedTotalMs > 0L) formatDurationMs(displayedTotalMs) else "--"
                val timeLabel = if (scrubPreviewMs != null) {
                    formatDurationMs(scrubPreviewMs)
                } else {
                    "${formatDurationMs(relativeDisplayPosMs)} / $durText"
                }
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFEEF4),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PurrTooltipBox(
                    tooltipText = stringResource(R.string.tooltip_play_pause),
                    modifier = Modifier.wrapContentSize(),
                ) {
                    Surface(
                        onClick = { togglePlayPause() },
                        shape = CircleShape,
                        color = Color(0xCC26141D),
                        modifier = Modifier
                            .size(48.dp)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("player_play_pause_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) PurrMoIcons.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = Color(0xFFFFEEF4),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                if (onEnterFullscreen != null) {
                    PurrTooltipBox(
                        tooltipText = stringResource(R.string.tooltip_enter_fullscreen),
                        modifier = Modifier.wrapContentSize(),
                    ) {
                        Surface(
                            onClick = {
                                val mp = playerHolder.player
                                if (mp != null && playerHolder.isStarted) {
                                    pausePlayback(mp)
                                }
                                onEnterFullscreen(absolutePosMs.coerceAtLeast(0L))
                            },
                            shape = CircleShape,
                            color = Color(0xCC26141D),
                            modifier = Modifier
                                .size(48.dp)
                                .purrFocusRing(CircleShape)
                                .handHoverCursor()
                                .testTag("player_fullscreen_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = PurrMoIcons.Fullscreen,
                                    contentDescription = stringResource(R.string.cd_enter_fullscreen),
                                    tint = Color(0xFFFFEEF4),
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

private class MediaPlayerHolder {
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
        runCatching { target.setSurface(null) }
        runCatching { target.release() }
    }

    fun attachSurfaceTexture(surfaceTexture: SurfaceTexture) {
        releaseSurface()
        val newSurface = Surface(surfaceTexture)
        surface = newSurface
        val mp = player
        if (mp != null && !isReleased) {
            runCatching { mp.setSurface(newSurface) }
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
