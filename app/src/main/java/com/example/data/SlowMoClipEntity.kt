package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "slow_mo_clips")
data class SlowMoClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val filePath: String,
    val thumbnailPath: String,
    val speedFactor: Float,
    val qualityPreset: String,
    val originalDurationMs: Long,
    val outputDurationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val savedToGallery: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val renderElapsedMs: Long = 0L,
    val averageRenderFps: Float = 0f,
    val totalRenderedFrames: Int = 0,
)
