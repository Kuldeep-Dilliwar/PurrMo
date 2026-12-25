package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import com.example.engine.GpuThermalMode
import com.example.engine.MediaExportHelper
import com.example.engine.OutputQualityPreset
import com.example.engine.RenderCancelledException
import com.example.engine.RenderEngineMode
import com.example.engine.RenderProgress
import com.example.engine.SlowMoVideoProcessor
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset
import com.example.ui.viewmodel.RenderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class RenderJobRequest(
    val inputUri: Uri,
    val displayName: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val speedPreset: SpeedPreset,
    val smoothnessPreset: SmoothnessPreset,
    val outputQuality: OutputQualityPreset = OutputQualityPreset.ORIGINAL,
    val targetFpsPreset: TargetFpsPreset = TargetFpsPreset.MATCH_SOURCE,
    val customTargetFps: Int? = null,
    val engineMode: RenderEngineMode = RenderEngineMode.HYBRID_CPU_GPU,
    val gpuThermalMode: GpuThermalMode = GpuThermalMode.SMART_THERMAL,
    val muteAudio: Boolean,
    val preserveSubtitles: Boolean = true,
    val previewBitmap: Bitmap? = null,
)

/**
 * Process-scoped queue & state bridge between [SlowMoRenderService] and Compose UI.
 *
 * Supports:
 * - Instant queueing of multiple videos while another video is already rendering.
 * - Live priority editing (move up, move down, bump to next, remove) while rendering runs.
 * - Continuous foreground-service draining with per-job WakeLock renewal and non-blocking
 *   notification updates so screen-off renders never stall on Binder IPC.
 * - Resilient in-process fallback with WakeLock if a strict OEM blocks foreground service launch.
 */
object RenderServiceController {
    private const val TAG = "RenderServiceController"

    private val lock = Any()
    private val jobIdCounter = AtomicLong(1L)

    private val _renderState = MutableStateFlow<RenderState>(RenderState.Idle)
    val renderState: StateFlow<RenderState> = _renderState.asStateFlow()

    private val _queueSnapshot = MutableStateFlow(RenderQueueSnapshot())
    val queueSnapshot: StateFlow<RenderQueueSnapshot> = _queueSnapshot.asStateFlow()

    internal val cancelCoordinator = RenderCancelCoordinator()
    private val drainCoordinator = DrainOwnershipCoordinator()
    internal val isServiceActive = AtomicBoolean(false)
    internal val isDrainLoopRunning = AtomicBoolean(false)

    private var activeJobInternal: QueuedRenderJob? = null
    private var activeProgressInternal: RenderProgress? = null
    private var pendingQueueInternal: MutableList<QueuedRenderJob> = mutableListOf()
    private var completedInBatchInternal: MutableList<SlowMoClipEntity> = mutableListOf()
    private var batchTotalCountInternal: Int = 0
    private var lastCompletedBatchGenerationInternal: Long = 0L
    @Volatile
    private var activeStudioInputPath: String? = null

    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fallbackDrainJob: Job? = null

    /**
     * Enqueues a slow-motion job. Starts immediately if idle, or appends to the priority queue
     * if another video is already weaving.
     */
    fun enqueueRender(context: Context, request: RenderJobRequest): EnqueueOutcome {
        val appContext = context.applicationContext
        val jobId = jobIdCounter.getAndIncrement()

        val shouldStartService: Boolean
        val queuePosition: Int

        synchronized(lock) {
            val alreadyBusy = activeJobInternal != null || isDrainLoopRunning.get()
            val startingFreshBatch = activeJobInternal == null &&
                pendingQueueInternal.isEmpty() &&
                cancelCoordinator.isCurrentBatchCancelled()
            val batchGeneration = if (!alreadyBusy || startingFreshBatch) {
                completedInBatchInternal.clear()
                batchTotalCountInternal = 1
                cancelCoordinator.beginNewBatch()
            } else {
                batchTotalCountInternal += 1
                cancelCoordinator.currentOrStartGeneration()
            }

            val queuedJob = QueuedRenderJob(
                jobId = jobId,
                inputUri = request.inputUri,
                displayName = request.displayName,
                trimStartMs = request.trimStartMs,
                trimEndMs = request.trimEndMs,
                speedPreset = request.speedPreset,
                smoothnessPreset = request.smoothnessPreset,
                outputQuality = request.outputQuality,
                targetFpsPreset = request.targetFpsPreset,
                customTargetFps = request.customTargetFps,
                engineMode = request.engineMode,
                gpuThermalMode = request.gpuThermalMode,
                muteAudio = request.muteAudio,
                preserveSubtitles = request.preserveSubtitles,
                previewBitmap = request.previewBitmap,
                batchGeneration = batchGeneration,
            )
            cancelCoordinator.registerJob(jobId, batchGeneration)

            if (!alreadyBusy || startingFreshBatch) {
                pendingQueueInternal.add(queuedJob)
                shouldStartService = !isServiceActive.get() && !isDrainLoopRunning.get()
                queuePosition = 1
                _renderState.value = RenderState.Rendering(
                    RenderProgress(
                        fraction = 0f,
                        currentSourceFrame = 0,
                        estimatedSourceFrames = 1,
                        generatedOutputFrames = 0,
                        stageLabel = "Warming up background GLES 3.0 studio…",
                    ),
                )
            } else {
                pendingQueueInternal.add(queuedJob)
                shouldStartService = !isServiceActive.get() && !isDrainLoopRunning.get()
                queuePosition = pendingQueueInternal.size + (if (activeJobInternal != null) 1 else 0)
            }
            publishQueueSnapshotLocked()
        }

        if (shouldStartService) {
            launchForegroundOrFallback(appContext)
        } else if (isServiceActive.get()) {
            // Refresh the ongoing foreground notification count immediately
            val refreshIntent = Intent(appContext, SlowMoRenderService::class.java).apply {
                action = SlowMoRenderService.ACTION_REFRESH_QUEUE
            }
            runCatching { appContext.startService(refreshIntent) }
        }

        return EnqueueOutcome(
            jobId = jobId,
            startedImmediately = queuePosition == 1 && shouldStartService,
            queuePosition = queuePosition,
        )
    }

