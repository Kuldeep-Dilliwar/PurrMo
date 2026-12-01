package com.example

import com.example.engine.AccelerationMode
import com.example.engine.DeviceHardwareInspector
import com.example.engine.DeviceHardwareProfile
import com.example.engine.PreviewDecoderMode
import com.example.engine.PreviewHardwarePolicy
import com.example.engine.ResolutionFpsCapability
import com.example.engine.ResolutionTier
import com.example.engine.TargetFpsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHardwareInspectorTest {

    @Test
    fun classifyCodecAcceleration_respectsApi29FlagsAndPrefixFallback() {
        // Android 10+ explicit flags take precedence
        assertEquals(
            AccelerationMode.HARDWARE,
            DeviceHardwareInspector.classifyCodecAcceleration(
                codecName = "c2.qti.avc.encoder",
                apiHardwareFlag = true,
                apiSoftwareOnlyFlag = false,
            ),
        )
        assertEquals(
            AccelerationMode.SOFTWARE,
            DeviceHardwareInspector.classifyCodecAcceleration(
                codecName = "c2.android.avc.encoder",
                apiHardwareFlag = false,
                apiSoftwareOnlyFlag = true,
            ),
        )
        // API 24–28 name fallback
        assertEquals(
            AccelerationMode.SOFTWARE,
            DeviceHardwareInspector.classifyCodecAcceleration(
                codecName = "OMX.google.h264.encoder",
                apiHardwareFlag = null,
                apiSoftwareOnlyFlag = null,
            ),
        )
        assertEquals(
            AccelerationMode.HARDWARE,
            DeviceHardwareInspector.classifyCodecAcceleration(
                codecName = "OMX.qcom.video.encoder.avc",
                apiHardwareFlag = null,
                apiSoftwareOnlyFlag = null,
            ),
        )
    }

    @Test
    fun classifyGpuAcceleration_distinguishesRealGpusFromSoftwareRenderers() {
        assertEquals(
            AccelerationMode.HARDWARE,
            DeviceHardwareInspector.classifyGpuAcceleration("Adreno (TM) 740", "Qualcomm"),
        )
        assertEquals(
            AccelerationMode.HARDWARE,
            DeviceHardwareInspector.classifyGpuAcceleration("Mali-G715", "ARM"),
        )
        assertEquals(
            AccelerationMode.SOFTWARE,
            DeviceHardwareInspector.classifyGpuAcceleration("SwiftShader Device (Subzero)", "Google Inc."),
        )
        assertEquals(
            AccelerationMode.SOFTWARE,
            DeviceHardwareInspector.classifyGpuAcceleration("llvmpipe (LLVM 15.0)", "Mesa"),
        )
    }

    @Test
    fun resolveTierFromDimensions_handlesPortraitAndLandscapeEqually() {
        assertEquals(ResolutionTier.HD_720, DeviceHardwareInspector.resolveTierFromDimensions(720, 1280))
        assertEquals(ResolutionTier.HD_720, DeviceHardwareInspector.resolveTierFromDimensions(1280, 720))
        assertEquals(ResolutionTier.FHD_1080, DeviceHardwareInspector.resolveTierFromDimensions(1080, 1920))
        assertEquals(ResolutionTier.FHD_1080, DeviceHardwareInspector.resolveTierFromDimensions(1920, 1080))
        assertEquals(ResolutionTier.UHD_4K, DeviceHardwareInspector.resolveTierFromDimensions(2160, 3840))
    }

    @Test
    fun cappedFpsForPreset_returnsCapOnlyWhenPresetExceedsHardwareMax() {
        assertNull(
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.MATCH_SOURCE,
                sourceFps = 30,
                maxHardwareFps = 60,
            ),
        )
        assertNull(
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.FPS_60,
                sourceFps = 30,
                maxHardwareFps = 60,
            ),
        )
        assertEquals(
            60,
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.FPS_120,
                sourceFps = 30,
                maxHardwareFps = 60,
            ),
        )
        assertEquals(
            120,
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.FPS_240,
                sourceFps = 30,
                maxHardwareFps = 120,
            ),
        )
        assertNull(
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.FPS_240,
                sourceFps = 30,
                maxHardwareFps = 240,
            ),
        )
    }

    @Test
    fun profileSummary_guidesUsersCleanlyAcrossHardwareAndSoftwareModes() {
        val hwMidRange = DeviceHardwareProfile(
            encoderName = "c2.qti.avc.encoder",
            encoderVendorLabel = "Qualcomm Snapdragon",
            encoderAcceleration = AccelerationMode.HARDWARE,
            maxSupportedWidth = 3840,
            maxSupportedHeight = 2160,
            overallMaxFps = 120,
            gpuRenderer = "Adreno (TM) 650",
            gpuVendor = "Qualcomm",
            gpuAcceleration = AccelerationMode.HARDWARE,
            cpuCoreCount = 8,
            deviceChipLabel = "Pixel · Snapdragon",
            tier720p = ResolutionFpsCapability(ResolutionTier.HD_720, true, 120),
            tier1080p = ResolutionFpsCapability(ResolutionTier.FHD_1080, true, 60),
            tier4k = ResolutionFpsCapability(ResolutionTier.UHD_4K, true, 30),
        )

        assertTrue(hwMidRange.isFullyHardwareAccelerated)
        assertEquals(60, hwMidRange.maxFpsForDimensions(1080, 1920))
        assertEquals(120, hwMidRange.maxFpsForDimensions(720, 1280))
        val tipAt1080p = hwMidRange.cuteSummaryForCurrentVideo(1920, 1080)
        assertTrue(tipAt1080p.contains("60 fps"))
        assertTrue(tipAt1080p.contains("720p"))
        assertTrue(tipAt1080p.contains("120 fps"))

        val swOnly = hwMidRange.copy(
            encoderName = "c2.android.avc.encoder",
            encoderVendorLabel = "Android Software CPU",
            encoderAcceleration = AccelerationMode.SOFTWARE,
            gpuRenderer = "SwiftShader",
            gpuAcceleration = AccelerationMode.SOFTWARE,
        )
        assertFalse(swOnly.isFullyHardwareAccelerated)
        val swSummary = swOnly.cuteSummaryForCurrentVideo(1920, 1080)
        assertTrue(swSummary.contains("Software", ignoreCase = true))
    }

    @Test
    fun previewHardwarePolicy_releasesDecoderDuringRenderAndRespectsMinimizedTapToPlay() {
        val idle = PreviewHardwarePolicy.resolveMode(
            isRendering = false,
            isRenderDialogMinimized = false,
            userRequestedPlayDuringRender = false,
        )
        assertEquals(PreviewDecoderMode.ACTIVE_PLAYBACK, idle)
        assertFalse(PreviewHardwarePolicy.shouldReleaseDecoder(idle))

        // Render modal open -> must release hardware decoder even if user previously tapped Play
        val modalOpen = PreviewHardwarePolicy.resolveMode(
            isRendering = true,
            isRenderDialogMinimized = false,
            userRequestedPlayDuringRender = true,
        )
        assertEquals(PreviewDecoderMode.RELEASED_FOR_RENDER_MODAL, modalOpen)
        assertTrue(PreviewHardwarePolicy.shouldReleaseDecoder(modalOpen))

        // Minimized to background -> keep decoder released until user explicitly taps Play
        val minimizedResting = PreviewHardwarePolicy.resolveMode(
            isRendering = true,
            isRenderDialogMinimized = true,
            userRequestedPlayDuringRender = false,
        )
        assertEquals(PreviewDecoderMode.RELEASED_PAUSED_UNTIL_TAP, minimizedResting)
        assertTrue(PreviewHardwarePolicy.shouldReleaseDecoder(minimizedResting))

        // Minimized + user tapped Play -> wake preview on demand
        val minimizedTapped = PreviewHardwarePolicy.resolveMode(
            isRendering = true,
            isRenderDialogMinimized = true,
            userRequestedPlayDuringRender = true,
        )
        assertEquals(PreviewDecoderMode.ACTIVE_PLAYBACK, minimizedTapped)
        assertFalse(PreviewHardwarePolicy.shouldReleaseDecoder(minimizedTapped))
    }
}
