package com.example.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.example.data.SlowMoClipEntity
import com.example.engine.GpuThermalMode
import com.example.engine.OutputQualityPreset
import com.example.engine.RenderEngineMode
import com.example.engine.RenderProgress
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Immutable snapshot of a user-configured slow-motion render job so queuing multiple clips (or
 * different trims/speeds/qualities of the same video) never mutates jobs waiting in the queue.
 */
data class QueuedRenderJob(
    val jobId: Long,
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
    val batchGeneration: Long = 0L,
) {
    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)

    val projectedOutputDurationMs: Long
        get() = (trimmedDurationMs / speedPreset.factor).toLong()

    val targetFpsDisplayLabel: String
        get() = if (targetFpsPreset == TargetFpsPreset.CUSTOM && customTargetFps != null) {
            "${TargetFpsPreset.clampCustomFps(customTargetFps)} fps"
        } else {
            targetFpsPreset.displayName
        }
}

data class RenderQueueSnapshot(
    val activeJob: QueuedRenderJob? = null,
    val activeProgress: RenderProgress? = null,
    val queuedJobs: List<QueuedRenderJob> = emptyList(),
    val completedInBatch: List<SlowMoClipEntity> = emptyList(),
    val batchTotalCount: Int = 0,
) {
    val isActive: Boolean
        get() = activeJob != null

    val pendingCount: Int
        get() = queuedJobs.size

    val totalRemainingCount: Int
        get() = (if (activeJob != null) 1 else 0) + queuedJobs.size

    val currentBatchIndex: Int
        get() = if (activeJob != null) {
            (completedInBatch.size + 1).coerceAtMost(batchTotalCount.coerceAtLeast(1))
        } else {
            completedInBatch.size
        }
}

data class EnqueueOutcome(
    val jobId: Long,
    val startedImmediately: Boolean,
    val queuePosition: Int,
)

enum class CancelCurrentOutcome {
    NO_ACTIVE_JOB,
    CANCELLING_SINGLE,
    CANCELLING_ADVANCING_QUEUE,
}

/**
 * Pure-Kotlin coordinator providing isolated per-job cancellation tokens and monotonic batch
 * generations so:
 * - Cancelling one job never leaks into or gets cleared by another queued job.
 * - Cancelling a batch permanently invalidates all older jobs' progress callbacks, DB inserts,
 *   and notification updates even while a blocking audio/video codec finishes unwinding.
 * - Starting a brand-new batch while an old batch is unwinding runs cleanly on a new generation.
 */
class RenderCancelCoordinator {
    private val lock = Any()
    private var currentGeneration: Long = 0L
    private var cancelledThroughGeneration: Long = 0L
    private val jobTokens: MutableMap<Long, AtomicBoolean> = mutableMapOf()
    private val jobGenerations: MutableMap<Long, Long> = mutableMapOf()

    fun beginNewBatch(): Long = synchronized(lock) {
        currentGeneration += 1L
        currentGeneration
    }

    fun currentOrStartGeneration(): Long = synchronized(lock) {
        if (currentGeneration <= cancelledThroughGeneration) {
            currentGeneration += 1L
        }
        currentGeneration
    }

    fun registerJob(jobId: Long, batchGeneration: Long): AtomicBoolean = synchronized(lock) {
        jobGenerations[jobId] = batchGeneration
        val existing = jobTokens[jobId]
        if (existing != null) {
            if (batchGeneration <= cancelledThroughGeneration) {
                existing.set(true)
            }
            existing
        } else {
            AtomicBoolean(batchGeneration <= cancelledThroughGeneration).also {
                jobTokens[jobId] = it
            }
        }
    }

    fun tokenForJob(jobId: Long, batchGeneration: Long): AtomicBoolean =
        registerJob(jobId, batchGeneration)

    fun cancelJob(jobId: Long) {
        synchronized(lock) {
            val token = jobTokens.getOrPut(jobId) { AtomicBoolean(false) }
            token.set(true)
        }
    }

    fun cancelAll(activeJobId: Long? = null): Long = synchronized(lock) {
        cancelledThroughGeneration = maxOf(cancelledThroughGeneration, currentGeneration)
        if (activeJobId != null) {
            jobTokens.getOrPut(activeJobId) { AtomicBoolean(false) }.set(true)
        }
        jobTokens.values.forEach { it.set(true) }
        cancelledThroughGeneration
    }

