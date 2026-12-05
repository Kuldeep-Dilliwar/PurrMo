package com.example.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.os.Build
import android.view.Display
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class AccelerationMode {
    HARDWARE,
    SOFTWARE,
}

enum class ResolutionTier(
    val label: String,
    val shortLabel: String,
    val width: Int,
    val height: Int,
) {
    HD_720(label = "720p HD", shortLabel = "720p", width = 1280, height = 720),
    FHD_1080(label = "1080p Full HD", shortLabel = "1080p", width = 1920, height = 1080),
    UHD_4K(label = "4K UHD", shortLabel = "4K", width = 3840, height = 2160),
}

data class ResolutionFpsCapability(
    val tier: ResolutionTier,
    val isSupported: Boolean,
    val maxFps: Int,
)

/**
 * Snapshot of the device's real on-device H.264 encoder, OpenGL ES 3.0 GPU warper, and CPU
 * optical-flow capabilities. Used to power PurrMo's cute Hardware Info pill, dynamic FPS cap
 * hints, and "Purr Engine Specs" bottom sheet.
 */
data class DeviceHardwareProfile(
    val encoderName: String,
    val encoderVendorLabel: String,
    val encoderAcceleration: AccelerationMode,
    val maxSupportedWidth: Int,
    val maxSupportedHeight: Int,
    val overallMaxFps: Int,
    val gpuRenderer: String,
    val gpuVendor: String,
    val gpuAcceleration: AccelerationMode,
    val cpuCoreCount: Int,
    val deviceChipLabel: String,
    val tier720p: ResolutionFpsCapability,
    val tier1080p: ResolutionFpsCapability,
    val tier4k: ResolutionFpsCapability,
    val supportsZeroCopyGpu: Boolean = true,
    val supportsHalfFloatFlow: Boolean = true,
    private val liveMaxFpsQuery: ((Int, Int) -> Int?)? = null,
) {
    val allTiers: List<ResolutionFpsCapability>
        get() = listOf(tier720p, tier1080p, tier4k)

    val isFullyHardwareAccelerated: Boolean
        get() = encoderAcceleration == AccelerationMode.HARDWARE &&
            gpuAcceleration == AccelerationMode.HARDWARE

    fun matchingTierForDimensions(width: Int, height: Int): ResolutionTier =
        DeviceHardwareInspector.resolveTierFromDimensions(width, height)

    /**
     * Resolves the real maximum supported FPS at `(width, height)`. Queries live
     * `VideoCapabilities` when available, falling back smoothly to the matching tier.
     */
    fun maxFpsForDimensions(width: Int, height: Int): Int {
        val safeW = width.coerceAtLeast(64)
        val safeH = height.coerceAtLeast(64)
        val live = liveMaxFpsQuery?.invoke(safeW, safeH)
        if (live != null && live in 24..240) {
            return live
        }
        val tierCap = when (matchingTierForDimensions(safeW, safeH)) {
            ResolutionTier.HD_720 -> tier720p
            ResolutionTier.FHD_1080 -> tier1080p
            ResolutionTier.UHD_4K -> tier4k
        }
        return if (tierCap.isSupported) {
            tierCap.maxFps.coerceIn(24, 240)
        } else {
            tier1080p.maxFps.takeIf { tier1080p.isSupported }?.coerceIn(24, 240)
                ?: overallMaxFps.coerceIn(24, 240)
        }
    }

    /**
     * Generates a warm, reassuring plain-language summary explaining hardware vs. software
     * acceleration and why 120/240 fps either runs natively or caps gracefully at the current size.
     */
    fun cuteSummaryForCurrentVideo(
        outputWidth: Int,
        outputHeight: Int,
        currentMaxFps: Int = maxFpsForDimensions(outputWidth, outputHeight),
    ): String {
        val resLabel = DeviceHardwareInspector.formatResolutionShortLabel(outputWidth, outputHeight)
        val clampedMax = currentMaxFps.coerceIn(24, 240)

        if (encoderAcceleration == AccelerationMode.SOFTWARE && gpuAcceleration == AccelerationMode.SOFTWARE) {
            return "PurrMo is running in cozy Software mode on this device, so it smoothly caps $resLabel exports at up to $clampedMax fps to keep every frame reliable and crash-free."
        }
        if (encoderAcceleration == AccelerationMode.SOFTWARE) {
            return "Your GPU warps frames in hardware, while video saving uses a Software encoder — so PurrMo gently caps $resLabel at up to $clampedMax fps to keep exports crisp and worry-free."
        }
        val isZeroCopyActive = isFullyHardwareAccelerated && supportsZeroCopyGpu
        if (clampedMax >= 240) {
            return if (isZeroCopyActive) {
                "Full Zero-Copy GPU zoomies unlocked! Every frame stays 100% in GPU memory for optical flow, warping, and up to 240 fps at $resLabel with razor-sharp quality."
            } else {
                "Full zoomies unlocked! Your phone's hardware encoder and GPU support up to 240 fps right at $resLabel with razor-sharp quality."
            }
        }
        val higherAt720p = tier720p.isSupported && tier720p.maxFps > clampedMax
        val higherAt1080p = tier1080p.isSupported && tier1080p.maxFps > clampedMax &&
            matchingTierForDimensions(outputWidth, outputHeight) == ResolutionTier.UHD_4K
        return when {
            higherAt1080p -> {
                if (isZeroCopyActive) {
                    "Your Zero-Copy GPU engine keeps $resLabel razor-sharp at up to $clampedMax fps with zero CPU pixel copies. Want even smoother motion? Switch Output Quality to Full HD (1080p) for up to ${tier1080p.maxFps} fps!"
                } else {
                    "Your phone's hardware engine keeps $resLabel razor-sharp at up to $clampedMax fps. Want even smoother motion? Switch Output Quality to Full HD (1080p) for up to ${tier1080p.maxFps} fps!"
                }
            }
            higherAt720p -> {
                if (isZeroCopyActive) {
                    "Your Zero-Copy GPU engine keeps $resLabel razor-sharp at up to $clampedMax fps with zero CPU pixel copies. Want higher zoomies? Switch Output Quality to Compact (720p) to unlock up to ${tier720p.maxFps} fps!"
                } else {
                    "Your phone's hardware engine keeps $resLabel razor-sharp at up to $clampedMax fps. Want higher zoomies? Switch Output Quality to Compact (720p) to unlock up to ${tier720p.maxFps} fps!"
                }
            }
            else -> {
                if (isZeroCopyActive) {
                    "Your Zero-Copy GPU engine keeps every frame 100% inside GPU memory and renders $resLabel razor-sharp at up to $clampedMax fps — higher FPS presets cap safely without dropping resolution."
                } else {
                    "Your phone's hardware engine is Purr-ready and keeps $resLabel razor-sharp at up to $clampedMax fps — if you pick a higher FPS preset, PurrMo automatically caps safely without dropping resolution."
                }
            }
        }
    }
}

