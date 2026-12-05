package com.example.engine

import android.graphics.Bitmap
import android.net.Uri
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class SpeedPreset(
    val factor: Float,
    val label: String,
    val multiplierText: String,
    val intermediateFrames: Int,
) {
    NORMAL_BOOST(factor = 1.0f, label = "1x", multiplierText = "FPS Boost", intermediateFrames = 0),
    HALF(factor = 0.5f, label = "0.5x", multiplierText = "2× slower", intermediateFrames = 1),
    QUARTER(factor = 0.25f, label = "0.25x", multiplierText = "4× slower", intermediateFrames = 3),
    EIGHTH(factor = 0.125f, label = "0.125x", multiplierText = "8× slower", intermediateFrames = 7);

    val isFpsBoostOnly: Boolean
        get() = this == NORMAL_BOOST

    companion object {
        fun fromFactor(factor: Float): SpeedPreset =
            entries.minByOrNull { kotlin.math.abs(it.factor - factor) } ?: QUARTER

        fun badgeLabelForClip(speedFactor: Float, fps: Int): String {
            val preset = fromFactor(speedFactor)
            return if (preset.isFpsBoostOnly) "${fps}fps" else preset.label
        }
    }
}

/**
 * User-selectable target output frame-rate preset.
 * Powers both 1× FPS Boost (e.g. 30 → 60/120 fps at normal speed) and high-FPS slow motion.
 */
enum class TargetFpsPreset(
    val targetFps: Int?,
    val displayName: String,
    val cuteHint: String,
) {
    MATCH_SOURCE(
        targetFps = null,
        displayName = "Match",
        cuteHint = "Native FPS",
    ),
    FPS_60(
        targetFps = 60,
        displayName = "60 fps",
        cuteHint = "Silky",
    ),
    FPS_120(
        targetFps = 120,
        displayName = "120 fps",
        cuteHint = "Purr",
    ),
    FPS_240(
        targetFps = 240,
        displayName = "240 fps",
        cuteHint = "Zoomies",
    ),
    CUSTOM(
        targetFps = null,
        displayName = "Custom",
        cuteHint = "Any Hz",
    );

    fun resolveTargetFps(
        sourceFps: Int,
        maxHardwareFps: Int = MAX_CUSTOM_FPS,
        customTargetFps: Int? = null,
    ): Int {
        val safeSource = sourceFps.coerceIn(MIN_CUSTOM_FPS, MAX_CUSTOM_FPS)
        val desired = when (this) {
            MATCH_SOURCE -> safeSource
            CUSTOM -> clampCustomFps(customTargetFps ?: DEFAULT_CUSTOM_FPS)
            else -> targetFps ?: safeSource
        }
        return desired.coerceIn(MIN_CUSTOM_FPS, maxHardwareFps.coerceAtLeast(30))
    }

    companion object {
        const val MIN_CUSTOM_FPS = 15
        const val MAX_CUSTOM_FPS = 240
        const val DEFAULT_CUSTOM_FPS = 90
        val QUICK_CUSTOM_FPS_PRESETS: List<Int> = listOf(48, 72, 90, 144, 165)

        fun clampCustomFps(fps: Int): Int = fps.coerceIn(MIN_CUSTOM_FPS, MAX_CUSTOM_FPS)

        fun parseCustomFpsInput(raw: String): Int? =
            raw.trim().toIntOrNull()?.let { clampCustomFps(it) }
    }
}

enum class SmoothnessPreset(
    val displayName: String,
    val maxFlowDimension: Int,
    val pyramidLevels: Int,
    val patchRadius: Int,
    val iterationsPerLevel: Int,
    val smoothingPasses: Int,
) {
    FAST(
        displayName = "Fast",
        maxFlowDimension = 144,
        pyramidLevels = 3,
        patchRadius = 3,
        iterationsPerLevel = 2,
        smoothingPasses = 1,
    ),
    BALANCED(
        displayName = "Balanced",
        maxFlowDimension = 208,
        pyramidLevels = 3,
        patchRadius = 4,
        iterationsPerLevel = 3,
        smoothingPasses = 2,
    ),
    SILKY(
        displayName = "Silky",
        maxFlowDimension = 288,
        pyramidLevels = 4,
        patchRadius = 4,
        iterationsPerLevel = 4,
        smoothingPasses = 3,
    ),
}