    fun isBatchCancelled(batchGeneration: Long): Boolean = synchronized(lock) {
        batchGeneration <= cancelledThroughGeneration
    }

    fun isCurrentBatchCancelled(): Boolean = synchronized(lock) {
        currentGeneration <= cancelledThroughGeneration
    }

    fun currentBatchGeneration(): Long = synchronized(lock) {
        currentGeneration
    }

    /**
     * Returns true when a cancel-all intent should abort the current batch.
     * Negative generation means an untagged external trigger (e.g., notification Cancel button)
     * that should always cancel whatever batch is currently active.
     */
    fun shouldAbortBatchForGeneration(targetGeneration: Long): Boolean = synchronized(lock) {
        targetGeneration < 0L || targetGeneration >= currentGeneration
    }

    fun isJobCancelled(
        jobId: Long,
        batchGeneration: Long,
        token: AtomicBoolean? = null,
    ): Boolean = synchronized(lock) {
        batchGeneration <= cancelledThroughGeneration ||
            token?.get() == true ||
            jobTokens[jobId]?.get() == true
    }

    fun shouldAcceptProgress(
        jobId: Long,
        batchGeneration: Long,
        activeJobId: Long?,
        token: AtomicBoolean? = null,
    ): Boolean = synchronized(lock) {
        activeJobId == jobId &&
            batchGeneration > cancelledThroughGeneration &&
            token?.get() != true &&
            jobTokens[jobId]?.get() != true
    }

    fun shouldCommitJobOutput(
        jobId: Long,
        batchGeneration: Long,
        token: AtomicBoolean? = null,
    ): Boolean = !isJobCancelled(jobId, batchGeneration, token)

    fun shouldPostProgressNotification(
        isServiceActive: Boolean,
        jobId: Long,
        batchGeneration: Long,
        activeJobId: Long?,
        token: AtomicBoolean? = null,
    ): Boolean = isServiceActive && shouldAcceptProgress(jobId, batchGeneration, activeJobId, token)

    fun releaseJob(jobId: Long) {
        synchronized(lock) {
            jobTokens.remove(jobId)
            jobGenerations.remove(jobId)
        }
    }
}

/**
 * Pure, deterministic helper for mapping a "Cancel Current" click to UI feedback outcome.
 */
fun resolveCancelCurrentOutcome(
    hasActiveJob: Boolean,
    pendingCount: Int,
): CancelCurrentOutcome = when {
    !hasActiveJob -> CancelCurrentOutcome.NO_ACTIVE_JOB
    pendingCount > 0 -> CancelCurrentOutcome.CANCELLING_ADVANCING_QUEUE
    else -> CancelCurrentOutcome.CANCELLING_SINGLE
}

enum class DrainExitOutcome {
    STALE_LOOP,
    IDLE,
    RESTART_PENDING,
}

enum class ServiceIdleOutcome {
    STALE_SERVICE,
    KEEP_ALIVE,
    RESTART_PENDING,
    MARKED_IDLE,
}

enum class ServiceDestroyOutcome {
    STALE_SERVICE,
    KEEP_FALLBACK_ALIVE,
    RESTART_PENDING,
    CLEANUP_OR_ABORT,
}

/**
 * Pure-Kotlin ownership coordinator guaranteeing that stale unwinding drain loops and dying
 * foreground service instances can never clobber a freshly restarted service or drain loop.
 */
class DrainOwnershipCoordinator {
    private var nextDrainToken: Long = 1L
    private var activeDrainToken: Long = 0L
    private var activeDrainIsFallback: Boolean = false
    private var nextServiceToken: Long = 1L
    private var activeServiceToken: Long = 0L

    fun claimService(currentInstanceToken: Long): Long {
        if (currentInstanceToken != 0L && currentInstanceToken == activeServiceToken) {
            return currentInstanceToken
        }
        val token = nextServiceToken++
        activeServiceToken = token
        return token
    }

    fun isServiceActive(): Boolean = activeServiceToken != 0L

    fun isDrainRunning(): Boolean = activeDrainToken != 0L

