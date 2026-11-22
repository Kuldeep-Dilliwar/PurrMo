package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.data.ClipRepository
import com.example.data.PurrMoDatabase
import com.example.data.SlowMoClipEntity
import com.example.engine.MediaExportHelper
import com.example.engine.RenderCancelledException
import com.example.engine.RenderProgress
import com.example.engine.SlowMoVideoProcessor
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.ui.viewmodel.RenderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class RenderJobRequest(
    val inputUri: Uri,
    val displayName: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val speedPreset: SpeedPreset,
    val smoothnessPreset: SmoothnessPreset,
    val muteAudio: Boolean,
)

/**
 * Process-scoped state bridge between [SlowMoRenderService] and Compose ViewModels so progress,
 * completion, and cancellation stay perfectly synchronized even if the app goes to background or
 * the screen turns off during rendering.
 */
object RenderServiceController {
    private val _renderState = MutableStateFlow<RenderState>(RenderState.Idle)
    val renderState: StateFlow<RenderState> = _renderState.asStateFlow()

    @Volatile
    internal var pendingRequest: RenderJobRequest? = null

    internal val cancelFlag = AtomicBoolean(false)

    fun startRender(context: Context, request: RenderJobRequest) {
        pendingRequest = request
        cancelFlag.set(false)
        _renderState.value = RenderState.Rendering(
            RenderProgress(
                fraction = 0.01f,
                currentSourceFrame = 0,
                estimatedSourceFrames = 1,
                generatedOutputFrames = 0,
                stageLabel = "Warming up background GLES 3.0 studio…",
            ),
        )
        val intent = Intent(context, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_START_RENDER
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun requestCancel(context: Context) {
        cancelFlag.set(true)
        val intent = Intent(context, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_CANCEL_RENDER
        }
        runCatching { context.startService(intent) }
    }

    fun updateState(state: RenderState) {
        _renderState.value = state
    }

    fun resetIfNotRendering() {
        if (_renderState.value !is RenderState.Rendering) {
            _renderState.value = RenderState.Idle
        }
    }
}

/**
 * Foreground Service (`mediaProcessing` on Android 15+, `dataSync` on Android 14) with a
 * time-bounded `PARTIAL_WAKE_LOCK` so optical-flow + OpenGL ES 3.0 slow-motion rendering finishes
 * smoothly even when the user switches apps or turns off the phone screen.
 */
class SlowMoRenderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_RENDER -> {
                RenderServiceController.cancelFlag.set(true)
                activeJob?.cancel()
                RenderServiceController.updateState(RenderState.Idle)
                finishServiceCleanly()
                return START_NOT_STICKY
            }

            ACTION_START_RENDER -> {
                val request = RenderServiceController.pendingRequest
                if (request == null) {
                    finishServiceCleanly()
                    return START_NOT_STICKY
                }
                startForegroundWithProgress(
                    clipTitle = request.displayName,
                    progress = RenderProgress(
                        fraction = 0.01f,
                        currentSourceFrame = 0,
                        estimatedSourceFrames = 1,
                        generatedOutputFrames = 0,
                        stageLabel = "Warming up background GLES 3.0 studio…",
                    ),
                )
                launchRenderJob(request)
                return START_NOT_STICKY
            }

            else -> {
                finishServiceCleanly()
                return START_NOT_STICKY
            }
        }
    }

    private fun startForegroundWithProgress(clipTitle: String, progress: RenderProgress) {
        val notification = PurrMoNotifications.buildProgressNotification(this, clipTitle, progress)
        val serviceType = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            else -> 0
        }
        ServiceCompat.startForeground(
            this,
            PurrMoNotifications.NOTIFICATION_ID_PROGRESS,
            notification,
            serviceType,
        )
    }

    private fun launchRenderJob(request: RenderJobRequest) {
        activeJob?.cancel()
        acquireWakeLock()

        activeJob = serviceScope.launch {
            val timestamp = System.currentTimeMillis()
            val clipsDir = MediaExportHelper.getClipsDirectory(applicationContext)
            val outVideo = File(clipsDir, "purrmo_$timestamp.mp4")
            val outThumb = File(clipsDir, "purrmo_${timestamp}_thumb.jpg")
            var lastNotifTimeMs = 0L

            try {
                val result = SlowMoVideoProcessor.processVideo(
                    context = applicationContext,
                    inputUri = request.inputUri,
                    outputFile = outVideo,
                    thumbnailFile = outThumb,
                    trimStartMs = request.trimStartMs,
                    trimEndMs = request.trimEndMs,
                    speedPreset = request.speedPreset,
                    smoothnessPreset = request.smoothnessPreset,
                    muteAudio = request.muteAudio,
                    isCancelled = RenderServiceController.cancelFlag,
                    onProgress = { progress ->
                        RenderServiceController.updateState(RenderState.Rendering(progress))
                        val now = System.currentTimeMillis()
                        if (now - lastNotifTimeMs >= 450L || progress.fraction >= 0.99f) {
                            lastNotifTimeMs = now
                            updateProgressNotification(request.displayName, progress)
                        }
                    },
                )

                val clipTitle = "${request.displayName} (${request.speedPreset.label})"
                val entity = SlowMoClipEntity(
                    title = clipTitle,
                    filePath = result.outputFilePath,
                    thumbnailPath = result.thumbnailPath,
                    speedFactor = request.speedPreset.factor,
                    qualityPreset = request.smoothnessPreset.displayName,
                    originalDurationMs = result.originalTrimDurationMs,
                    outputDurationMs = result.outputDurationMs,
                    width = result.outputWidth,
                    height = result.outputHeight,
                    fps = result.fps,
                    savedToGallery = false,
                )

                val repository = ClipRepository(PurrMoDatabase.getInstance(applicationContext).slowMoClipDao())
                val insertedId = repository.insertClip(entity)
                val savedEntity = entity.copy(id = insertedId)

                RenderServiceController.updateState(RenderState.Completed(savedEntity))
                PurrMoNotifications.postCompletionNotification(applicationContext, savedEntity)
            } catch (_: RenderCancelledException) {
                RenderServiceController.updateState(RenderState.Idle)
            } catch (t: Throwable) {
                Log.e(TAG, "Background slow-mo render failed", t)
                val msg = t.localizedMessage ?: "Rendering hit a snag. Try a shorter trim or Fast smoothness."
                RenderServiceController.updateState(RenderState.Error(msg))
                PurrMoNotifications.postErrorNotification(applicationContext, msg)
            } finally {
                RenderServiceController.pendingRequest = null
                finishServiceCleanly()
            }
        }
    }

    private fun updateProgressNotification(clipTitle: String, progress: RenderProgress) {
        if (!PurrMoNotifications.canPostNotifications(this)) return
        val notif = PurrMoNotifications.buildProgressNotification(this, clipTitle, progress)
        runCatching {
            NotificationManagerCompat.from(this).notify(PurrMoNotifications.NOTIFICATION_ID_PROGRESS, notif)
        }
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        val powerManager = getSystemService(PowerManager::class.java) ?: return
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PurrMo:SlowMoRenderWakeLock",
        ).apply {
            setReferenceCounted(false)
            // Safety cap of 15 minutes so a wake lock can never leak indefinitely
            acquire(15L * 60L * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        wakeLock = null
    }

    private fun finishServiceCleanly() {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached (type=$fgsType); stopping cleanly.")
        RenderServiceController.cancelFlag.set(true)
        activeJob?.cancel()
        RenderServiceController.updateState(
            RenderState.Error("Background render reached the system time limit. Try a shorter trim."),
        )
        finishServiceCleanly()
    }

    override fun onDestroy() {
        RenderServiceController.cancelFlag.set(true)
        activeJob?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SlowMoRenderService"
        const val ACTION_START_RENDER = "com.example.action.START_SLOWMO_RENDER"
        const val ACTION_CANCEL_RENDER = "com.example.action.CANCEL_SLOWMO_RENDER"
    }
}