/**
 * Probes Android's real `MediaCodecList` H.264 encoder capabilities and headless `EGL14`/`GLES30`
 * GPU renderer once off the UI thread and caches the result for instant Studio reads.
 */
object DeviceHardwareInspector {

    @Volatile
    private var cachedProfile: DeviceHardwareProfile? = null

    fun inspect(): DeviceHardwareProfile {
        cachedProfile?.let { return it }
        val probed = probeDeviceHardware()
        cachedProfile = probed
        return probed
    }

    /**
     * Pure classification helper for H.264 encoder acceleration.
     * Uses Android 10+ `isHardwareAccelerated` / `isSoftwareOnly` flags when provided, with a
     * vendor-prefix fallback for API 24–28.
     */
    fun classifyCodecAcceleration(
        codecName: String,
        apiHardwareFlag: Boolean?,
        apiSoftwareOnlyFlag: Boolean?,
    ): AccelerationMode {
        if (apiHardwareFlag == true) return AccelerationMode.HARDWARE
        if (apiSoftwareOnlyFlag == true) return AccelerationMode.SOFTWARE
        if (apiHardwareFlag == false) return AccelerationMode.SOFTWARE

        val lower = codecName.lowercase()
        val isKnownSoftware = lower.startsWith("omx.google.") ||
            lower.startsWith("c2.android.") ||
            lower.contains(".sw.") ||
            lower.contains("software") ||
            lower.contains("ffmpeg")
        return if (isKnownSoftware) AccelerationMode.SOFTWARE else AccelerationMode.HARDWARE
    }

