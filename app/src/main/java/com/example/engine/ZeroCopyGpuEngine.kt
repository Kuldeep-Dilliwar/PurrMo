package com.example.engine

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 100% Pure GPU Zero-Copy OpenGL ES 3.0 Optical-Flow & Bidirectional Warping Engine.
 *
 * Full-resolution video frames remain strictly inside GPU hardware memory (`HardwareBuffer`)
 * from `MediaCodec` decoder → `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES`) → Ping-Pong RGBA8
 * FBOs → On-GPU Multi-Scale Luma Pyramid → Parallel GPU Lucas-Kanade Optical Flow + Bilateral
 * Smoothing → Occlusion-Aware Bidirectional GPU Warp → `MediaCodec` H.264 Encoder Surface.
 *
 * **Zero bytes of video frame pixels ever cross to CPU RAM.**
 */
class ZeroCopyGpuEngine(
    private val encoderSurface: Surface,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val containerRotationDegrees: Int,
    private val useBt709: Boolean,
    smoothnessPreset: SmoothnessPreset,
) {
    private val pyramidConfig = GpuFlowPyramidConfig.forPreset(
        targetWidth = targetWidth,
        targetHeight = targetHeight,
        preset = smoothnessPreset,
    )

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    // Dedicated SurfaceTexture callback thread so onFrameAvailable never blocks the EGL thread
    private var syncThread: HandlerThread? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var internalDecodeSurface: Surface? = null
    private val frameLock = ReentrantLock()
    private val frameCondition = frameLock.newCondition()
    private var frameAvailable = false

    val decodeSurface: Surface
        get() = checkNotNull(internalDecodeSurface) { "ZeroCopyGpuEngine already released" }

    var usesHalfFloatFlow: Boolean = false
        private set

    // External OES texture from hardware MediaCodec decoder
    private var oesTextureId: Int = 0
    private val rawStMatrix = FloatArray(16)

    // Ping-Pong full-res upright RGBA8 frames (Slot 0 & Slot 1)
    private val frameTextures = IntArray(2)
    private val frameFbos = IntArray(2)
    private var prevSlot = 0
    private var currSlot = 0

    // Ping-Pong multi-scale GL_R8 luma pyramids [slot][level]
    private val lumaTextures = Array(2) { IntArray(pyramidConfig.levelCount) }
    private val lumaFbos = Array(2) { IntArray(pyramidConfig.levelCount) }

    // Ping-Pong flow buffers per pyramid level [level][0..1]
    private val flowTextures = Array(pyramidConfig.levelCount) { IntArray(2) }
    private val flowFbos = Array(pyramidConfig.levelCount) { IntArray(2) }
    private var activeFinestFlowTextureId: Int = 0

    // Compiled GL shader programs
    private var oesProgram = 0
    private var lumaProgram = 0
    private var downsampleProgram = 0
    private var flowLkProgram = 0
    private var flowSmoothProgram = 0
    private var warpProgram = 0

    // Cached uniform & attribute locations
    private var oesPosLoc = -1
    private var oesTexLoc = -1
    private var oesStMatrixLoc = -1
    private var oesSamplerLoc = -1

    private var lumaPosLoc = -1
    private var lumaTexLoc = -1
    private var lumaFrameLoc = -1
    private var lumaHalfTexelLoc = -1
    private var lumaBt709Loc = -1

    private var dsPosLoc = -1
    private var dsTexLoc = -1
    private var dsSrcLoc = -1
    private var dsSrcTexelLoc = -1

    private var lkPosLoc = -1
    private var lkTexLoc = -1
    private var lkPrevLumaLoc = -1
    private var lkCurrLumaLoc = -1
    private var lkFlowInLoc = -1
    private var lkTexelSizeLoc = -1
    private var lkFlowScaleLoc = -1
    private var lkMaxFlowLoc = -1
    private var lkPrevMaxFlowLoc = -1
    private var lkPackedModeLoc = -1

    private var smPosLoc = -1
    private var smTexLoc = -1
    private var smFlowInLoc = -1
    private var smGuideLumaLoc = -1
    private var smTexelSizeLoc = -1
    private var smMaxFlowLoc = -1
    private var smPackedModeLoc = -1

    private var warpPosLoc = -1
    private var warpTexLoc = -1
    private var warpPrevFrameLoc = -1
    private var warpCurrFrameLoc = -1
    private var warpFlowTexLoc = -1
    private var warpFlowGridSizeLoc = -1
    private var warpMaxFlowLoc = -1
    private var warpPackedModeLoc = -1
    private var warpTLoc = -1

    private val quadPosBuffer: FloatBuffer
    private val quadTexBuffer: FloatBuffer
    private var released = false

    init {
        val vertices = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )
        val uvs = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        )
        quadPosBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(vertices); position(0) }

        quadTexBuffer = ByteBuffer.allocateDirect(uvs.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(uvs); position(0) }

        try {
            initEgl()
            val extensions = GpuExtensionSupport.parse(GLES30.glGetString(GLES30.GL_EXTENSIONS))
            require(extensions.supportsZeroCopyOes) {
                "GL_OES_EGL_image_external not advertised by GPU driver"
            }
            initPrograms(useEssl3Oes = extensions.supportsOesEssl3)
            initOesSurfaceTexture()
            allocateFrameAndPyramidResources(probeHalfFloat = extensions.supportsHalfFloatColorBuffer)
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        require(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }

        val version = IntArray(2)
        require(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            "Unable to initialize EGL14"
        }

        val attribList = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        var chosen = EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        if (!chosen || numConfigs[0] <= 0 || configs[0] == null) {
            val fallbackAttribs = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_NONE,
            )
            chosen = EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
        }
        val config = configs[0]
        require(chosen && config != null) { "Unable to choose EGL3 config for ZeroCopyGpuEngine" }

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        require(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL3 context" }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, encoderSurface, surfaceAttribs, 0)
        require(eglSurface != EGL14.EGL_NO_SURFACE) { "Unable to create encoder EGLSurface" }

        require(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            "Unable to make ZeroCopyGpuEngine EGL context current"
        }

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
    }

    private fun initPrograms(useEssl3Oes: Boolean) {
        oesProgram = if (useEssl3Oes) {
            runCatching {
                linkProgram(ZeroCopyGpuShaders.OES_INGEST_VERT_ESSL3, ZeroCopyGpuShaders.OES_INGEST_FRAG_ESSL3)
            }.getOrElse {
                linkProgram(ZeroCopyGpuShaders.OES_INGEST_VERT_ESSL1, ZeroCopyGpuShaders.OES_INGEST_FRAG_ESSL1)
            }
        } else {
            linkProgram(ZeroCopyGpuShaders.OES_INGEST_VERT_ESSL1, ZeroCopyGpuShaders.OES_INGEST_FRAG_ESSL1)
        }
        oesPosLoc = GLES30.glGetAttribLocation(oesProgram, "aPos")
        oesTexLoc = GLES30.glGetAttribLocation(oesProgram, "aTex")
        oesStMatrixLoc = GLES30.glGetUniformLocation(oesProgram, "uStMatrix")
        oesSamplerLoc = GLES30.glGetUniformLocation(oesProgram, "uOesTex")

        lumaProgram = linkProgram(ZeroCopyGpuShaders.FULLSCREEN_VERT, ZeroCopyGpuShaders.LUMA_EXTRACT_FRAG)
        lumaPosLoc = GLES30.glGetAttribLocation(lumaProgram, "aPos")
        lumaTexLoc = GLES30.glGetAttribLocation(lumaProgram, "aTex")
        lumaFrameLoc = GLES30.glGetUniformLocation(lumaProgram, "uFrameTex")
        lumaHalfTexelLoc = GLES30.glGetUniformLocation(lumaProgram, "uHalfTexel")
        lumaBt709Loc = GLES30.glGetUniformLocation(lumaProgram, "uUseBt709")

        downsampleProgram = linkProgram(ZeroCopyGpuShaders.FULLSCREEN_VERT, ZeroCopyGpuShaders.PYRAMID_DOWNSAMPLE_FRAG)
        dsPosLoc = GLES30.glGetAttribLocation(downsampleProgram, "aPos")
        dsTexLoc = GLES30.glGetAttribLocation(downsampleProgram, "aTex")
        dsSrcLoc = GLES30.glGetUniformLocation(downsampleProgram, "uSrcLuma")
        dsSrcTexelLoc = GLES30.glGetUniformLocation(downsampleProgram, "uSrcTexel")

        flowLkProgram = linkProgram(ZeroCopyGpuShaders.FULLSCREEN_VERT, ZeroCopyGpuShaders.OPTICAL_FLOW_LK_FRAG)
        lkPosLoc = GLES30.glGetAttribLocation(flowLkProgram, "aPos")
        lkTexLoc = GLES30.glGetAttribLocation(flowLkProgram, "aTex")
        lkPrevLumaLoc = GLES30.glGetUniformLocation(flowLkProgram, "uPrevLuma")
        lkCurrLumaLoc = GLES30.glGetUniformLocation(flowLkProgram, "uCurrLuma")
        lkFlowInLoc = GLES30.glGetUniformLocation(flowLkProgram, "uFlowIn")
        lkTexelSizeLoc = GLES30.glGetUniformLocation(flowLkProgram, "uTexelSize")
        lkFlowScaleLoc = GLES30.glGetUniformLocation(flowLkProgram, "uFlowScale")
        lkMaxFlowLoc = GLES30.glGetUniformLocation(flowLkProgram, "uMaxFlowPx")
        lkPrevMaxFlowLoc = GLES30.glGetUniformLocation(flowLkProgram, "uPrevMaxFlowPx")
        lkPackedModeLoc = GLES30.glGetUniformLocation(flowLkProgram, "uPackedMode")

        flowSmoothProgram = linkProgram(ZeroCopyGpuShaders.FULLSCREEN_VERT, ZeroCopyGpuShaders.FLOW_BILATERAL_SMOOTH_FRAG)
        smPosLoc = GLES30.glGetAttribLocation(flowSmoothProgram, "aPos")
        smTexLoc = GLES30.glGetAttribLocation(flowSmoothProgram, "aTex")
        smFlowInLoc = GLES30.glGetUniformLocation(flowSmoothProgram, "uFlowIn")
        smGuideLumaLoc = GLES30.glGetUniformLocation(flowSmoothProgram, "uGuideLuma")
        smTexelSizeLoc = GLES30.glGetUniformLocation(flowSmoothProgram, "uTexelSize")
        smMaxFlowLoc = GLES30.glGetUniformLocation(flowSmoothProgram, "uMaxFlowPx")
        smPackedModeLoc = GLES30.glGetUniformLocation(flowSmoothProgram, "uPackedMode")

        warpProgram = linkProgram(ZeroCopyGpuShaders.FULLSCREEN_VERT, ZeroCopyGpuShaders.BIDIRECTIONAL_WARP_FRAG)
        warpPosLoc = GLES30.glGetAttribLocation(warpProgram, "aPos")
        warpTexLoc = GLES30.glGetAttribLocation(warpProgram, "aTex")
        warpPrevFrameLoc = GLES30.glGetUniformLocation(warpProgram, "uPrevFrame")
        warpCurrFrameLoc = GLES30.glGetUniformLocation(warpProgram, "uCurrFrame")
        warpFlowTexLoc = GLES30.glGetUniformLocation(warpProgram, "uFlowTex")
        warpFlowGridSizeLoc = GLES30.glGetUniformLocation(warpProgram, "uFlowGridSize")
        warpMaxFlowLoc = GLES30.glGetUniformLocation(warpProgram, "uMaxFlowPx")
        warpPackedModeLoc = GLES30.glGetUniformLocation(warpProgram, "uPackedMode")
        warpTLoc = GLES30.glGetUniformLocation(warpProgram, "uT")
    }

    private fun initOesSurfaceTexture() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        oesTextureId = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val thread = HandlerThread("PurrMo-OES-Sync").apply { start() }
        syncThread = thread
        val handler = Handler(thread.looper)

        val st = SurfaceTexture(oesTextureId)
        st.setOnFrameAvailableListener({
            frameLock.withLock {
                frameAvailable = true
                frameCondition.signalAll()
            }
        }, handler)
        surfaceTexture = st
        internalDecodeSurface = Surface(st)
    }

    private fun allocateFrameAndPyramidResources(probeHalfFloat: Boolean) {
        // 1. Allocate 2 full-resolution RGBA8 Ping-Pong frame textures + FBOs
        GLES30.glGenTextures(2, frameTextures, 0)
        GLES30.glGenFramebuffers(2, frameFbos, 0)
        for (slot in 0..1) {
            configureTexture2d(
                texId = frameTextures[slot],
                internalFormat = GLES30.GL_RGBA8,
                width = targetWidth,
                height = targetHeight,
                format = GLES30.GL_RGBA,
                type = GLES30.GL_UNSIGNED_BYTE,
            )
            attachFbo(frameFbos[slot], frameTextures[slot], "FullResFrame[$slot]")
        }

        // 2. Allocate 2 Ping-Pong GL_R8 luma pyramids (one per frame slot)
        for (slot in 0..1) {
            GLES30.glGenTextures(pyramidConfig.levelCount, lumaTextures[slot], 0)
            GLES30.glGenFramebuffers(pyramidConfig.levelCount, lumaFbos[slot], 0)
            for (lvl in 0 until pyramidConfig.levelCount) {
                val spec = pyramidConfig.levels[lvl]
                configureTexture2d(
                    texId = lumaTextures[slot][lvl],
                    internalFormat = GLES30.GL_R8,
                    width = spec.width,
                    height = spec.height,
                    format = GLES30.GL_RED,
                    type = GLES30.GL_UNSIGNED_BYTE,
                )
                attachFbo(lumaFbos[slot][lvl], lumaTextures[slot][lvl], "Luma[$slot][$lvl]")
            }
        }

        // 3. Probe RG16F half-float flow FBO completeness; fall back cleanly to guaranteed RGBA8
        usesHalfFloatFlow = probeHalfFloat && probeRg16fFboCompleteness()
        val flowInternalFormat = if (usesHalfFloatFlow) GLES30.GL_RG16F else GLES30.GL_RGBA8
        val flowFormat = if (usesHalfFloatFlow) GLES30.GL_RG else GLES30.GL_RGBA
        val flowType = if (usesHalfFloatFlow) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE

        for (lvl in 0 until pyramidConfig.levelCount) {
            val spec = pyramidConfig.levels[lvl]
            GLES30.glGenTextures(2, flowTextures[lvl], 0)
            GLES30.glGenFramebuffers(2, flowFbos[lvl], 0)
            for (ping in 0..1) {
                configureTexture2d(
                    texId = flowTextures[lvl][ping],
                    internalFormat = flowInternalFormat,
                    width = spec.width,
                    height = spec.height,
                    format = flowFormat,
                    type = flowType,
                )
                attachFbo(flowFbos[lvl][ping], flowTextures[lvl][ping], "Flow[$lvl][$ping]")
            }
        }
        activeFinestFlowTextureId = flowTextures[0][0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        Log.i(
            TAG,
            "ZeroCopyGpuEngine ready (${targetWidth}×${targetHeight}, levels=${pyramidConfig.levelCount}, flow=${if (usesHalfFloatFlow) "RG16F" else "RGBA8"})",
        )
    }

    private fun probeRg16fFboCompleteness(): Boolean {
        val tex = IntArray(1)
        val fbo = IntArray(1)
        return try {
            while (GLES30.glGetError() != GLES30.GL_NO_ERROR) { /* drain */ }
            GLES30.glGenTextures(1, tex, 0)
            GLES30.glGenFramebuffers(1, fbo, 0)
            configureTexture2d(
                texId = tex[0],
                internalFormat = GLES30.GL_RG16F,
                width = 16,
                height = 16,
                format = GLES30.GL_RG,
                type = GLES30.GL_HALF_FLOAT,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER,
                GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D,
                tex[0],
                0,
            )
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            val err = GLES30.glGetError()
            status == GLES30.GL_FRAMEBUFFER_COMPLETE && err == GLES30.GL_NO_ERROR
        } catch (_: Throwable) {
            false
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (fbo[0] != 0) GLES30.glDeleteFramebuffers(1, fbo, 0)
            if (tex[0] != 0) GLES30.glDeleteTextures(1, tex, 0)
        }
    }

    /**
     * Latches the very first decoded hardware frame from `SurfaceTexture` directly into GPU slot 0
     * and builds its on-GPU luma pyramid.
     */
    fun ingestFirstFrame(timeoutMs: Long = 2_500L) {
        awaitAndLatchOesFrame(timeoutMs)
        prevSlot = 0
        currSlot = 0
        blitOesToFrameSlot(slot = 0)
        buildLumaPyramidForSlot(slot = 0)
    }

    /**
     * Advances ping-pong slots in O(1), latches the newly decoded hardware frame directly into
     * `currSlot`, builds ONLY the incoming frame's luma pyramid, and (when [computeFlow] is true)
     * runs coarse-to-fine GPU pyramidal optical flow completely inside GPU memory.
     */
    fun ingestNextFrameAndComputeFlow(computeFlow: Boolean, timeoutMs: Long = 2_500L) {
        awaitAndLatchOesFrame(timeoutMs)
        if (prevSlot == currSlot) {
            prevSlot = 0
            currSlot = 1
        } else {
            val oldCurr = currSlot
            currSlot = prevSlot
            prevSlot = oldCurr
        }
        blitOesToFrameSlot(slot = currSlot)
        buildLumaPyramidForSlot(slot = currSlot)

        if (computeFlow) {
            computePyramidalGpuFlow()
        }
    }

    /**
     * Renders one interpolated (or anchor) frame at [t] in `[0f, 1f]` directly onto the MediaCodec
     * H.264 encoder Surface at [presentationTimeUs] with zero CPU involvement.
     */
    fun renderFrameToEncoder(t: Float, presentationTimeUs: Long) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, targetWidth, targetHeight)

        GLES30.glUseProgram(warpProgram)
        bindQuadAttributes(warpPosLoc, warpTexLoc)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTextures[prevSlot])
        GLES30.glUniform1i(warpPrevFrameLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTextures[currSlot])
        GLES30.glUniform1i(warpCurrFrameLoc, 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeFinestFlowTextureId)
        GLES30.glUniform1i(warpFlowTexLoc, 2)

        val finest = pyramidConfig.finestLevel
        GLES30.glUniform2f(warpFlowGridSizeLoc, finest.width.toFloat(), finest.height.toFloat())
        GLES30.glUniform1f(warpMaxFlowLoc, finest.maxFlowPx)
        GLES30.glUniform1f(warpPackedModeLoc, if (usesHalfFloatFlow) 0f else 1f)
        GLES30.glUniform1f(warpTLoc, t.coerceIn(0f, 1f))

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeUs * 1_000L)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun awaitAndLatchOesFrame(timeoutMs: Long) {
        val st = checkNotNull(surfaceTexture) { "SurfaceTexture released" }
        var remainingNs = timeoutMs * 1_000_000L
        frameLock.withLock {
            while (!frameAvailable) {
                if (remainingNs <= 0L) {
                    throw IllegalStateException("Timed out waiting for decoded GPU SurfaceTexture frame")
                }
                remainingNs = frameCondition.awaitNanos(remainingNs)
            }
            frameAvailable = false
        }
        st.updateTexImage()
        st.getTransformMatrix(rawStMatrix)
    }

    private fun blitOesToFrameSlot(slot: Int) {
        val uprightMatrix = SurfaceTransformHelper.composeUprightStMatrix(
            stMatrix = rawStMatrix,
            containerRotationDegrees = containerRotationDegrees,
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frameFbos[slot])
        GLES30.glViewport(0, 0, targetWidth, targetHeight)

        GLES30.glUseProgram(oesProgram)
        bindQuadAttributes(oesPosLoc, oesTexLoc)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(oesSamplerLoc, 0)
        GLES30.glUniformMatrix4fv(oesStMatrixLoc, 1, false, uprightMatrix, 0)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun buildLumaPyramidForSlot(slot: Int) {
        val base = pyramidConfig.finestLevel
        // Level 0: Full-res upright RGBA8 -> Base GL_R8 luma
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, lumaFbos[slot][0])
        GLES30.glViewport(0, 0, base.width, base.height)
        GLES30.glUseProgram(lumaProgram)
        bindQuadAttributes(lumaPosLoc, lumaTexLoc)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTextures[slot])
        GLES30.glUniform1i(lumaFrameLoc, 0)
        GLES30.glUniform2f(lumaHalfTexelLoc, 0.5f / base.width.toFloat(), 0.5f / base.height.toFloat())
        GLES30.glUniform1f(lumaBt709Loc, if (useBt709) 1f else 0f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        // Levels 1..N-1: 2x Gaussian-box downsample
        GLES30.glUseProgram(downsampleProgram)
        bindQuadAttributes(dsPosLoc, dsTexLoc)
        for (lvl in 1 until pyramidConfig.levelCount) {
            val prevSpec = pyramidConfig.levels[lvl - 1]
            val curSpec = pyramidConfig.levels[lvl]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, lumaFbos[slot][lvl])
            GLES30.glViewport(0, 0, curSpec.width, curSpec.height)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lumaTextures[slot][lvl - 1])
            GLES30.glUniform1i(dsSrcLoc, 0)
            GLES30.glUniform2f(dsSrcTexelLoc, 1f / prevSpec.width.toFloat(), 1f / prevSpec.height.toFloat())
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    private fun computePyramidalGpuFlow() {
        val packedFlag = if (usesHalfFloatFlow) 0f else 1f
        var prevLevelFlowTex = 0
        var prevLevelMaxFlow = 1f
        var latestFlowTex = flowTextures[0][0]

        for (lvl in pyramidConfig.levelCount - 1 downTo 0) {
            val spec = pyramidConfig.levels[lvl]
            val prevLumaTex = lumaTextures[prevSlot][lvl]
            val currLumaTex = lumaTextures[currSlot][lvl]
            val texelX = 1f / spec.width.toFloat()
            val texelY = 1f / spec.height.toFloat()

            var readFlowTex = prevLevelFlowTex
            var readMaxFlow = prevLevelMaxFlow
            var writePing = 0

            // Coarse-to-fine iterative Lucas-Kanade Gauss-Newton warping on GPU
            GLES30.glUseProgram(flowLkProgram)
            bindQuadAttributes(lkPosLoc, lkTexLoc)
            GLES30.glViewport(0, 0, spec.width, spec.height)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevLumaTex)
            GLES30.glUniform1i(lkPrevLumaLoc, 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currLumaTex)
            GLES30.glUniform1i(lkCurrLumaLoc, 1)

            GLES30.glUniform2f(lkTexelSizeLoc, texelX, texelY)
            GLES30.glUniform1f(lkMaxFlowLoc, spec.maxFlowPx)
            GLES30.glUniform1f(lkPackedModeLoc, packedFlag)

            for (iter in 0 until pyramidConfig.iterationsPerLevel) {
                val flowScale = when {
                    iter == 0 && lvl == pyramidConfig.levelCount - 1 -> 0f
                    iter == 0 -> 2f
                    else -> 1f
                }
                val boundInputFlow = if (readFlowTex != 0) readFlowTex else flowTextures[lvl][1 - writePing]

                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, flowFbos[lvl][writePing])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, boundInputFlow)
                GLES30.glUniform1i(lkFlowInLoc, 2)
                GLES30.glUniform1f(lkFlowScaleLoc, flowScale)
                GLES30.glUniform1f(lkPrevMaxFlowLoc, readMaxFlow)

                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

                readFlowTex = flowTextures[lvl][writePing]
                readMaxFlow = spec.maxFlowPx
                writePing = 1 - writePing
            }

            // Luma-guided bilateral smoothing pass to keep edges razor sharp
            GLES30.glUseProgram(flowSmoothProgram)
            bindQuadAttributes(smPosLoc, smTexLoc)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevLumaTex)
            GLES30.glUniform1i(smGuideLumaLoc, 1)
            GLES30.glUniform2f(smTexelSizeLoc, texelX, texelY)
            GLES30.glUniform1f(smMaxFlowLoc, spec.maxFlowPx)
            GLES30.glUniform1f(smPackedModeLoc, packedFlag)

            for (pass in 0 until pyramidConfig.smoothPasses) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, flowFbos[lvl][writePing])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, readFlowTex)
                GLES30.glUniform1i(smFlowInLoc, 0)

                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

                readFlowTex = flowTextures[lvl][writePing]
                writePing = 1 - writePing
            }

            prevLevelFlowTex = readFlowTex
            prevLevelMaxFlow = spec.maxFlowPx
            latestFlowTex = readFlowTex
        }

        activeFinestFlowTextureId = latestFlowTex
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun bindQuadAttributes(posLoc: Int, texLoc: Int) {
        if (posLoc >= 0) {
            GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 0, quadPosBuffer)
            GLES30.glEnableVertexAttribArray(posLoc)
        }
        if (texLoc >= 0) {
            GLES30.glVertexAttribPointer(texLoc, 2, GLES30.GL_FLOAT, false, 0, quadTexBuffer)
            GLES30.glEnableVertexAttribArray(texLoc)
        }
    }

    private fun configureTexture2d(
        texId: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
    ) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, internalFormat,
            width, height, 0,
            format, type, null,
        )
    }

    private fun attachFbo(fboId: Int, texId: Int, label: String) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            texId,
            0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        require(status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            "ZeroCopyGpuEngine FBO incomplete for $label (status=0x${status.toString(16)})"
        }
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = try {
            compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        } catch (t: Throwable) {
            GLES30.glDeleteShader(vs)
            throw t
        }
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (status[0] == 0) {
            val info = GLES30.glGetProgramInfoLog(prog)
            GLES30.glDeleteProgram(prog)
            throw IllegalStateException("ZeroCopyGpuEngine GL program link failed: $info")
        }
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("ZeroCopyGpuEngine GL shader compile failed: $info")
        }
        return shader
    }

    fun release() {
        if (released) return
        released = true

        runCatching { internalDecodeSurface?.release() }
        internalDecodeSurface = null
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        runCatching { syncThread?.quitSafely() }
        syncThread = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                if (oesTextureId != 0) {
                    GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                    oesTextureId = 0
                }
                GLES30.glDeleteFramebuffers(frameFbos.size, frameFbos, 0)
                GLES30.glDeleteTextures(frameTextures.size, frameTextures, 0)
                for (slot in 0..1) {
                    GLES30.glDeleteFramebuffers(lumaFbos[slot].size, lumaFbos[slot], 0)
                    GLES30.glDeleteTextures(lumaTextures[slot].size, lumaTextures[slot], 0)
                }
                for (lvl in 0 until pyramidConfig.levelCount) {
                    GLES30.glDeleteFramebuffers(flowFbos[lvl].size, flowFbos[lvl], 0)
                    GLES30.glDeleteTextures(flowTextures[lvl].size, flowTextures[lvl], 0)
                }
                listOf(
                    oesProgram,
                    lumaProgram,
                    downsampleProgram,
                    flowLkProgram,
                    flowSmoothProgram,
                    warpProgram,
                ).forEach { prog ->
                    if (prog != 0) GLES30.glDeleteProgram(prog)
                }
            }
        }

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
            }
            runCatching { EGL14.eglTerminate(eglDisplay) }
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    companion object {
        private const val TAG = "ZeroCopyGpuEngine"
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
