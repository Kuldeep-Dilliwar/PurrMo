package com.example.engine

import android.graphics.Bitmap
import android.net.Uri

enum class SpeedPreset(
    val factor: Float,
    val label: String,
    val multiplierText: String,
    val intermediateFrames: Int,
) {
    HALF(factor = 0.5f, label = "0.5x", multiplierText = "2× slower", intermediateFrames = 1),
    QUARTER(factor = 0.25f, label = "0.25x", multiplierText = "4× slower", intermediateFrames = 3),
    EIGHTH(factor = 0.125f, label = "0.125x", multiplierText = "8× slower", intermediateFrames = 7);

    companion object {
        fun fromFactor(factor: Float): SpeedPreset =
            entries.minByOrNull { kotlin.math.abs(it.factor - factor) } ?: QUARTER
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

data class VideoMetadata(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val fps: Int,
    val hasAudio: Boolean,
    val filmstripThumbnails: List<Bitmap> = emptyList(),
) {
    val displayWidth: Int get() = if (rotation == 90 || rotation == 270) height else width
    val displayHeight: Int get() = if (rotation == 90 || rotation == 270) width else height
}

data class RenderProgress(
    val fraction: Float,
    val currentSourceFrame: Int,
    val estimatedSourceFrames: Int,
    val generatedOutputFrames: Int,
    val stageLabel: String,
)

data class RenderResult(
    val outputFilePath: String,
    val thumbnailPath: String,
    val outputWidth: Int,
    val outputHeight: Int,
    val fps: Int,
    val originalTrimDurationMs: Long,
    val outputDurationMs: Long,
    val totalOutputFrames: Int,
)