    /**
     * Pure classification helper for OpenGL ES 3.0 GPU renderer strings.
     */
    fun classifyGpuAcceleration(gpuRenderer: String, gpuVendor: String): AccelerationMode {
        val combined = "$gpuRenderer $gpuVendor".lowercase()
        val isSoftwareGpu = combined.isBlank() ||
            combined.contains("swiftshader") ||
            combined.contains("llvmpipe") ||
            combined.contains("softpipe") ||
            combined.contains("software") ||
            combined.contains("android emulator") ||
            combined.contains("angle (google")
        return if (isSoftwareGpu) AccelerationMode.SOFTWARE else AccelerationMode.HARDWARE
    }

    /**
     * Converts raw MediaCodec encoder names (e.g. `c2.qti.avc.encoder`) into friendly chip labels.
     */
    fun friendlyEncoderVendor(codecName: String, acceleration: AccelerationMode): String {
        if (acceleration == AccelerationMode.SOFTWARE) return "Android Software CPU"
        val lower = codecName.lowercase()
        return when {
            lower.contains("qti") || lower.contains("qcom") -> "Qualcomm Snapdragon"
            lower.contains("mtk") || lower.contains("mediatek") -> "MediaTek Silicon"
            lower.contains("exynos") || lower.contains("sec.") -> "Samsung Exynos"
            lower.contains("google") || lower.contains("tensor") || lower.contains("bigwave") -> "Google Tensor"
            lower.contains("kirin") || lower.contains("hisi") -> "HiSilicon Kirin"
            lower.contains("unisoc") || lower.contains("sprd") -> "UNISOC Silicon"
            lower.contains("nvidia") || lower.contains("tegra") -> "NVIDIA Tegra"
            lower.contains("intel") -> "Intel Media"
            lower.contains("amlogic") -> "Amlogic Media"
            lower.contains("rk.") || lower.contains("rockchip") -> "Rockchip Media"
            else -> "Hardware Video Engine"
        }
    }

    /**
     * Orientation-independent tier mapping so both `1920×1080` and portrait `1080×1920` match 1080p.
     */
    fun resolveTierFromDimensions(width: Int, height: Int): ResolutionTier {
        val longSide = max(width, height)
        val shortSide = min(width, height)
        return when {
            longSide <= 1280 && shortSide <= 720 -> ResolutionTier.HD_720
            longSide <= 1920 && shortSide <= 1080 -> ResolutionTier.FHD_1080
            else -> ResolutionTier.UHD_4K
        }
    }

    fun formatResolutionShortLabel(width: Int, height: Int): String {
        val longSide = max(width, height)
        val shortSide = min(width, height)
        return when {
            longSide >= 3500 || shortSide >= 2000 -> "4K"
            longSide >= 2400 || shortSide >= 1350 -> "1440p"
            longSide >= 1700 || shortSide >= 1000 -> "1080p"
            longSide >= 1150 || shortSide >= 680 -> "720p"
            else -> "${width}×${height}"
        }
    }

    /**
     * Returns the effective capped FPS if [preset] asks for a higher frame rate than
     * [maxHardwareFps] at the current resolution, or `null` if the preset runs natively uncapped.
     */
    fun cappedFpsForPreset(
        preset: TargetFpsPreset,
        sourceFps: Int,
        maxHardwareFps: Int,
        customTargetFps: Int? = null,
    ): Int? {
        if (preset == TargetFpsPreset.MATCH_SOURCE) return null
        val desired = preset.resolveTargetFps(
            sourceFps = sourceFps,
            maxHardwareFps = TargetFpsPreset.MAX_CUSTOM_FPS,
            customTargetFps = customTargetFps,
        )
        val safeCap = maxHardwareFps.coerceIn(24, TargetFpsPreset.MAX_CUSTOM_FPS)
        return if (desired > safeCap) safeCap else null
    }