    fun moveQueuedJobUp(context: Context, jobId: Long) {
        synchronized(lock) {
            pendingQueueInternal = RenderQueueOperations
                .moveUp(pendingQueueInternal) { it.jobId == jobId }
                .toMutableList()
            publishQueueSnapshotLocked()
        }
        notifyServiceQueueChanged(context)
    }

    fun moveQueuedJobDown(context: Context, jobId: Long) {
        synchronized(lock) {
            pendingQueueInternal = RenderQueueOperations
                .moveDown(pendingQueueInternal) { it.jobId == jobId }
                .toMutableList()
            publishQueueSnapshotLocked()
        }
        notifyServiceQueueChanged(context)
    }

    fun moveQueuedJobToNext(context: Context, jobId: Long) {
        synchronized(lock) {
            pendingQueueInternal = RenderQueueOperations
                .moveToTop(pendingQueueInternal) { it.jobId == jobId }
                .toMutableList()
            publishQueueSnapshotLocked()
        }
        notifyServiceQueueChanged(context)
    }

    fun removeQueuedJob(context: Context, jobId: Long): Boolean {
        val removed: Boolean
        synchronized(lock) {
            val before = pendingQueueInternal.size
            pendingQueueInternal = RenderQueueOperations
                .removeMatching(pendingQueueInternal) { it.jobId == jobId }
                .toMutableList()
            removed = pendingQueueInternal.size < before
            if (removed) {
                batchTotalCountInternal = (batchTotalCountInternal - 1).coerceAtLeast(
                    completedInBatchInternal.size + (if (activeJobInternal != null) 1 else 0) + pendingQueueInternal.size,
                )
                publishQueueSnapshotLocked()
            }
        }
        if (removed) {
            notifyServiceQueueChanged(context)
            val appCtx = context.applicationContext
            fallbackScope.launch {
                runCatching { MediaExportHelper.sweepUnusedTempCache(appCtx) }
            }
        }
        return removed
    }

    /**
     * Cancels ONLY the currently rendering clip; if other clips are queued, the queue advances
     * automatically to the next clip without leaking cancellation.
     */
    fun cancelCurrentJob(context: Context): CancelCurrentOutcome {
        val appContext = context.applicationContext
        val outcome: CancelCurrentOutcome
        val shouldClearImmediately: Boolean
        val cancelledJobId: Long
        synchronized(lock) {
            val active = activeJobInternal
            val pendingCount = pendingQueueInternal.size
            outcome = resolveCancelCurrentOutcome(
                hasActiveJob = active != null,
                pendingCount = pendingCount,
            )
            cancelledJobId = active?.jobId ?: -1L
            if (active != null) {
                if (pendingCount == 0) {
                    cancelCoordinator.cancelAll(active.jobId)
                } else {
                    cancelCoordinator.cancelJob(active.jobId)
                }
            }
            shouldClearImmediately = pendingCount == 0 &&
                (active != null || !isServiceActive.get() && !isDrainLoopRunning.get())
            if (shouldClearImmediately) {
                activeJobInternal = null
                activeProgressInternal = null
                publishQueueSnapshotLocked()
                _renderState.value = RenderState.Idle
            }
        }

        if (shouldClearImmediately) {
            PurrMoNotifications.cancelProgressNotification(appContext)
        }

        if (isServiceActive.get() && cancelledJobId > 0L) {
            val intent = Intent(appContext, SlowMoRenderService::class.java).apply {
                action = SlowMoRenderService.ACTION_CANCEL_CURRENT
                putExtra(SlowMoRenderService.EXTRA_CANCEL_JOB_ID, cancelledJobId)
            }
            runCatching { appContext.startService(intent) }
        }
        return outcome
    }

