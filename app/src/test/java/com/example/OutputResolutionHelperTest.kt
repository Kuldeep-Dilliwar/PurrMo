package com.example

import com.example.engine.DenseOpticalFlow
import com.example.engine.FlowWorkspace
import com.example.engine.OutputQualityPreset
import com.example.engine.OutputResolutionHelper
import com.example.engine.SmoothnessPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp

class OutputResolutionHelperTest {

    @Test
    fun `original preset preserves exact 1080p and 4K without upscaling smaller clips`() {
        assertEquals(
            1920 to 1080,
            OutputResolutionHelper.resolveWorkingDimensions(1920, 1080, OutputQualityPreset.ORIGINAL),
        )
        assertEquals(
            3840 to 2160,
            OutputResolutionHelper.resolveWorkingDimensions(3840, 2160, OutputQualityPreset.ORIGINAL),
        )
        // Must never upscale a 640x480 clip
        assertEquals(
            640 to 480,
            OutputResolutionHelper.resolveWorkingDimensions(640, 480, OutputQualityPreset.ORIGINAL),
        )
    }

    @Test
    fun `full HD preset caps 4K down to 1080p while keeping 720p untouched`() {
        assertEquals(
            1920 to 1080,
            OutputResolutionHelper.resolveWorkingDimensions(3840, 2160, OutputQualityPreset.FULL_HD),
        )
        assertEquals(
            1280 to 720,
            OutputResolutionHelper.resolveWorkingDimensions(1280, 720, OutputQualityPreset.FULL_HD),
        )
    }

    @Test
    fun `compact preset downscales 1080p to even-aligned 720 long side`() {
        val (w, h) = OutputResolutionHelper.resolveWorkingDimensions(
            1920,
            1080,
            OutputQualityPreset.COMPACT,
            alignment = 2,
        )
        assertEquals(720, w)
        assertEquals(406, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `hardware cap safely clamps 4K on a 1080p-limited encoder`() {
        val (w, h) = OutputResolutionHelper.resolveWorkingDimensions(
            rawWidth = 3840,
            rawHeight = 2160,
            preset = OutputQualityPreset.ORIGINAL,
            alignment = 16,
            maxHardwareLongSide = 1920,
        )
        assertTrue("Width $w should not exceed 1920", w <= 1920)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
    }

    @Test
    fun `display dimensions swap width and height for 90 and 270 degree portrait videos`() {
        assertEquals(
            1080 to 1920,
            OutputResolutionHelper.resolveDisplayDimensions(1920, 1080, 90, OutputQualityPreset.ORIGINAL),
        )
        assertEquals(
            1080 to 1920,
            OutputResolutionHelper.resolveDisplayDimensions(1920, 1080, 270, OutputQualityPreset.ORIGINAL),
        )
        assertEquals(
            1920 to 1080,
            OutputResolutionHelper.resolveDisplayDimensions(1920, 1080, 0, OutputQualityPreset.ORIGINAL),
        )
    }

    @Test
    fun `bitrate preserves original high-bitrate headroom within bounds`() {
        val originalRate = OutputResolutionHelper.resolveTargetBitRate(
            width = 1920,
            height = 1080,
            fps = 30,
            preset = OutputQualityPreset.ORIGINAL,
            sourceBitRate = 24_000_000,
        )
        val compactRate = OutputResolutionHelper.resolveTargetBitRate(
            width = 720,
            height = 406,
            fps = 30,
            preset = OutputQualityPreset.COMPACT,
            sourceBitRate = 24_000_000,
        )
        assertTrue("Original bitrate ($originalRate) should preserve >= 24 Mbps", originalRate >= 24_000_000)
        assertTrue("Original bitrate ($originalRate) should respect 45 Mbps cap", originalRate <= 45_000_000)
        assertTrue("Compact bitrate ($compactRate) should stay <= 8 Mbps", compactRate <= 8_000_000)
    }

    @Test
    fun `reusing FlowWorkspace across repeated optical flow calls yields consistent motion vectors`() {
        val w = 96
        val h = 96
        val prev = FloatArray(w * h)
        val curr = FloatArray(w * h)
        val cx = 48f
        val cy = 48f
        val sigmaSq = 120f

        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx0 = x - cx
                val dy0 = y - cy
                prev[y * w + x] = 255f * exp(-(dx0 * dx0 + dy0 * dy0) / (2f * sigmaSq))
                val dx1 = x - (cx + 4f)
                val dy1 = y - (cy - 2f)
                curr[y * w + x] = 255f * exp(-(dx1 * dx1 + dy1 * dy1) / (2f * sigmaSq))
            }
        }

        val workspace = FlowWorkspace(w, h, SmoothnessPreset.BALANCED)
        val flow1 = DenseOpticalFlow.computeFlow(prev, curr, w, h, SmoothnessPreset.BALANCED, workspace)
        val centerIdx = ((flow1.height / 2) * flow1.width + (flow1.width / 2)) * 2
        val dx1 = flow1.data[centerIdx]
        val dy1 = flow1.data[centerIdx + 1]

        // Second call reusing the exact same workspace should match identically
        val flow2 = DenseOpticalFlow.computeFlow(prev, curr, w, h, SmoothnessPreset.BALANCED, workspace)
        val dx2 = flow2.data[centerIdx]
        val dy2 = flow2.data[centerIdx + 1]

        assertTrue("Expected finite positive dx (~4f), got $dx1", dx1.isFinite() && dx1 > 2.0f && dx1 < 6.5f)
        assertTrue("Expected finite negative dy (~-2f), got $dy1", dy1.isFinite() && dy1 < -0.8f && dy1 > -4.0f)
        assertTrue("Workspace reuse should be deterministic (dx diff=${abs(dx1 - dx2)})", abs(dx1 - dx2) < 1e-4f)
        assertTrue("Workspace reuse should be deterministic (dy diff=${abs(dy1 - dy2)})", abs(dy1 - dy2) < 1e-4f)
    }
}