    /**
     * Reads the device's active primary display refresh rate (e.g. 60, 90, 120, 144 Hz) using
     * [DisplayManager] with zero deprecated WindowManager APIs, clamped cleanly to [15..240].
     */
    fun detectDisplayRefreshHz(context: Context): Int? = runCatching {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return@runCatching null
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching null
        val activeHz = display.refreshRate
        if (!activeHz.isFinite() || activeHz <= 1f) return@runCatching null
        TargetFpsPreset.clampCustomFps(activeHz.roundToInt())
    }.getOrNull()

    private fun probeDeviceHardware(): DeviceHardwareProfile {
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val deviceChip = resolveDeviceChipLabel()
        val glProbe = probeOpenGlRenderer()
        val gpuRenderer = glProbe.renderer
        val gpuVendor = glProbe.vendor
        val gpuAccel = classifyGpuAcceleration(gpuRenderer, gpuVendor)
        val supportsZeroCopyGpu = glProbe.supportsZeroCopyGpu && gpuAccel == AccelerationMode.HARDWARE
        val supportsHalfFloatFlow = glProbe.supportsHalfFloatFlow && supportsZeroCopyGpu

        val selectedEncoder = selectPreferredAvcEncoder()
        val videoCaps = runCatching {
            selectedEncoder?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
        }.getOrNull()

        val codecName = selectedEncoder?.name ?: "c2.android.avc.encoder"
        val apiHwFlag = if (selectedEncoder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectedEncoder.isHardwareAccelerated
        } else {
            null
        }
        val apiSwFlag = if (selectedEncoder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectedEncoder.isSoftwareOnly
        } else {
            null
        }
        val encoderAccel = classifyCodecAcceleration(codecName, apiHwFlag, apiSwFlag)
        val vendorLabel = friendlyEncoderVendor(codecName, encoderAccel)

        val maxW = runCatching { videoCaps?.supportedWidths?.upper }.getOrNull()?.coerceAtLeast(1280) ?: 1920
        val maxH = runCatching { videoCaps?.supportedHeights?.upper }.getOrNull()?.coerceAtLeast(720) ?: 1080
        val overallMaxFps = runCatching { videoCaps?.supportedFrameRates?.upper }.getOrNull()?.coerceIn(24, 240) ?: 60

        fun queryExactMaxFps(w: Int, h: Int): Int? {
            val caps = videoCaps ?: return null
            val direct = runCatching {
                if (caps.isSizeSupported(w, h)) {
                    caps.getSupportedFrameRatesFor(w, h).upper.toInt().coerceIn(24, 240)
                } else {
                    null
                }
            }.getOrNull()
            if (direct != null) return direct
            // Portrait phones often advertise landscape bounds; check swapped orientation safely
            return runCatching {
                if (caps.isSizeSupported(h, w)) {
                    caps.getSupportedFrameRatesFor(h, w).upper.toInt().coerceIn(24, 240)
                } else {
                    null
                }
            }.getOrNull()
        }

        fun buildTier(tier: ResolutionTier, fallbackFps: Int): ResolutionFpsCapability {
            val caps = videoCaps
            if (caps == null) {
                return ResolutionFpsCapability(
                    tier = tier,
                    isSupported = tier != ResolutionTier.UHD_4K,
                    maxFps = fallbackFps.coerceIn(24, 240),
                )
            }
            val supported = runCatching {
                caps.isSizeSupported(tier.width, tier.height) || caps.isSizeSupported(tier.height, tier.width)
            }.getOrDefault(false)
            val maxFps = if (supported) {
                queryExactMaxFps(tier.width, tier.height) ?: overallMaxFps
            } else {
                0
            }
            return ResolutionFpsCapability(
                tier = tier,
                isSupported = supported,
                maxFps = maxFps,
            )
        }

        val tier720 = buildTier(ResolutionTier.HD_720, fallbackFps = overallMaxFps)
        val tier1080 = buildTier(ResolutionTier.FHD_1080, fallbackFps = min(overallMaxFps, 60))
        val tier4k = buildTier(ResolutionTier.UHD_4K, fallbackFps = 0)

        return DeviceHardwareProfile(
            encoderName = codecName,
            encoderVendorLabel = vendorLabel,
            encoderAcceleration = encoderAccel,
            maxSupportedWidth = maxW,
            maxSupportedHeight = maxH,
            overallMaxFps = overallMaxFps,
            gpuRenderer = gpuRenderer,
            gpuVendor = gpuVendor,
            gpuAcceleration = gpuAccel,
            cpuCoreCount = cpuCores,
            deviceChipLabel = deviceChip,
            tier720p = tier720,
            tier1080p = tier1080,
            tier4k = tier4k,
            supportsZeroCopyGpu = supportsZeroCopyGpu,
            supportsHalfFloatFlow = supportsHalfFloatFlow,
            liveMaxFpsQuery = { w, h -> queryExactMaxFps(w, h) },
        )
    }