    internal fun markCurrentJobCancelled(targetJobId: Long = -1L) {
        synchronized(lock) {
            val active = activeJobInternal ?: return
            if (targetJobId > 0L && active.jobId != targetJobId) return
            if (pendingQueueInternal.isEmpty()) {
                cancelCoordinator.cancelAll(active.jobId)
                activeJobInternal = null
                activeProgressInternal = null
                publishQueueSnapshotLocked()
                _renderState.value = RenderState.Idle
            } else {
                cancelCoordinator.cancelJob(active.jobId)
            }
        }
    }

    /**
     * Synchronously cancels the active clip, clears all queued clips, updates UI state, and
     * dismisses the ongoing progress notification so late callbacks cannot resurrect Cancel.
     */
    internal fun abortBatchSynchronously(appContext: Context, terminalState: RenderState): Long {
        val cancelledGen: Long
        synchronized(lock) {
            cancelledGen = cancelCoordinator.cancelAll(activeJobInternal?.jobId)
            pendingQueueInternal.clear()
            activeJobInternal = null
            activeProgressInternal = null
            batchTotalCountInternal = completedInBatchInternal.size
            publishQueueSnapshotLocked()
            _renderState.value = terminalState
        }
        PurrMoNotifications.cancelProgressNotification(appContext)
        return cancelledGen
    }

    /**
     * Cancels the currently rendering clip AND clears all waiting queued clips.
     */
    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        val cancelledGen = abortBatchSynchronously(appContext, RenderState.Idle)
        fallbackDrainJob?.cancel()
        fallbackDrainJob = null

