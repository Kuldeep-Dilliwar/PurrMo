package com.example.engine

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Formatted render telemetry for displaying a clip's processing speed, total render duration,
 * and total output frames across both My PurrMo Clips cards and the Clip Preview modal.
 */
data class ClipBenchmarkStats(
    val avgSpeedLabel: String,
    val elapsedLabel: String,
    val framesLabel: String,
    val framesCompactLabel: String,
    val compactSummary: String,
)

/**
 * Pure-Kotlin formatter for per-clip render performance metrics.
 * Gracefully returns `null` for legacy clips created before render telemetry was persisted.
 */
object ClipBenchmarkFormatter {

    fun format(
        averageRenderFps: Float,
        renderElapsedMs: Long,
        totalRenderedFrames: Int,
    ): ClipBenchmarkStats? {
        val safeFps = if (averageRenderFps.isFinite() && averageRenderFps >= 0.05f) {
            averageRenderFps
        } else {
            0f
        }
        val safeElapsedMs = renderElapsedMs.coerceAtLeast(0L)
        val safeFrames = totalRenderedFrames.coerceAtLeast(0)

        if (safeFps == 0f && safeElapsedMs == 0L && safeFrames == 0) {
            return null
        }

        val derivedFps = when {
            safeFps > 0f -> safeFps
            safeFrames > 0 && safeElapsedMs > 0L -> safeFrames.toFloat() / (safeElapsedMs / 1000f)
            else -> 0f
        }

        val speedLabel = if (derivedFps >= 0.05f) formatAvgSpeed(derivedFps) else "—"
        val elapsedLabel = if (safeElapsedMs > 0L) formatElapsed(safeElapsedMs) else "—"
        val framesLabel = if (safeFrames > 0) formatFrameCount(safeFrames) else "—"
        val framesCompact = if (safeFrames > 0) formatFrameCountCompact(safeFrames) else "—"

        val parts = buildList {
            if (derivedFps >= 0.05f) add(speedLabel)
            if (safeElapsedMs > 0L) add(elapsedLabel)
            if (safeFrames > 0) add(framesCompact)
        }
        if (parts.isEmpty()) return null

        return ClipBenchmarkStats(
            avgSpeedLabel = speedLabel,
            elapsedLabel = elapsedLabel,
            framesLabel = framesLabel,
            framesCompactLabel = framesCompact,
            compactSummary = parts.joinToString(" · "),
        )
    }

    fun formatAvgSpeed(fps: Float): String {
        val safe = if (fps.isFinite()) fps.coerceAtLeast(0f) else 0f
        return String.format(Locale.US, "%.1f fps", safe)
    }

    fun formatElapsed(elapsedMs: Long): String {
        val clampedMs = elapsedMs.coerceAtLeast(100L)
        val totalTenths = (clampedMs / 100.0).roundToLong().coerceAtLeast(1L)
        if (totalTenths < 600L) {
            val seconds = totalTenths / 10.0
            return String.format(Locale.US, "%.1fs", seconds)
        }
        val totalSeconds = (clampedMs / 1000.0).roundToLong()
        val minutes = totalSeconds / 60L
        val remSeconds = totalSeconds % 60L
        return if (minutes < 60L) {
            String.format(Locale.US, "%dm %02ds", minutes, remSeconds)
        } else {
            val hours = minutes / 60L
            val remMinutes = minutes % 60L
            String.format(Locale.US, "%dh %02dm", hours, remMinutes)
        }
    }

    fun formatFrameCount(frames: Int): String {
        val safe = frames.coerceAtLeast(0)
        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(safe)
        return if (safe == 1) "$formatted frame" else "$formatted frames"
    }

    fun formatFrameCountCompact(frames: Int): String {
        val safe = frames.coerceAtLeast(0)
        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(safe)
        return "${formatted}f"
    }
}