    private fun selectPreferredAvcEncoder(): MediaCodecInfo? {
        val infos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrNull().orEmpty()

        val avcEncoders = infos.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
        }
        if (avcEncoders.isEmpty()) return null

        // Match Android's default priority: hardware-accelerated encoder first, software fallback otherwise
        return avcEncoders.firstOrNull { info ->
            val hwFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated else null
            val swFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly else null
            classifyCodecAcceleration(info.name, hwFlag, swFlag) == AccelerationMode.HARDWARE
        } ?: avcEncoders.first()
    }

    private fun resolveDeviceChipLabel(): String {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { !it.isNullOrBlank() && !it.equals("unknown", ignoreCase = true) }
        } else {
            null
        }
        val model = Build.MODEL.orEmpty().trim()
        val hardware = Build.HARDWARE.orEmpty().trim()
        return when {
            !soc.isNullOrBlank() && model.isNotBlank() -> "$model · $soc"
            !soc.isNullOrBlank() -> soc
            model.isNotBlank() && hardware.isNotBlank() && !hardware.equals("unknown", ignoreCase = true) ->
                "$model · $hardware"
            model.isNotBlank() -> model
            else -> "Android Device"
        }
    }

    private data class OpenGlProbeResult(
        val renderer: String,
        val vendor: String,
        val supportsZeroCopyGpu: Boolean,
        val supportsHalfFloatFlow: Boolean,
    )

    private fun probeOpenGlRenderer(): OpenGlProbeResult {
        val fallback = OpenGlProbeResult(
            renderer = "OpenGL ES 3.0 GPU",
            vendor = "Unknown",
            supportsZeroCopyGpu = false,
            supportsHalfFloatFlow = false,
        )
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return fallback
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                return fallback
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return fallback
            }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return fallback

            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return fallback

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                return fallback
            }
            val renderer = GLES30.glGetString(GLES30.GL_RENDERER)?.trim().orEmpty()
                .ifBlank { "OpenGL ES 3.0 GPU" }
            val vendor = GLES30.glGetString(GLES30.GL_VENDOR)?.trim().orEmpty()
                .ifBlank { "Unknown" }
            val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS)
            val extSupport = GpuExtensionSupport.parse(extensions)
            OpenGlProbeResult(
                renderer = renderer,
                vendor = vendor,
                supportsZeroCopyGpu = extSupport.supportsZeroCopyOes,
                supportsHalfFloatFlow = extSupport.supportsHalfFloatColorBuffer,
            )
        } catch (_: Throwable) {
            fallback
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                if (surface != EGL14.EGL_NO_SURFACE) {
                    runCatching { EGL14.eglDestroySurface(display, surface) }
                }
                if (context != EGL14.EGL_NO_CONTEXT) {
                    runCatching { EGL14.eglDestroyContext(display, context) }
                }
                runCatching { EGL14.eglTerminate(display) }
            }
        }
    }
}
