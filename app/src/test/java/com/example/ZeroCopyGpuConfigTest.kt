package com.example

import com.example.engine.AccelerationMode
import com.example.engine.DeviceHardwareProfile
import com.example.engine.GpuExtensionSupport
import com.example.engine.GpuFlowPyramidConfig
import com.example.engine.ResolutionFpsCapability
import com.example.engine.ResolutionTier
import com.example.engine.SmoothnessPreset
import com.example.engine.SurfaceTransformHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroCopyGpuConfigTest {

    @Test
    fun pyramidConfig_scalesAndAlignsEvenLevelsAcrossPresetsAndOrientations() {
        val fast1080 = GpuFlowPyramidConfig.forPreset(1920, 1080, SmoothnessPreset.FAST)
        assertEquals(3, fast1080.levelCount)
        assertEquals(2, fast1080.iterationsPerLevel)
        assertEquals(1, fast1080.smoothPasses)
        assertEquals(256, fast1080.finestLevel.width)
        assertEquals(144, fast1080.finestLevel.height)

        val balancedPortrait = GpuFlowPyramidConfig.forPreset(1080, 1920, SmoothnessPreset.BALANCED)
        assertEquals(4, balancedPortrait.levelCount)
        assertEquals(3, balancedPortrait.iterationsPerLevel)
        assertEquals(1, balancedPortrait.smoothPasses)
        assertEquals(180, balancedPortrait.finestLevel.width)
        assertEquals(320, balancedPortrait.finestLevel.height)

        val silky4k = GpuFlowPyramidConfig.forPreset(3840, 2160, SmoothnessPreset.SILKY)
        assertEquals(4, silky4k.levelCount)
        assertEquals(4, silky4k.iterationsPerLevel)
        assertEquals(2, silky4k.smoothPasses)
        assertEquals(400, silky4k.finestLevel.width)
        assertEquals(226, silky4k.finestLevel.height)

        // Verify every level has even dimensions, >= 24px, and monotonically shrinks
        for (cfg in listOf(fast1080, balancedPortrait, silky4k)) {
            for (i in cfg.levels.indices) {
                val lvl = cfg.levels[i]
                assertEquals("Level $i width must be even", 0, lvl.width % 2)
                assertEquals("Level $i height must be even", 0, lvl.height % 2)
                assertTrue("Level $i width >= 24", lvl.width >= 24)
                assertTrue("Level $i height >= 24", lvl.height >= 24)
                assertTrue("Level $i maxFlowPx > 0", lvl.maxFlowPx >= 8f)
                if (i > 0) {
                    assertTrue(lvl.width < cfg.levels[i - 1].width)
                    assertTrue(lvl.height < cfg.levels[i - 1].height)
                }
            }
        }
    }

    @Test
    fun pyramidConfig_respectsMinimumDimensionOnTinyVideos() {
        val tiny = GpuFlowPyramidConfig.forPreset(40, 40, SmoothnessPreset.SILKY)
        assertEquals(1, tiny.levelCount)
        assertEquals(40, tiny.finestLevel.width)
        assertEquals(40, tiny.finestLevel.height)
    }

    @Test
    fun extensionSupport_parsesModernLegacyAndMissingExtensions() {
        val modern = GpuExtensionSupport.parse(
            "GL_OES_EGL_image GL_OES_EGL_image_external GL_OES_EGL_image_external_essl3 GL_EXT_color_buffer_half_float",
        )
        assertTrue(modern.supportsZeroCopyOes)
        assertTrue(modern.supportsOesEssl3)
        assertTrue(modern.supportsHalfFloatColorBuffer)

        val floatOnly = GpuExtensionSupport.parse(
            "GL_OES_EGL_image_external GL_EXT_color_buffer_float",
        )
        assertTrue(floatOnly.supportsZeroCopyOes)
        assertFalse(floatOnly.supportsOesEssl3)
        assertTrue(floatOnly.supportsHalfFloatColorBuffer)

        val legacyOesOnly = GpuExtensionSupport.parse("GL_OES_EGL_image_external GL_OES_rgb8_rgba8")
        assertTrue(legacyOesOnly.supportsZeroCopyOes)
        assertFalse(legacyOesOnly.supportsOesEssl3)
        assertFalse(legacyOesOnly.supportsHalfFloatColorBuffer)

        val empty = GpuExtensionSupport.parse(null)
        assertFalse(empty.supportsZeroCopyOes)
        assertFalse(empty.supportsOesEssl3)
        assertFalse(empty.supportsHalfFloatColorBuffer)
    }

    @Test
    fun surfaceTransform_preventsDoubleRotationWhenMediaCodecAlreadyRotated() {
        // Typical Android MediaCodec 90° rotated SurfaceTexture matrix (swapped axes)
        val alreadyRotated90 = floatArrayOf(
            0f, -1f, 0f, 0f,
            -1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 1f, 0f, 1f,
        )
        assertTrue(SurfaceTransformHelper.isMatrixAxisRotated90Or270(alreadyRotated90))
        val composed90 = SurfaceTransformHelper.composeUprightStMatrix(alreadyRotated90, 90)
        for (i in 0 until 16) {
            assertEquals("Must not double-rotate at index $i", alreadyRotated90[i], composed90[i], 1e-5f)
        }

        // Typical Android MediaCodec 180° rotated SurfaceTexture matrix (negative X scale)
        val alreadyRotated180 = floatArrayOf(
            -1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 0f, 0f, 1f,
        )
        assertTrue(SurfaceTransformHelper.isMatrixFlipped180(alreadyRotated180))
        val composed180 = SurfaceTransformHelper.composeUprightStMatrix(alreadyRotated180, 180)
        for (i in 0 until 16) {
            assertEquals("Must not double-flip 180° at index $i", alreadyRotated180[i], composed180[i], 1e-5f)
        }
    }

    @Test
    fun surfaceTransform_appliesMissingRotationWhenOemLeavesMatrixUnrotated() {
        // Standard Android vertical-flip SurfaceTexture matrix with NO rotation baked in: (u, v) -> (u, 1 - v)
        val unrotatedSt = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f,
        )
        assertFalse(SurfaceTransformHelper.isMatrixAxisRotated90Or270(unrotatedSt))
        assertFalse(SurfaceTransformHelper.isMatrixFlipped180(unrotatedSt))

        // 0° leaves matrix unchanged
        val rot0 = SurfaceTransformHelper.composeUprightStMatrix(unrotatedSt, 0)
        assertEquals(0.25f, SurfaceTransformHelper.transformUv(rot0, 0.25f, 0.2f).first, 1e-5f)
        assertEquals(0.80f, SurfaceTransformHelper.transformUv(rot0, 0.25f, 0.2f).second, 1e-5f)

        // 90°, 180°, 270° keep center (0.5, 0.5) invariant and map unit square cleanly inside [0..1]
        for (deg in listOf(90, 180, 270)) {
            val mat = SurfaceTransformHelper.composeUprightStMatrix(unrotatedSt, deg)
            val center = SurfaceTransformHelper.transformUv(mat, 0.5f, 0.5f)
            assertEquals("Center U must stay 0.5 for $deg°", 0.5f, center.first, 1e-5f)
            assertEquals("Center V must stay 0.5 for $deg°", 0.5f, center.second, 1e-5f)

            for (u in listOf(0f, 1f)) {
                for (v in listOf(0f, 1f)) {
                    val mapped = SurfaceTransformHelper.transformUv(mat, u, v)
                    assertTrue("Corner U in [0,1] for $deg°", mapped.first in -1e-4f..1.0001f)
                    assertTrue("Corner V in [0,1] for $deg°", mapped.second in -1e-4f..1.0001f)
                }
            }
        }

        // Verify 90° rotates axes so axis-rotated check now becomes true
        val rot90 = SurfaceTransformHelper.composeUprightStMatrix(unrotatedSt, 90)
        assertTrue(SurfaceTransformHelper.isMatrixAxisRotated90Or270(rot90))
    }

    @Test
    fun hardwareProfile_reportsZeroCopySummaryWhenHardwareGpuSupportsOes() {
        val flagship = DeviceHardwareProfile(
            encoderName = "c2.qti.avc.encoder",
            encoderVendorLabel = "Qualcomm Snapdragon",
            encoderAcceleration = AccelerationMode.HARDWARE,
            maxSupportedWidth = 3840,
            maxSupportedHeight = 2160,
            overallMaxFps = 240,
            gpuRenderer = "Adreno (TM) 750",
            gpuVendor = "Qualcomm",
            gpuAcceleration = AccelerationMode.HARDWARE,
            cpuCoreCount = 8,
            deviceChipLabel = "Flagship · Snapdragon",
            tier720p = ResolutionFpsCapability(ResolutionTier.HD_720, true, 240),
            tier1080p = ResolutionFpsCapability(ResolutionTier.FHD_1080, true, 240),
            tier4k = ResolutionFpsCapability(ResolutionTier.UHD_4K, true, 60),
            supportsZeroCopyGpu = true,
            supportsHalfFloatFlow = true,
        )
        val summary = flagship.cuteSummaryForCurrentVideo(1920, 1080)
        assertTrue(summary.contains("Zero-Copy GPU"))
        assertTrue(summary.contains("240 fps"))
    }
}
