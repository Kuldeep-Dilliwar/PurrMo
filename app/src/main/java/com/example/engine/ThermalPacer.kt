package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.opengl.GLES30
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Normalized device thermal state used by [ThermalPacingPolicy] to keep Zero-Copy GPU renders
 * comfortable without lowering resolution, bitrate, or target FPS.
 */
enum class ThermalSeverity {
    COOL,
    WARM,
    HOT,
    VERY_HOT,
}

/**
 * Pure Kotlin thermal pacing calculator (100% JVM-testable without Android framework mocks).
 */
object ThermalPacingPolicy {

    /**
     * Maps Android 10+ `PowerManager.THERMAL_STATUS_*` integer values to [ThermalSeverity]:
     * - `0` (`THERMAL_STATUS_NONE`) -> [ThermalSeverity.COOL]
     * - `1` (`THERMAL_STATUS_LIGHT`) -> [ThermalSeverity.WARM]
     * - `2` (`THERMAL_STATUS_MODERATE`) -> [ThermalSeverity.HOT]
     * - `>= 3` (`SEVERE` / `CRITICAL` / `EMERGENCY` / `SHUTDOWN`) -> [ThermalSeverity.VERY_HOT]
     */
    fun fromPowerManagerStatus(status: Int): ThermalSeverity = when {
        status <= 0 -> ThermalSeverity.COOL
        status == 1 -> ThermalSeverity.WARM
        status == 2 -> ThermalSeverity.HOT
        else -> ThermalSeverity.VERY_HOT
    }

    /**
     * Maps Android `BatteryManager.EXTRA_TEMPERATURE` (in tenths of °C, e.g. `380` = 38.0°C)
     * to [ThermalSeverity] for Android 7–9 devices where `PowerManager.getCurrentThermalStatus()`
     * is unavailable.
     */
    fun fromBatteryTempTenthsC(tenthsC: Int): ThermalSeverity = when {
        tenthsC < 370 -> ThermalSeverity.COOL
        tenthsC < 395 -> ThermalSeverity.WARM
        tenthsC < 420 -> ThermalSeverity.HOT
        else -> ThermalSeverity.VERY_HOT
    }

    /**
     * Computes the inter-frame GPU breather pause (in milliseconds) after a source frame completes.
     * - [GpuThermalMode.UNCAPPED]: always `0 ms` for maximum sustained speed.
     * - [GpuThermalMode.SMART_THERMAL]: tiny 2 ms anti-spike breather every 4th frame when cool,
     *   scaling gently up to 8 / 22 / 48 ms as the phone warms up.
     */
    fun computeBreatherMs(
        mode: GpuThermalMode,
        severity: ThermalSeverity,
        sourceFrameIndex: Int,
    ): Long {
        if (mode == GpuThermalMode.UNCAPPED) return 0L
        return when (severity) {
            ThermalSeverity.COOL -> if (sourceFrameIndex > 0 && sourceFrameIndex % 4 == 0) 2L else 0L
            ThermalSeverity.WARM -> 8L
            ThermalSeverity.HOT -> 22L
            ThermalSeverity.VERY_HOT -> 48L
        }
    }

    /**
     * Returns `true` when Smart Thermal is actively throttling to cool a hot phone so the live
     * render status can show a reassuring cooling hint.
     */
    fun isActivelyCooling(mode: GpuThermalMode, severity: ThermalSeverity): Boolean =
        mode == GpuThermalMode.SMART_THERMAL &&
            (severity == ThermalSeverity.HOT || severity == ThermalSeverity.VERY_HOT)
}

/**
 * Zero-permission on-device thermal monitor & cooperative GPU breather for [ZeroCopyGpuEngine].
 * Samples thermal status at most once every 500 ms so monitoring adds zero rendering overhead.
 */
class ZeroCopyThermalMonitor(
    context: Context,
    val mode: GpuThermalMode,
) {
    private val appContext = context.applicationContext
    private val powerManager: PowerManager? = runCatching {
        appContext.getSystemService(PowerManager::class.java)
    }.getOrNull()

    private var lastSampleElapsedMs: Long = -SAMPLE_INTERVAL_MS
    private var cachedSeverity: ThermalSeverity = ThermalSeverity.COOL

    val currentSeverity: ThermalSeverity
        get() = cachedSeverity

    /**
     * Flushes queued GPU commands and applies an adaptive, cooperatively-cancellable breather
     * pause when [mode] is [GpuThermalMode.SMART_THERMAL].
     *
     * @return `true` if Smart Thermal is currently actively cooling a hot device.
     */
    fun paceAfterSourceFrame(
        sourceFrameIndex: Int,
        isCancelled: AtomicBoolean,
    ): Boolean {
        if (mode == GpuThermalMode.UNCAPPED) return false

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastSampleElapsedMs >= SAMPLE_INTERVAL_MS) {
            cachedSeverity = readDeviceThermalSeverity()
            lastSampleElapsedMs = nowMs
        }

        val breatherMs = ThermalPacingPolicy.computeBreatherMs(
            mode = mode,
            severity = cachedSeverity,
            sourceFrameIndex = sourceFrameIndex,
        )
        if (breatherMs > 0L) {
            // Flush queued GPU shader work before pausing so the GPU rail can actually drop load
            runCatching { GLES30.glFlush() }
            var remainingMs = breatherMs
            while (remainingMs > 0L) {
                if (isCancelled.get()) throw RenderCancelledException()
                val slice = remainingMs.coerceAtMost(10L)
                try {
                    Thread.sleep(slice)
                } catch (_: InterruptedException) {
                    if (isCancelled.get()) throw RenderCancelledException()
                    break
                }
                remainingMs -= slice
            }
        }
        return ThermalPacingPolicy.isActivelyCooling(mode, cachedSeverity)
    }

    private fun readDeviceThermalSeverity(): ThermalSeverity {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val status = runCatching { powerManager?.currentThermalStatus }.getOrNull()
            if (status != null) {
                return ThermalPacingPolicy.fromPowerManagerStatus(status)
            }
        }
        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tenthsC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        return ThermalPacingPolicy.fromBatteryTempTenthsC(tenthsC)
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 500L
    }
}