        if (isServiceActive.get()) {
            val intent = Intent(appContext, SlowMoRenderService::class.java).apply {
                action = SlowMoRenderService.ACTION_CANCEL_ALL
                putExtra(SlowMoRenderService.EXTRA_CANCEL_GENERATION, cancelledGen)
            }
            runCatching { appContext.startService(intent) }
        } else {
            fallbackScope.launch {
                runCatching { MediaExportHelper.sweepUnusedTempCache(appContext) }
            }
        }
    }

    /**
     * Records the local file path currently loaded in Studio (if staged or sample) so background
     * cache sweeps never delete a file while the user is previewing or trimming it.
     */
    fun updateActiveStudioInputPath(path: String?) {
        activeStudioInputPath = path
    }

    /**
     * True while a render job is actively decoding/encoding/remuxing so active `purrmo_vid_*.mp4`
     * scratch files are protected from temp cache sweeps.
     */
    fun hasActiveRender(): Boolean = synchronized(lock) {
        activeJobInternal != null
    } || isDrainLoopRunning.get()

    /**
     * Returns file paths of all videos currently open in Studio, actively rendering, or waiting
     * in the queue so cache cleanup never deletes a staged video while it is still needed.
     */
    fun referencedInputPaths(): Set<String> = synchronized(lock) {
        buildSet {
            activeStudioInputPath?.let { add(it) }
            activeJobInternal?.inputUri?.path?.let { add(it) }
            pendingQueueInternal.forEach { job ->
                job.inputUri.path?.let { add(it) }
            }
        }
    }

    fun updateState(state: RenderState) {
        _renderState.value = state
    }

    fun resetIfNotRendering() {
        val busy = synchronized(lock) { activeJobInternal != null || pendingQueueInternal.isNotEmpty() }
        if (!busy && _renderState.value !is RenderState.Rendering) {
            _renderState.value = RenderState.Idle
        }
    }

    internal fun pollNextJob(): QueuedRenderJob? = synchronized(lock) {
        while (pendingQueueInternal.isNotEmpty()) {
            val candidate = pendingQueueInternal.removeAt(0)
            if (cancelCoordinator.isJobCancelled(candidate.jobId, candidate.batchGeneration)) {
                cancelCoordinator.releaseJob(candidate.jobId)
                continue
            }
            cancelCoordinator.registerJob(candidate.jobId, candidate.batchGeneration)
            activeJobInternal = candidate
            activeProgressInternal = RenderProgress(
                fraction = 0f,
                currentSourceFrame = 0,
                estimatedSourceFrames = 1,
                generatedOutputFrames = 0,
                stageLabel = "Preparing \"${candidate.displayName}\"…",
            )
            publishQueueSnapshotLocked()
            return@synchronized candidate
        }
        activeJobInternal = null
        activeProgressInternal = null
        publishQueueSnapshotLocked()
        null
    }

    internal fun recordJobCompleted(job: QueuedRenderJob, entity: SlowMoClipEntity): Pair<Int, List<SlowMoClipEntity>> =
        synchronized(lock) {
            completedInBatchInternal.add(entity)
            lastCompletedBatchGenerationInternal = job.batchGeneration
            if (activeJobInternal?.jobId == job.jobId) {
                activeJobInternal = null
                activeProgressInternal = null
            }
            val remaining = pendingQueueInternal.size
            publishQueueSnapshotLocked()
            remaining to completedInBatchInternal.toList()
        }

    internal fun recordJobEndedWithoutClip(jobId: Long): Int = synchronized(lock) {
        if (activeJobInternal?.jobId == jobId) {
            activeJobInternal = null
            activeProgressInternal = null
        }
        val remaining = pendingQueueInternal.size
        publishQueueSnapshotLocked()
        remaining
    }

    internal fun updateActiveProgress(
        job: QueuedRenderJob,
        jobCancelToken: AtomicBoolean,
        progress: RenderProgress,
    ): Boolean = synchronized(lock) {
        if (!cancelCoordinator.shouldAcceptProgress(
                jobId = job.jobId,
                batchGeneration = job.batchGeneration,
                activeJobId = activeJobInternal?.jobId,
                token = jobCancelToken,
            )
        ) {
            return@synchronized false
        }
        activeProgressInternal = progress
        publishQueueSnapshotLocked()
        _renderState.value = RenderState.Rendering(progress)
        true
    }

    internal fun shouldPostProgressNotification(
        job: QueuedRenderJob,
        jobCancelToken: AtomicBoolean? = null,
    ): Boolean = synchronized(lock) {
        cancelCoordinator.shouldPostProgressNotification(
            isServiceActive = isServiceActive.get(),
            jobId = job.jobId,
            batchGeneration = job.batchGeneration,
            activeJobId = activeJobInternal?.jobId,
            token = jobCancelToken,
        )
    }

    internal fun snapshotBatchCompletedIfNotCancelled(): List<SlowMoClipEntity> = synchronized(lock) {
        if (completedInBatchInternal.size >= 2 &&
            !cancelCoordinator.isBatchCancelled(lastCompletedBatchGenerationInternal)
        ) {
            completedInBatchInternal.toList()
        } else {
            emptyList()
        }
    }

    internal fun hasQueuedOrActive(): Boolean = synchronized(lock) {
        activeJobInternal != null || pendingQueueInternal.isNotEmpty()
    }

    internal fun hasActiveJob(): Boolean = synchronized(lock) {
        activeJobInternal != null
    }

    private fun hasUncancelledPendingJobsLocked(): Boolean =
        pendingQueueInternal.any { !cancelCoordinator.isJobCancelled(it.jobId, it.batchGeneration) }

    internal fun claimServiceActive(currentInstanceToken: Long): Long = synchronized(lock) {
        val token = drainCoordinator.claimService(currentInstanceToken)
        isServiceActive.set(drainCoordinator.isServiceActive())
        token
    }

    internal fun tryClaimDrainLoop(isFallback: Boolean): Long? = synchronized(lock) {
        val token = drainCoordinator.tryClaimDrain(isFallback)
        isDrainLoopRunning.set(drainCoordinator.isDrainRunning())
        token
    }

    internal fun markDrainLoopStoppedAndCheckPending(drainToken: Long): DrainExitOutcome = synchronized(lock) {
        val outcome = drainCoordinator.exitDrain(drainToken, hasUncancelledPendingJobsLocked())
        isDrainLoopRunning.set(drainCoordinator.isDrainRunning())
        outcome
    }

    internal fun tryMarkServiceIdle(serviceToken: Long): ServiceIdleOutcome = synchronized(lock) {
        val outcome = drainCoordinator.tryMarkServiceIdle(
            serviceToken = serviceToken,
            hasActiveJob = activeJobInternal != null,
            hasUncancelledPending = hasUncancelledPendingJobsLocked(),
        )
        isServiceActive.set(drainCoordinator.isServiceActive())
        outcome
    }

    internal fun onServiceDestroyed(serviceToken: Long): ServiceDestroyOutcome = synchronized(lock) {
        val outcome = drainCoordinator.onServiceDestroyed(
            serviceToken = serviceToken,
            hasActiveFallbackDrain = hasActiveFallbackDrain(),
            hasUncancelledPending = hasUncancelledPendingJobsLocked(),
        )
        isServiceActive.set(drainCoordinator.isServiceActive())
        isDrainLoopRunning.set(drainCoordinator.isDrainRunning())
        outcome
    }

    internal fun hasActiveFallbackDrain(): Boolean = fallbackDrainJob?.isActive == true

    internal fun runInProcessQueueFallback(appContext: Context) {
        val drainToken = tryClaimDrainLoop(isFallback = true) ?: return
        fallbackDrainJob?.cancel()
        fallbackDrainJob = fallbackScope.launch {
            var wakeLock: PowerManager.WakeLock? = null
            try {
                while (true) {
                    val job = pollNextJob() ?: break
                    releaseSafeWakeLock(wakeLock)
                    wakeLock = acquireSafeWakeLock(appContext)
                    executeSingleJob(
                        appContext = appContext,
                        job = job,
                        onNotificationUpdate = null,
                    )
                }
                val batchDone = snapshotBatchCompletedIfNotCancelled()
                if (batchDone.size >= 2) {
                    PurrMoNotifications.postBatchAllDoneNotification(appContext, batchDone)
                }
                if (!hasQueuedOrActive() && _renderState.value is RenderState.Rendering) {
                    _renderState.value = RenderState.Idle
                }
            } finally {
                releaseSafeWakeLock(wakeLock)
                if (markDrainLoopStoppedAndCheckPending(drainToken) == DrainExitOutcome.RESTART_PENDING) {
                    launchForegroundOrFallback(appContext)
                }
            }
        }
    }

    internal suspend fun executeSingleJob(
        appContext: Context,
        job: QueuedRenderJob,
        onNotificationUpdate: ((QueuedRenderJob, AtomicBoolean, RenderProgress, RenderQueueSnapshot) -> Unit)?,
    ) {
        val jobCancelToken = cancelCoordinator.tokenForJob(job.jobId, job.batchGeneration)
        val timestamp = System.currentTimeMillis()
        val clipsDir = MediaExportHelper.getClipsDirectory(appContext)
        val outVideo = File(clipsDir, "purrmo_${timestamp}_${job.jobId}.mp4")
        val outThumb = File(clipsDir, "purrmo_${timestamp}_${job.jobId}_thumb.jpg")
        var lastNotifTimeMs = 0L

        try {
            if (cancelCoordinator.isJobCancelled(job.jobId, job.batchGeneration, jobCancelToken)) {
                throw RenderCancelledException()
            }

            val result = SlowMoVideoProcessor.processVideo(
                context = appContext,
                inputUri = job.inputUri,
                outputFile = outVideo,
                thumbnailFile = outThumb,
                trimStartMs = job.trimStartMs,
                trimEndMs = job.trimEndMs,
                speedPreset = job.speedPreset,
                smoothnessPreset = job.smoothnessPreset,
                outputQuality = job.outputQuality,
                targetFpsPreset = job.targetFpsPreset,
                customTargetFps = job.customTargetFps,
                engineMode = job.engineMode,
                gpuThermalMode = job.gpuThermalMode,
                muteAudio = job.muteAudio,
                preserveSubtitles = job.preserveSubtitles,
                isCancelled = jobCancelToken,
                onProgress = { progress ->
                    val accepted = updateActiveProgress(job, jobCancelToken, progress)
                    if (accepted && onNotificationUpdate != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastNotifTimeMs >= 600L || progress.fraction >= 0.99f) {
                            lastNotifTimeMs = now
                            onNotificationUpdate(job, jobCancelToken, progress, _queueSnapshot.value)
                        }
                    }
                },
            )

            if (!cancelCoordinator.shouldCommitJobOutput(job.jobId, job.batchGeneration, jobCancelToken)) {
                throw RenderCancelledException()
            }

            val modeSuffix = when {
                job.speedPreset.isFpsBoostOnly -> "${result.fps}fps Boost"
                job.targetFpsPreset != TargetFpsPreset.MATCH_SOURCE -> "${job.speedPreset.label} · ${result.fps}fps"
                else -> job.speedPreset.label
            }
            val clipTitle = "${job.displayName} ($modeSuffix)"
            val entity = SlowMoClipEntity(
                title = clipTitle,
                filePath = result.outputFilePath,
                thumbnailPath = result.thumbnailPath,
                speedFactor = job.speedPreset.factor,
                qualityPreset = "${job.outputQuality.displayName} · ${result.fps}fps · ${job.smoothnessPreset.displayName} · ${job.engineMode.shortBadge}",
                originalDurationMs = result.originalTrimDurationMs,
                outputDurationMs = result.outputDurationMs,
                width = result.outputWidth,
                height = result.outputHeight,
                fps = result.fps,
                savedToGallery = false,
                renderElapsedMs = result.renderElapsedMs,
                averageRenderFps = result.averageRenderFps,
                totalRenderedFrames = result.totalOutputFrames,
            )

            val repository = ClipRepository(
                dao = PurrMoDatabase.getInstance(appContext).slowMoClipDao(),
                clipsDirectory = MediaExportHelper.getClipsDirectory(appContext),
            )
            val insertedId = repository.insertClip(entity)
            val savedEntity = entity.copy(id = insertedId)

            if (!cancelCoordinator.shouldCommitJobOutput(job.jobId, job.batchGeneration, jobCancelToken)) {
                withContext(NonCancellable) {
                    runCatching { repository.deleteClip(savedEntity) }
                }
                throw RenderCancelledException()
            }

            val (remainingInQueue, _) = recordJobCompleted(job, savedEntity)
            if (remainingInQueue == 0 && !hasActiveJob()) {
                updateState(
                    RenderState.Completed(
                        clip = savedEntity,
                        requestedFps = result.requestedFps,
                        renderElapsedMs = result.renderElapsedMs,
                        averageRenderFps = result.averageRenderFps,
                        wasAudioDropped = result.wasAudioDropped,
                    ),
                )
            }
            PurrMoNotifications.postCompletionNotification(
                context = appContext,
                clip = savedEntity,
                remainingInQueue = remainingInQueue,
            )
        } catch (_: RenderCancelledException) {
            runCatching { if (outVideo.exists()) outVideo.delete() }
            runCatching { if (outThumb.exists()) outThumb.delete() }
            val remaining = recordJobEndedWithoutClip(job.jobId)
            if (remaining == 0 && !hasActiveJob() && _renderState.value is RenderState.Rendering) {
                updateState(RenderState.Idle)
            }
        } catch (t: Throwable) {
            runCatching { if (outVideo.exists()) outVideo.delete() }
            runCatching { if (outThumb.exists()) outThumb.delete() }
            val remaining = recordJobEndedWithoutClip(job.jobId)
            if (cancelCoordinator.isJobCancelled(job.jobId, job.batchGeneration, jobCancelToken)) {
                if (remaining == 0 && !hasActiveJob() && _renderState.value is RenderState.Rendering) {
                    updateState(RenderState.Idle)
                }
            } else {
                Log.e(TAG, "Slow-mo render failed for job ${job.jobId}", t)
                val msg = t.localizedMessage ?: "Rendering hit a snag. Try a shorter trim or Fast smoothness."
                if (remaining == 0 && !hasActiveJob()) {
                    updateState(RenderState.Error(msg))
                }
                PurrMoNotifications.postErrorNotification(appContext, job.displayName, msg)
            }
        } finally {
            cancelCoordinator.releaseJob(job.jobId)
            // Immediately sweep any unreferenced staged input or orphaned scratch file
            runCatching { MediaExportHelper.sweepUnusedTempCache(appContext) }
        }
    }

    internal fun launchForegroundOrFallback(appContext: Context) {
        val intent = Intent(appContext, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_START_QUEUE
        }
        val startedForeground = runCatching {
            ContextCompat.startForegroundService(appContext, intent)
            true
        }.getOrElse { err ->
            Log.w(TAG, "Foreground service start blocked (${err.javaClass.simpleName}); using in-process fallback.", err)
            false
        }
        if (!startedForeground) {
            runInProcessQueueFallback(appContext)
        }
    }

    private fun notifyServiceQueueChanged(context: Context) {
        if (!isServiceActive.get()) return
        val intent = Intent(context.applicationContext, SlowMoRenderService::class.java).apply {
            action = SlowMoRenderService.ACTION_REFRESH_QUEUE
        }
        runCatching { context.applicationContext.startService(intent) }
    }

    private fun publishQueueSnapshotLocked() {
        _queueSnapshot.value = RenderQueueSnapshot(
            activeJob = activeJobInternal,
            activeProgress = activeProgressInternal,
            queuedJobs = pendingQueueInternal.toList(),
            completedInBatch = completedInBatchInternal.toList(),
            batchTotalCount = batchTotalCountInternal,
        )
    }

    internal fun acquireSafeWakeLock(context: Context): PowerManager.WakeLock? = runCatching {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return null
        powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PurrMo:SlowMoRenderWakeLock",
        ).apply {
            setReferenceCounted(false)
            // Renewed before every queued clip so long batches stay awake even when screen is off
            acquire(20L * 60L * 1000L)
        }
    }.getOrNull()

    internal fun releaseSafeWakeLock(lock: PowerManager.WakeLock?) {
        if (lock != null && lock.isHeld) {
            runCatching { lock.release() }
        }
    }
}

