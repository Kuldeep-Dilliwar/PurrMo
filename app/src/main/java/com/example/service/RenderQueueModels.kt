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
