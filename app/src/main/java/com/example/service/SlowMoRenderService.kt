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
 * completion, and cancellation stay synchronized across backgrounding and screen-off states.
 *
 * Includes a resilient in-process fallback with WakeLock if a strict OEM ROM blocks starting a
 * foreground service, ensuring tapping "Create PurrMo" never crashes.
 */
object RenderServiceController {
    private const val TAG = "RenderServiceController"

    private val _renderState = MutableStateFlow<RenderState>(RenderState.Idle)
    val renderState: StateFlow<RenderState> = _renderState.asStateFlow()

    @Volatile
    internal var pendingRequest: RenderJobRequest? = null

    internal val cancelFlag = AtomicBoolean(false)
    internal val isServiceActive = AtomicBoolean(false)

    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fallbackJob: Job? = null

    fun startRender(context: Context, request: RenderJobRequest) {
        val appContext = context.applicationContext
        pendingRequest = request
        cancelFlag.set(false)
        fallbackJob?.cancel()
        _renderState.value = RenderState.Rendering(
            RenderProgress(
                fraction = 0.01f,
                currentSourceFrame = 0,
                estimatedSourceFrames = 1,
                generatedOutputFrames = 0,
                stageLabel = "Warming up background GLES 3.0 studio…",
            ),
        )

        val intent = Intent(appContext, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_START_RENDER
        }

        val startedForeground = runCatching {
            ContextCompat.startForegroundService(appContext, intent)
            true
        }.getOrElse { err ->
            Log.w(TAG, "Foreground service start blocked (${err.javaClass.simpleName}); falling back to in-process worker.", err)
            false
        }

        if (!startedForeground) {
            runInProcessFallback(appContext, request)
        }
    }

    internal fun runInProcessFallback(appContext: Context, request: RenderJobRequest) {
        fallbackJob?.cancel()
        fallbackJob = fallbackScope.launch {
            val wakeLock = acquireSafeWakeLock(appContext)
            try {
                executeRenderPipeline(
                    appContext = appContext,
                    request = request,
                    onNotificationUpdate = null,
                )
            } finally {
                releaseSafeWakeLock(wakeLock)
                pendingRequest = null
            }
        }
    }

    internal suspend fun executeRenderPipeline(
        appContext: Context,
        request: RenderJobRequest,
        onNotificationUpdate: ((RenderProgress) -> Unit)?,
    ) {
        val timestamp = System.currentTimeMillis()
        val clipsDir = MediaExportHelper.getClipsDirectory(appContext)
        val outVideo = File(clipsDir, "purrmo_$timestamp.mp4")
        val outThumb = File(clipsDir, "purrmo_${timestamp}_thumb.jpg")
        var lastNotifTimeMs = 0L

        try {
            val result = SlowMoVideoProcessor.processVideo(
                context = appContext,
                inputUri = request.inputUri,
                outputFile = outVideo,
                thumbnailFile = outThumb,
                trimStartMs = request.trimStartMs,
                trimEndMs = request.trimEndMs,
                speedPreset = request.speedPreset,
                smoothnessPreset = request.smoothnessPreset,
                muteAudio = request.muteAudio,
                isCancelled = cancelFlag,
                onProgress = { progress ->
                    updateState(RenderState.Rendering(progress))
                    if (onNotificationUpdate != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastNotifTimeMs >= 450L || progress.fraction >= 0.99f) {
                            lastNotifTimeMs = now
                            onNotificationUpdate(progress)
                        }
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

            val repository = ClipRepository(PurrMoDatabase.getInstance(appContext).slowMoClipDao())
            val insertedId = repository.insertClip(entity)
            val savedEntity = entity.copy(id = insertedId)

            updateState(RenderState.Completed(savedEntity))
            PurrMoNotifications.postCompletionNotification(appContext, savedEntity)
        } catch (_: RenderCancelledException) {
            updateState(RenderState.Idle)
        } catch (t: Throwable) {
            Log.e(TAG, "Slow-mo render failed", t)
            val msg = t.localizedMessage ?: "Rendering hit a snag. Try a shorter trim or Fast smoothness."
            updateState(RenderState.Error(msg))
            PurrMoNotifications.postErrorNotification(appContext, msg)
        }
    }

    fun requestCancel(context: Context) {
        cancelFlag.set(true)
        fallbackJob?.cancel()
        fallbackJob = null
        if (isServiceActive.get()) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, SlowMoRenderService::class.java).apply {
                action = SlowMoRenderService.ACTION_CANCEL_RENDER
            }
            runCatching { appContext.startService(intent) }
        } else {
            _renderState.value = RenderState.Idle
        }
    }