/**
 * User-selectable output resolution & bitrate tier.
 * Defaults to [ORIGINAL] so HD/4K videos keep their full native resolution and sharp quality.
 */
enum class OutputQualityPreset(
    val displayName: String,
    val shortHint: String,
    val maxLongSide: Int?,
    val bitsPerPixelFactor: Double,
    val minBitRate: Int,
    val maxBitRate: Int,
) {
    COMPACT(
        displayName = "Compact",
        shortHint = "720p · Light",
        maxLongSide = 720,
        bitsPerPixelFactor = 0.17,
        minBitRate = 2_000_000,
        maxBitRate = 8_000_000,
    ),
    FULL_HD(
        displayName = "Full HD",
        shortHint = "Up to 1080p",
        maxLongSide = 1920,
        bitsPerPixelFactor = 0.24,
        minBitRate = 4_000_000,
        maxBitRate = 20_000_000,
    ),
    ORIGINAL(
        displayName = "Original",
        shortHint = "Native Res",
        maxLongSide = null,
        bitsPerPixelFactor = 0.30,
        minBitRate = 5_000_000,
        maxBitRate = 80_000_000,
    ),
}

/**
 * User-selectable optical-flow & rendering engine mode.
 * - [HYBRID_CPU_GPU]: Multi-core DIS patch optical flow + GLES 3.0 GPU warp (cooler & super stable).
 * - [ZERO_COPY_GPU]: 100% on-GPU SurfaceTexture OES Lucas-Kanade optical flow & warp (fastest pure GPU).
 */
enum class RenderEngineMode(
    val displayName: String,
    val shortHint: String,
    val shortBadge: String,
) {
    HYBRID_CPU_GPU(
        displayName = "Hybrid (CPU+GPU)",
        shortHint = "DIS Flow · Cooler",
        shortBadge = "Hybrid",
    ),
    ZERO_COPY_GPU(
        displayName = "Zero-Copy (GPU)",
        shortHint = "100% GPU · Fast",
        shortBadge = "Zero-Copy",
    );

    companion object {
        fun fromStorageKey(key: String?): RenderEngineMode =
            entries.firstOrNull { it.name == key } ?: HYBRID_CPU_GPU
    }
}

/**
 * Thermal pacing profile for [RenderEngineMode.ZERO_COPY_GPU].
 * Never reduces video resolution or FPS — only paces GPU shader bursts when the phone warms up.
 */
enum class GpuThermalMode(
    val displayName: String,
    val shortHint: String,
) {
    SMART_THERMAL(
        displayName = "Smart Thermal",
        shortHint = "Cooler · Adaptive",
    ),
    UNCAPPED(
        displayName = "Uncapped",
        shortHint = "Max Speed · Full GPU",
    );

    companion object {
        fun fromStorageKey(key: String?): GpuThermalMode =
            entries.firstOrNull { it.name == key } ?: SMART_THERMAL
    }
}

/**
 * Pure resolution and bitrate calculator shared by both the Studio live preview badge and
 * [SlowMoVideoProcessor] encoder configuration.
 */
object OutputResolutionHelper {

