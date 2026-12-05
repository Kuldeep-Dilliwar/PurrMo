package com.example

import com.example.data.PurrMoDatabase
import com.example.data.SlowMoClipEntity
import com.example.engine.ClipBenchmarkFormatter
import com.example.ui.input.StudioShortcutResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipBenchmarkFormatterTest {

    @Test
    fun `legacy clips with zero telemetry return null`() {
        val stats = ClipBenchmarkFormatter.format(
            averageRenderFps = 0f,
            renderElapsedMs = 0L,
            totalRenderedFrames = 0,
        )
        assertNull(stats)
    }

    @Test
    fun `formats typical clip speed elapsed time and frame count`() {
        val stats = ClipBenchmarkFormatter.format(
            averageRenderFps = 42.54f,
            renderElapsedMs = 8_420L,
            totalRenderedFrames = 357,
        )
        assertNotNull(stats)
        assertEquals("42.5 fps", stats!!.avgSpeedLabel)
        assertEquals("8.4s", stats.elapsedLabel)
        assertEquals("357 frames", stats.framesLabel)
        assertEquals("357f", stats.framesCompactLabel)
        assertEquals("42.5 fps · 8.4s · 357f", stats.compactSummary)
    }

    @Test
    fun `formats long multi-minute renders and grouped frame counts cleanly`() {
        val stats = ClipBenchmarkFormatter.format(
            averageRenderFps = 18.2f,
            renderElapsedMs = 72_000L,
            totalRenderedFrames = 1_310,
        )
        assertNotNull(stats)
        assertEquals("18.2 fps", stats!!.avgSpeedLabel)
        assertEquals("1m 12s", stats.elapsedLabel)
        assertEquals("1,310 frames", stats.framesLabel)
        assertEquals("1,310f", stats.framesCompactLabel)
        assertEquals("18.2 fps · 1m 12s · 1,310f", stats.compactSummary)
    }

    @Test
    fun `formats sub-second and single-frame edge cases without NaN or zero division`() {
        val stats = ClipBenchmarkFormatter.format(
            averageRenderFps = Float.NaN,
            renderElapsedMs = 250L,
            totalRenderedFrames = 1,
        )
        assertNotNull(stats)
        assertEquals("4.0 fps", stats!!.avgSpeedLabel)
        assertEquals("0.3s", stats.elapsedLabel)
        assertEquals("1 frame", stats.framesLabel)
    }

    @Test
    fun `entity defaults stay backward compatible and migration targets v1 to v2`() {
        val legacyEntity = SlowMoClipEntity(
            title = "Kitten Yarn Leap",
            filePath = "/tmp/cat.mp4",
            thumbnailPath = "/tmp/cat.jpg",
            speedFactor = 0.25f,
            qualityPreset = "Original · 142fps · Silky · Hybrid",
            originalDurationMs = 1_800L,
            outputDurationMs = 7_200L,
            width = 480,
            height = 640,
            fps = 142,
        )
        assertEquals(0L, legacyEntity.renderElapsedMs)
        assertEquals(0f, legacyEntity.averageRenderFps, 0.001f)
        assertEquals(0, legacyEntity.totalRenderedFrames)
        assertEquals(1, PurrMoDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, PurrMoDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun `bounded video stage height never overflows maxHeight on wide Waydroid modals`() {
        // Regression test for ClipDetailPlayerDialog overlap on Waydroid:
        // 564dp wide with 290dp maxHeight previously overflowed to 564 / (4/3) = 423dp!
        val waydroidHeight = StudioShortcutResolver.resolveBoundedVideoStageHeightDp(
            availableWidthDp = 564f,
            minHeightDp = 170f,
            maxHeightDp = 290f,
        )
        assertEquals(290f, waydroidHeight, 0.01f)

        // Portrait phone uses natural 4:3 height when comfortably inside maxHeight
        val portraitHeight = StudioShortcutResolver.resolveBoundedVideoStageHeightDp(
            availableWidthDp = 360f,
            minHeightDp = 160f,
            maxHeightDp = 340f,
        )
        assertEquals(270f, portraitHeight, 0.01f)

        // Ultra-short landscape respects maxHeight cap even if minHeight > maxHeight
        val tightLandscapeHeight = StudioShortcutResolver.resolveBoundedVideoStageHeightDp(
            availableWidthDp = 420f,
            minHeightDp = 200f,
            maxHeightDp = 150f,
        )
        assertTrue(tightLandscapeHeight <= 150f)
    }
}