    fun tryClaimDrain(isFallback: Boolean): Long? {
        if (activeDrainToken != 0L) return null
        val token = nextDrainToken++
        activeDrainToken = token
        activeDrainIsFallback = isFallback
        return token
    }

    fun exitDrain(token: Long, hasUncancelledPending: Boolean): DrainExitOutcome {
        if (token == 0L || activeDrainToken != token) {
            return DrainExitOutcome.STALE_LOOP
        }
        activeDrainToken = 0L
        activeDrainIsFallback = false
        return if (hasUncancelledPending) {
            DrainExitOutcome.RESTART_PENDING
        } else {
            DrainExitOutcome.IDLE
        }
    }

    fun tryMarkServiceIdle(
        serviceToken: Long,
        hasActiveJob: Boolean,
        hasUncancelledPending: Boolean,
    ): ServiceIdleOutcome {
        if (serviceToken == 0L && activeServiceToken != 0L) {
            return ServiceIdleOutcome.STALE_SERVICE
        }
        if (serviceToken != 0L && activeServiceToken != serviceToken) {
            return ServiceIdleOutcome.STALE_SERVICE
        }
        if (hasUncancelledPending) {
            return if (activeDrainToken == 0L) {
                ServiceIdleOutcome.RESTART_PENDING
            } else {
                ServiceIdleOutcome.KEEP_ALIVE
            }
        }
        if (hasActiveJob) {
            return ServiceIdleOutcome.KEEP_ALIVE
        }
        activeServiceToken = 0L
        return ServiceIdleOutcome.MARKED_IDLE
    }

    fun onServiceDestroyed(
        serviceToken: Long,
        hasActiveFallbackDrain: Boolean,
        hasUncancelledPending: Boolean,
    ): ServiceDestroyOutcome {
        if (serviceToken == 0L && activeServiceToken != 0L) {
            return ServiceDestroyOutcome.STALE_SERVICE
        }
        if (activeServiceToken != 0L && activeServiceToken != serviceToken) {
            return ServiceDestroyOutcome.STALE_SERVICE
        }
        activeServiceToken = 0L
        if (hasActiveFallbackDrain || activeDrainIsFallback) {
            return ServiceDestroyOutcome.KEEP_FALLBACK_ALIVE
        }
        activeDrainToken = 0L
        activeDrainIsFallback = false
        return if (hasUncancelledPending) {
            ServiceDestroyOutcome.RESTART_PENDING
        } else {
            ServiceDestroyOutcome.CLEANUP_OR_ABORT
        }
    }
}

/**
 * Pure, deterministic list operations for editing the PurrMo render queue priority.
 */
object RenderQueueOperations {

    fun <T> moveUp(list: List<T>, predicate: (T) -> Boolean): List<T> {
        val index = list.indexOfFirst(predicate)
        if (index <= 0) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(index - 1, item)
        return mutable
    }

    fun <T> moveDown(list: List<T>, predicate: (T) -> Boolean): List<T> {
        val index = list.indexOfFirst(predicate)
        if (index < 0 || index >= list.lastIndex) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(index + 1, item)
        return mutable
    }

    fun <T> moveToTop(list: List<T>, predicate: (T) -> Boolean): List<T> {
        val index = list.indexOfFirst(predicate)
        if (index <= 0) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(0, item)
        return mutable
    }

    fun <T> removeMatching(list: List<T>, predicate: (T) -> Boolean): List<T> {
        val index = list.indexOfFirst(predicate)
        if (index < 0) return list
        return list.filterIndexed { i, _ -> i != index }
    }
}

/**
 * Play-Policy-safe helper for checking whether OEM battery optimization may throttle PurrMo when
 * the screen turns off, and opening standard system Settings so the user can allow Unrestricted mode.
 */
object BatteryOptimizationHelper {

    fun isBatteryUnrestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
    }

    fun openBatterySettings(context: Context) {
        val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val batteryListIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Prefer PurrMo's direct App Info page (where "Battery -> Unrestricted" is 1 tap away on
        // Android 12–16, Samsung OneUI, Xiaomi HyperOS, OnePlus ColorOS), with fallback to battery list.
        val opened = runCatching {
            context.startActivity(appDetailsIntent)
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching { context.startActivity(batteryListIntent) }
        }
    }
}