    fun updateState(state: RenderState) {
        _renderState.value = state
    }

    fun resetIfNotRendering() {
        if (_renderState.value !is RenderState.Rendering) {
            _renderState.value = RenderState.Idle
        }
    }

    internal fun acquireSafeWakeLock(context: Context): PowerManager.WakeLock? = runCatching {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return null
        powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PurrMo:SlowMoRenderWakeLock",
        ).apply {
            setReferenceCounted(false)
            acquire(15L * 60L * 1000L)
        }
    }.getOrNull()

    internal fun releaseSafeWakeLock(lock: PowerManager.WakeLock?) {
        if (lock != null && lock.isHeld) {
            runCatching { lock.release() }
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
                // Always satisfy Android's startForegroundService() contract immediately first
                val initialProgress = RenderProgress(
                    fraction = 0.01f,
                    currentSourceFrame = 0,
                    estimatedSourceFrames = 1,
                    generatedOutputFrames = 0,
                    stageLabel = "Warming up background GLES 3.0 studio…",
                )
                val promoted = startForegroundSafely(
                    clipTitle = request?.displayName ?: "PurrMo Clip",
                    progress = initialProgress,
                )

                if (request == null) {
                    finishServiceCleanly()
                    return START_NOT_STICKY
                }

                if (!promoted) {
                    // If FGS promotion was blocked by OEM, run in-process fallback cleanly
                    RenderServiceController.runInProcessFallback(applicationContext, request)
                    finishServiceCleanly()
                    return START_NOT_STICKY
                }

                RenderServiceController.isServiceActive.set(true)
                launchRenderJob(request)
                return START_NOT_STICKY
            }

            else -> {
                startForegroundSafely(
                    clipTitle = "PurrMo",
                    progress = RenderProgress(0f, 0, 1, 0, ""),
                )
                finishServiceCleanly()
                return START_NOT_STICKY
            }
        }
    }

    private fun startForegroundSafely(clipTitle: String, progress: RenderProgress): Boolean {
        val notification = runCatching {
            PurrMoNotifications.buildProgressNotification(this, clipTitle, progress)
        }.getOrElse {
            PurrMoNotifications.buildMinimalSafeProgressNotification(this)
        }

        val preferredType = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            else -> 0
        }

        // Try preferred FGS type, then fall back to dataSync / minimal notification if needed
        val primaryOk = runCatching {
            ServiceCompat.startForeground(
                this,
                PurrMoNotifications.NOTIFICATION_ID_PROGRESS,
                notification,
                preferredType,
            )
            true
        }.getOrDefault(false)

        if (primaryOk) return true

        val fallbackType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        val minimalNotif = PurrMoNotifications.buildMinimalSafeProgressNotification(this)
        return runCatching {
            ServiceCompat.startForeground(
                this,
                PurrMoNotifications.NOTIFICATION_ID_PROGRESS,
                minimalNotif,
                fallbackType,
            )
            true
        }.getOrElse { err ->
            Log.e(TAG, "Unable to promote SlowMoRenderService to foreground", err)
            false
        }
    }

    private fun launchRenderJob(request: RenderJobRequest) {
        activeJob?.cancel()
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = RenderServiceController.acquireSafeWakeLock(this)

        activeJob = serviceScope.launch {
            try {
                RenderServiceController.executeRenderPipeline(
                    appContext = applicationContext,
                    request = request,
                    onNotificationUpdate = { progress ->
                        updateProgressNotification(request.displayName, progress)
                    },
                )
            } finally {
                RenderServiceController.pendingRequest = null
                finishServiceCleanly()
            }
        }
    }

    private fun updateProgressNotification(clipTitle: String, progress: RenderProgress) {
        if (!PurrMoNotifications.canPostNotifications(this)) return
        runCatching {
            val notif = PurrMoNotifications.buildProgressNotification(this, clipTitle, progress)
            NotificationManagerCompat.from(this).notify(PurrMoNotifications.NOTIFICATION_ID_PROGRESS, notif)
        }
    }

    private fun finishServiceCleanly() {
        RenderServiceController.isServiceActive.set(false)
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = null
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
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
        RenderServiceController.isServiceActive.set(false)
        RenderServiceController.cancelFlag.set(true)
        activeJob?.cancel()
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SlowMoRenderService"
        const val ACTION_START_RENDER = "com.example.action.START_SLOWMO_RENDER"
        const val ACTION_CANCEL_RENDER = "com.example.action.CANCEL_SLOWMO_RENDER"
    }
}