/**
 * Foreground Service (`mediaProcessing` on Android 15+, `dataSync` on Android 14) that drains the
 * PurrMo priority render queue sequentially with per-clip `PARTIAL_WAKE_LOCK` renewal and
 * non-blocking IO notification updates so rendering continues smoothly while the screen is off.
 */
class SlowMoRenderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val notifScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var drainJob: Job? = null
    private var notifUpdateJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var serviceToken: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_CURRENT -> {
                val targetJobId = intent.getLongExtra(EXTRA_CANCEL_JOB_ID, -1L)
                RenderServiceController.markCurrentJobCancelled(targetJobId)
                if (!RenderServiceController.hasQueuedOrActive()) {
                    notifUpdateJob?.cancel()
                    finishServiceCleanly()
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL_ALL -> {
                val targetGen = intent.getLongExtra(EXTRA_CANCEL_GENERATION, -1L)
                if (RenderServiceController.cancelCoordinator.shouldAbortBatchForGeneration(targetGen)) {
                    RenderServiceController.abortBatchSynchronously(applicationContext, RenderState.Idle)
                    drainJob?.cancel()
                    notifUpdateJob?.cancel()
                    finishServiceCleanly()
                }
                return START_NOT_STICKY
            }

            ACTION_REFRESH_QUEUE -> {
                val snap = RenderServiceController.queueSnapshot.value
                val active = snap.activeJob
                val prog = snap.activeProgress
                if (active != null && prog != null) {
                    scheduleProgressNotificationAsync(active, null, prog, snap)
                }
                return START_NOT_STICKY
            }

            ACTION_START_QUEUE -> {
                val snap = RenderServiceController.queueSnapshot.value
                val initialTitle = snap.activeJob?.displayName
                    ?: snap.queuedJobs.firstOrNull()?.displayName
                    ?: "PurrMo Clip"
                val initialProgress = snap.activeProgress ?: RenderProgress(
                    fraction = 0f,
                    currentSourceFrame = 0,
                    estimatedSourceFrames = 1,
                    generatedOutputFrames = 0,
                    stageLabel = "Warming up background GLES 3.0 studio…",
                )

                // Always satisfy Android's startForegroundService() contract immediately
                val promoted = startForegroundSafely(
                    clipTitle = initialTitle,
                    progress = initialProgress,
                    snapshot = snap,
                )

                if (!RenderServiceController.hasQueuedOrActive()) {
                    finishServiceCleanly()
                    return START_NOT_STICKY
                }

                if (!promoted) {
                    RenderServiceController.runInProcessQueueFallback(applicationContext)
                    stopUnpromotedService()
                    return START_NOT_STICKY
                }

                serviceToken = RenderServiceController.claimServiceActive(serviceToken)
                ensureDrainLoopRunning()
                return START_NOT_STICKY
            }

            else -> {
                startForegroundSafely(
                    clipTitle = "PurrMo",
                    progress = RenderProgress(0f, 0, 1, 0, ""),
                    snapshot = RenderQueueSnapshot(),
                )
                finishServiceCleanly()
                return START_NOT_STICKY
            }
        }
    }

    private fun ensureDrainLoopRunning() {
        if (drainJob?.isActive == true) return
        val drainToken = RenderServiceController.tryClaimDrainLoop(isFallback = false) ?: return

        drainJob = serviceScope.launch {
            try {
                while (true) {
                    val job = RenderServiceController.pollNextJob() ?: break

                    // Renew WakeLock before each clip so multi-clip screen-off batches never sleep
                    RenderServiceController.releaseSafeWakeLock(wakeLock)
                    wakeLock = RenderServiceController.acquireSafeWakeLock(this@SlowMoRenderService)

                    val jobToken = RenderServiceController.cancelCoordinator.tokenForJob(
                        job.jobId,
                        job.batchGeneration,
                    )
                    val snap = RenderServiceController.queueSnapshot.value
                    snap.activeProgress?.let { prog ->
                        scheduleProgressNotificationAsync(job, jobToken, prog, snap)
                    }

                    RenderServiceController.executeSingleJob(
                        appContext = applicationContext,
                        job = job,
                        onNotificationUpdate = { activeJob, activeToken, progress, currentSnap ->
                            scheduleProgressNotificationAsync(activeJob, activeToken, progress, currentSnap)
                        },
                    )
                }

                val batchCompleted = RenderServiceController.snapshotBatchCompletedIfNotCancelled()
                if (batchCompleted.size >= 2) {
                    PurrMoNotifications.postBatchAllDoneNotification(applicationContext, batchCompleted)
                }
                if (!RenderServiceController.hasQueuedOrActive() &&
                    RenderServiceController.renderState.value is RenderState.Rendering
                ) {
                    RenderServiceController.updateState(RenderState.Idle)
                }
            } finally {
                when (RenderServiceController.markDrainLoopStoppedAndCheckPending(drainToken)) {
                    DrainExitOutcome.STALE_LOOP -> Unit
                    DrainExitOutcome.RESTART_PENDING -> {
                        RenderServiceController.launchForegroundOrFallback(applicationContext)
                    }
                    DrainExitOutcome.IDLE -> {
                        finishServiceCleanly()
                    }
                }
            }
        }
    }

    /**
     * Offloads Binder IPC `NotificationManager.notify` calls onto [Dispatchers.IO] so the
     * dedicated EGL render thread is NEVER blocked while the phone is locked or in Doze.
     * Re-checks active/cancel state before launching and immediately before posting so a dying
     * audio/video thread can never resurrect an ongoing notification after Cancel.
     */
    private fun scheduleProgressNotificationAsync(
        job: QueuedRenderJob,
        jobCancelToken: AtomicBoolean?,
        progress: RenderProgress,
        snapshot: RenderQueueSnapshot,
    ) {
        if (!PurrMoNotifications.canPostNotifications(this)) return
        if (!RenderServiceController.shouldPostProgressNotification(job, jobCancelToken)) return
        if (notifUpdateJob?.isActive == true) return
        notifUpdateJob = notifScope.launch {
            runCatching {
                if (!RenderServiceController.shouldPostProgressNotification(job, jobCancelToken)) {
                    return@launch
                }
                val notif = PurrMoNotifications.buildProgressNotification(
                    context = this@SlowMoRenderService,
                    clipTitle = job.displayName,
                    progress = progress,
                    currentIndex = snapshot.currentBatchIndex,
                    totalInBatch = snapshot.batchTotalCount,
                    waitingCount = snapshot.pendingCount,
                )
                if (!RenderServiceController.shouldPostProgressNotification(job, jobCancelToken)) {
                    return@launch
                }
                PurrMoNotifications.notifySafely(
                    this@SlowMoRenderService,
                    PurrMoNotifications.NOTIFICATION_ID_PROGRESS,
                    notif,
                )
            }
        }
    }

    private fun startForegroundSafely(
        clipTitle: String,
        progress: RenderProgress,
        snapshot: RenderQueueSnapshot,
    ): Boolean {
        val notification = runCatching {
            PurrMoNotifications.buildProgressNotification(
                context = this,
                clipTitle = clipTitle,
                progress = progress,
                currentIndex = snapshot.currentBatchIndex.coerceAtLeast(1),
                totalInBatch = snapshot.batchTotalCount.coerceAtLeast(1),
                waitingCount = snapshot.pendingCount,
            )
        }.getOrElse {
            PurrMoNotifications.buildMinimalSafeProgressNotification(this)
        }

        val preferredType = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            }
            else -> 0
        }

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
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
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

    private fun stopUnpromotedService() {
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = null
        notifUpdateJob?.cancel()
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun finishServiceCleanly() {
        when (RenderServiceController.tryMarkServiceIdle(serviceToken)) {
            ServiceIdleOutcome.STALE_SERVICE,
            ServiceIdleOutcome.KEEP_ALIVE,
            -> return
            ServiceIdleOutcome.RESTART_PENDING -> {
                RenderServiceController.launchForegroundOrFallback(applicationContext)
                return
            }
            ServiceIdleOutcome.MARKED_IDLE -> Unit
        }
        serviceToken = 0L
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = null
        notifUpdateJob?.cancel()
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        PurrMoNotifications.cancelProgressNotification(this)
        stopSelf()
    }

    override fun onTimeout(startId: Int) {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        } else {
            0
        }
        handleForegroundTimeout(fgsType = fgsType)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout(fgsType = fgsType)
    }

    private fun handleForegroundTimeout(fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached (type=$fgsType); stopping cleanly.")
        drainJob?.cancel()
        notifUpdateJob?.cancel()
        RenderServiceController.abortBatchSynchronously(
            applicationContext,
            RenderState.Error("Background render reached the system time limit. Try shorter clips."),
        )
        finishServiceCleanly()
    }

    override fun onDestroy() {
        val currentServiceToken = serviceToken
        serviceToken = 0L
        when (RenderServiceController.onServiceDestroyed(currentServiceToken)) {
            ServiceDestroyOutcome.STALE_SERVICE,
            ServiceDestroyOutcome.KEEP_FALLBACK_ALIVE,
            -> Unit
            ServiceDestroyOutcome.RESTART_PENDING -> {
                RenderServiceController.launchForegroundOrFallback(applicationContext)
            }
            ServiceDestroyOutcome.CLEANUP_OR_ABORT -> {
                val currentState = RenderServiceController.renderState.value
                if (RenderServiceController.hasQueuedOrActive() || currentState is RenderState.Rendering) {
                    val terminal = when (currentState) {
                        is RenderState.Completed,
                        is RenderState.Error,
                        -> currentState
                        else -> RenderState.Idle
                    }
                    RenderServiceController.abortBatchSynchronously(applicationContext, terminal)
                } else {
                    PurrMoNotifications.cancelProgressNotification(applicationContext)
                }
            }
        }
        drainJob?.cancel()
        notifUpdateJob?.cancel()
        RenderServiceController.releaseSafeWakeLock(wakeLock)
        wakeLock = null
        serviceScope.cancel()
        notifScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SlowMoRenderService"
        const val ACTION_START_QUEUE = "com.example.action.START_SLOWMO_QUEUE"
        const val ACTION_REFRESH_QUEUE = "com.example.action.REFRESH_SLOWMO_QUEUE"
        const val ACTION_CANCEL_CURRENT = "com.example.action.CANCEL_CURRENT_SLOWMO"
        const val ACTION_CANCEL_ALL = "com.example.action.CANCEL_ALL_SLOWMO"
        const val EXTRA_CANCEL_GENERATION = "extra_cancel_generation"
        const val EXTRA_CANCEL_JOB_ID = "extra_cancel_job_id"
    }
}