    fun resolveWorkingDimensions(
        rawWidth: Int,
        rawHeight: Int,
        preset: OutputQualityPreset,
        alignment: Int = 2,
        maxHardwareLongSide: Int = Int.MAX_VALUE,
    ): Pair<Int, Int> {
        val safeRawW = rawWidth.coerceAtLeast(64)
        val safeRawH = rawHeight.coerceAtLeast(64)
        val safeAlign = alignment.coerceAtLeast(2).let { if (it % 2 == 0) it else it + 1 }

        val effectiveCap = min(preset.maxLongSide ?: Int.MAX_VALUE, maxHardwareLongSide)
        val rawLongSide = max(safeRawW, safeRawH)
        val scale = if (rawLongSide > effectiveCap) {
            effectiveCap.toFloat() / rawLongSide.toFloat()
        } else {
            1f // Never upscale beyond the source resolution
        }

        val w = alignDownOrNearest(
            value = (safeRawW * scale).roundToInt(),
            alignment = safeAlign,
            maxAllowed = effectiveCap,
        ).coerceAtLeast(64)
        val h = alignDownOrNearest(
            value = (safeRawH * scale).roundToInt(),
            alignment = safeAlign,
            maxAllowed = effectiveCap,
        ).coerceAtLeast(64)

        return w to h
    }

    fun resolveDisplayDimensions(
        rawWidth: Int,
        rawHeight: Int,
        rotation: Int,
        preset: OutputQualityPreset,
    ): Pair<Int, Int> {
        val (workW, workH) = resolveWorkingDimensions(rawWidth, rawHeight, preset, alignment = 2)
        return if (rotation == 90 || rotation == 270) workH to workW else workW to workH
    }

    fun resolveTargetBitRate(
        width: Int,
        height: Int,
        fps: Int,
        preset: OutputQualityPreset,
        sourceBitRate: Int? = null,
    ): Int {
        val safeFps = fps.coerceIn(15, 240)
        val computed = (width.toLong() * height.toLong() * safeFps.toLong() * preset.bitsPerPixelFactor)
            .roundToLong()

        val target = if (preset == OutputQualityPreset.ORIGINAL && sourceBitRate != null && sourceBitRate > 0) {
            // Preserve crisp original source fidelity (with gentle headroom for newly warped frames)
            max(computed, (sourceBitRate.toLong() * 115L) / 100L)
        } else {
            computed
        }

        return target.coerceIn(preset.minBitRate.toLong(), preset.maxBitRate.toLong()).toInt()
    }

    private fun alignDownOrNearest(value: Int, alignment: Int, maxAllowed: Int): Int {
        val nearest = ((value + alignment / 2) / alignment) * alignment
        return if (nearest <= maxAllowed) {
            nearest
        } else {
            (value / alignment) * alignment
        }
    }
}

data class MediaTrackInfo(
    val trackIndex: Int,
    val mimeType: String,
    val languageIso3: String,
    val languageBadge: String?,
    val displayLabel: String,
    val isSubtitle: Boolean,
    val trackName: String? = null,
    val languageBcp47: String? = null,
)

data class VideoMetadata(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val fps: Int,
    val hasAudio: Boolean,
    val audioTracks: List<MediaTrackInfo> = emptyList(),
    val subtitleTracks: List<MediaTrackInfo> = emptyList(),
    val bitmapSubtitleCount: Int = 0,
    val filmstripThumbnails: List<Bitmap> = emptyList(),
) {
    val displayWidth: Int get() = if (rotation == 90 || rotation == 270) height else width
    val displayHeight: Int get() = if (rotation == 90 || rotation == 270) width else height
    val hasSubtitles: Boolean get() = subtitleTracks.isNotEmpty()
}

data class RenderProgress(
    val fraction: Float,
    val currentSourceFrame: Int,
    val estimatedSourceFrames: Int,
    val generatedOutputFrames: Int,
    val stageLabel: String,
    val currentFps: Float = 0f,
    val elapsedMs: Long = 0L,
    val estimatedRemainingMs: Long? = null,
)

data class RenderResult(
    val outputFilePath: String,
    val thumbnailPath: String,
    val outputWidth: Int,
    val outputHeight: Int,
    val fps: Int,
    val requestedFps: Int = fps,
    val originalTrimDurationMs: Long,
    val outputDurationMs: Long,
    val totalOutputFrames: Int,
    val renderElapsedMs: Long = 0L,
    val averageRenderFps: Float = 0f,
    val wasAudioDropped: Boolean = false,
) {
    val wasFpsHardwareCapped: Boolean
        get() = requestedFps > fps
}
