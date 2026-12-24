package com.example.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs

/**
 * Headless EGL14 + OpenGL ES 3.0 bidirectional optical-flow warping renderer with:
 *
 * 1. **Direct Planar YUV420 (`GL_R8`) GPU Upload**: Eliminates the single-threaded CPU YUV→RGBA
 *    conversion bottleneck and shrinks CPU→GPU upload bandwidth by 2.6× per frame.
 * 2. **O(1) Ping-Pong Texture Swapping + `glTexSubImage2D`**: Allocates texture storage ONCE and
 *    swaps `prev` ↔ `curr` handles in zero time so only ONE incoming frame uploads per beat
 *    (5.3× total bandwidth reduction at 1080p/4K!).
 * 3. **True ITU-R BT.709 (HD) / BT.601 (SD) In-Shader Color Conversion**: Sharper, more faithful
 *    HD color reproduction directly inside the GLSL ES 3.0 warping shader.
 * 4. **Strict GLES 3.0 Compliance**: `GL_UNPACK_ALIGNMENT = 1`, `GL_NEAREST` on `GL_RG32F` flow
 *    with automatic RGBA8 packed fallback if a GPU driver rejects `GL_RG32F`.
 */
class EglWarpingRenderer(
    private val encoderSurface: Surface,
    private val srcWidth: Int,
    private val srcHeight: Int,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val rotationDegrees: Int,
    private val useBt709: Boolean,
) {
    private val chromaWidth = (srcWidth / 2).coerceAtLeast(1)
    private val chromaHeight = (srcHeight / 2).coerceAtLeast(1)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program: Int = 0
    private var vertexShader: Int = 0
    private var fragmentShader: Int = 0

    // 7 textures:
    // Slot 0: [0]=Y0, [1]=U0, [2]=V0
    // Slot 1: [3]=Y1, [4]=U1, [5]=V1
    // Flow  : [6]=Flow (RG32F or RGBA8 fallback)
    private val textures = IntArray(7)
    private var prevSlot = 0
    private var currSlot = 0
    private var allocatedFlowW = -1
    private var allocatedFlowH = -1

    private var posLoc = -1
    private var texLoc = -1
    private var texPrevYLoc = -1
    private var texPrevULoc = -1
    private var texPrevVLoc = -1
    private var texCurrYLoc = -1
    private var texCurrULoc = -1
    private var texCurrVLoc = -1
    private var texFlowLoc = -1
    private var texSizeLoc = -1
    private var tLoc = -1
    private var useBt709Loc = -1
    private var packedFlowScaleLoc = -1

    private var usePackedFlowFallback = false
    private var flowFloatBuffer: FloatBuffer? = null
    private var flowPackedByteBuffer: ByteBuffer? = null

    private val vertexBuffer: FloatBuffer
    private val texCoordBuffer: FloatBuffer

    init {
        val vertices = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )
        // Map top-down image buffer (v=0 is top row) to upright GL surface (+y is top),
        // applying display rotation directly in texture-coordinate space (zero CPU rotation copy).
        val texCoords = when (rotationDegrees % 360) {
            90 -> floatArrayOf(
                1f, 1f,
                1f, 0f,
                0f, 1f,
                0f, 0f,
            )
            180 -> floatArrayOf(
                1f, 0f,
                0f, 0f,
                1f, 1f,
                0f, 1f,
            )
            270 -> floatArrayOf(
                0f, 0f,
                0f, 1f,
                1f, 0f,
                1f, 1f,
            )
            else -> floatArrayOf(
                0f, 1f,
                1f, 1f,
                0f, 0f,
                1f, 0f,
            )
        }

        vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }

        texCoordBuffer = ByteBuffer.allocateDirect(texCoords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(texCoords)
                position(0)
            }

        initEgl()
        initGlProgram(packedFallback = false)
        allocateYuvTextureStorage()
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        require(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }

        val version = IntArray(2)
        require(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to initialize EGL14" }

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
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_NONE,
            )
            chosen = EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
            require(chosen && numConfigs[0] > 0 && configs[0] != null) { "Unable to choose GLES 3.0 EGLConfig" }
        }

        val config = configs[0] ?: error("Unable to choose GLES 3.0 EGLConfig")
        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        require(eglContext != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL GLES 3.0 context" }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, encoderSurface, surfaceAttribs, 0)
        require(eglSurface != EGL14.EGL_NO_SURFACE) { "Failed to create EGL window surface" }

        require(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            "eglMakeCurrent failed"
        }

        // Prevent row alignment crashes on any non-4-byte-aligned resolution (e.g., 1080p / cropped)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
    }

    private fun initGlProgram(packedFallback: Boolean) {
        usePackedFlowFallback = packedFallback
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            GLES30.glDeleteShader(vertexShader)
            GLES30.glDeleteShader(fragmentShader)
        }

        vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragSource = if (packedFallback) FRAGMENT_SHADER_YUV_PACKED else FRAGMENT_SHADER_YUV_RG32F
        fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSource)

        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val info = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("GLES3 program link failed: $info")
        }

        GLES30.glUseProgram(program)
        posLoc = GLES30.glGetAttribLocation(program, "aPosition")
        texLoc = GLES30.glGetAttribLocation(program, "aTexCoord")
        texPrevYLoc = GLES30.glGetUniformLocation(program, "uTexPrevY")
        texPrevULoc = GLES30.glGetUniformLocation(program, "uTexPrevU")
        texPrevVLoc = GLES30.glGetUniformLocation(program, "uTexPrevV")
        texCurrYLoc = GLES30.glGetUniformLocation(program, "uTexCurrY")
        texCurrULoc = GLES30.glGetUniformLocation(program, "uTexCurrU")
        texCurrVLoc = GLES30.glGetUniformLocation(program, "uTexCurrV")
        texFlowLoc = GLES30.glGetUniformLocation(program, "uTexFlow")
        texSizeLoc = GLES30.glGetUniformLocation(program, "uTexSize")
        tLoc = GLES30.glGetUniformLocation(program, "uT")
        useBt709Loc = GLES30.glGetUniformLocation(program, "uUseBt709")
        packedFlowScaleLoc = GLES30.glGetUniformLocation(program, "uFlowMaxMag")

        GLES30.glUniform2f(texSizeLoc, srcWidth.toFloat(), srcHeight.toFloat())
        GLES30.glUniform1i(useBt709Loc, if (useBt709) 1 else 0)
        GLES30.glUniform1i(texPrevYLoc, 0)
        GLES30.glUniform1i(texPrevULoc, 1)
        GLES30.glUniform1i(texPrevVLoc, 2)
        GLES30.glUniform1i(texCurrYLoc, 3)
        GLES30.glUniform1i(texCurrULoc, 4)
        GLES30.glUniform1i(texCurrVLoc, 5)
        GLES30.glUniform1i(texFlowLoc, 6)

        GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 0, vertexBuffer)
        GLES30.glEnableVertexAttribArray(posLoc)
        GLES30.glVertexAttribPointer(texLoc, 2, GLES30.GL_FLOAT, false, 0, texCoordBuffer)
        GLES30.glEnableVertexAttribArray(texLoc)

        if (textures[0] == 0) {
            GLES30.glGenTextures(textures.size, textures, 0)
        }
        for (i in textures.indices) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[i])
            val filter = if (i == TEX_FLOW_INDEX && !packedFallback) GLES30.GL_NEAREST else GLES30.GL_LINEAR
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        allocatedFlowW = -1
        allocatedFlowH = -1
    }

    /**
     * Pre-allocates all 6 planar `GL_R8` YUV textures ONCE so every frame update uses fast
     * `glTexSubImage2D` with zero driver storage reallocation.
     */
    private fun allocateYuvTextureStorage() {
        for (slot in 0..1) {
            val base = slot * 3
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base])
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
                srcWidth, srcHeight, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, null,
            )

            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base + 1])
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
                chromaWidth, chromaHeight, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, null,
            )

            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base + 2])
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
                chromaWidth, chromaHeight, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, null,
            )
        }
    }

    /**
     * Uploads the very first anchor frame into slot 0 and binds both prev & curr to slot 0
     * with a tiny zero-flow texture.
     */
    fun uploadFirstFrame(yBuf: ByteBuffer, uBuf: ByteBuffer, vBuf: ByteBuffer) {
        prevSlot = 0
        currSlot = 0
        GLES30.glUseProgram(program)
        uploadYuvIntoSlot(slot = 0, yBuf = yBuf, uBuf = uBuf, vBuf = vBuf)
        bindSlotTextureUnits()
        uploadFlowTexture(FlowField(width = 2, height = 2, data = FloatArray(8)))
    }

    /**
     * Ping-pong advances `prevSlot <- currSlot`, uploads ONLY the single incoming frame into the
     * free slot via `glTexSubImage2D`, and uploads the optical flow field ONCE outside the
     * intermediate-frame interpolation loop.
     */
    fun advanceAndUploadNextFrame(
        yBuf: ByteBuffer,
        uBuf: ByteBuffer,
        vBuf: ByteBuffer,
        flowField: FlowField,
    ) {
        if (prevSlot == currSlot) {
            prevSlot = 0
            currSlot = 1
        } else {
            val oldCurr = currSlot
            currSlot = prevSlot
            prevSlot = oldCurr
        }

        GLES30.glUseProgram(program)
        uploadYuvIntoSlot(slot = currSlot, yBuf = yBuf, uBuf = uBuf, vBuf = vBuf)
        bindSlotTextureUnits()
        uploadFlowTexture(flowField)
    }

    private fun uploadYuvIntoSlot(
        slot: Int,
        yBuf: ByteBuffer,
        uBuf: ByteBuffer,
        vBuf: ByteBuffer,
    ) {
        val base = slot * 3
        yBuf.position(0)
        uBuf.position(0)
        vBuf.position(0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base])
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0,
            srcWidth, srcHeight,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, yBuf,
        )

        GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base + 1])
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0,
            chromaWidth, chromaHeight,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, uBuf,
        )

        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[base + 2])
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0,
            chromaWidth, chromaHeight,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, vBuf,
        )
    }

    private fun bindSlotTextureUnits() {
        val prevBase = prevSlot * 3
        val currBase = currSlot * 3

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[prevBase])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[prevBase + 1])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[prevBase + 2])

        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[currBase])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[currBase + 1])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[currBase + 2])
    }

    private fun uploadFlowTexture(flowField: FlowField) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[TEX_FLOW_INDEX])

        val sameDims = allocatedFlowW == flowField.width && allocatedFlowH == flowField.height

        if (!usePackedFlowFallback) {
            val neededFloats = flowField.data.size
            val buf = flowFloatBuffer?.takeIf { it.capacity() >= neededFloats }
                ?: ByteBuffer.allocateDirect(neededFloats * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .also { flowFloatBuffer = it }
            buf.clear()
            buf.put(flowField.data)
            buf.position(0)

            if (sameDims) {
                GLES30.glTexSubImage2D(
                    GLES30.GL_TEXTURE_2D, 0, 0, 0,
                    flowField.width, flowField.height,
                    GLES30.GL_RG, GLES30.GL_FLOAT, buf,
                )
            } else {
                while (GLES30.glGetError() != GLES30.GL_NO_ERROR) {
                    // Drain any prior GL errors before probing GL_RG32F support
                }
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG32F,
                    flowField.width, flowField.height, 0,
                    GLES30.GL_RG, GLES30.GL_FLOAT, buf,
                )
                val err = GLES30.glGetError()
                if (err != GLES30.GL_NO_ERROR) {
                    Log.w(TAG, "GL_RG32F returned error $err on this GPU driver; switching to packed RGBA8 flow.")
                    initGlProgram(packedFallback = true)
                    bindSlotTextureUnits()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[TEX_FLOW_INDEX])
                    uploadPackedFlow(flowField, reuseStorage = false)
                } else {
                    allocatedFlowW = flowField.width
                    allocatedFlowH = flowField.height
                }
            }
        } else {
            uploadPackedFlow(flowField, reuseStorage = sameDims)
        }
    }

    private fun uploadPackedFlow(flowField: FlowField, reuseStorage: Boolean) {
        var maxMag = 1f
        for (v in flowField.data) {
            val a = abs(v)
            if (a > maxMag) maxMag = a
        }
        val pixels = flowField.width * flowField.height
        val buf = flowPackedByteBuffer?.takeIf { it.capacity() >= pixels * 4 }
            ?: ByteBuffer.allocateDirect(pixels * 4).also { flowPackedByteBuffer = it }
        buf.clear()

        for (i in 0 until pixels) {
            val nx = ((flowField.data[i * 2] / maxMag) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val ny = ((flowField.data[i * 2 + 1] / maxMag) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val ix = (nx * 65535f).toInt().coerceIn(0, 65535)
            val iy = (ny * 65535f).toInt().coerceIn(0, 65535)
            buf.put(((ix shr 8) and 0xFF).toByte())
            buf.put((ix and 0xFF).toByte())
            buf.put(((iy shr 8) and 0xFF).toByte())
            buf.put((iy and 0xFF).toByte())
        }
        buf.position(0)
        GLES30.glUniform1f(packedFlowScaleLoc, maxMag)
        if (reuseStorage) {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0,
                flowField.width, flowField.height,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf,
            )
        } else {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA,
                flowField.width, flowField.height, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf,
            )
            allocatedFlowW = flowField.width
            allocatedFlowH = flowField.height
        }
    }

    /**
     * Draws one interpolated (or anchor) frame at time [t] in [0f, 1f] and submits it to the
     * MediaCodec encoder surface at [presentationTimeUs].
     */
    fun renderFrame(t: Float, presentationTimeUs: Long) {
        GLES30.glUseProgram(program)
        GLES30.glUniform1f(tLoc, t)
        GLES30.glViewport(0, 0, targetWidth, targetHeight)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeUs * 1000L)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (eglContext != EGL14.EGL_NO_CONTEXT && eglSurface != EGL14.EGL_NO_SURFACE) {
                val isCurrent = EGL14.eglGetCurrentContext() == eglContext ||
                    EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                if (isCurrent) {
                    if (textures[0] != 0) {
                        GLES30.glDeleteTextures(textures.size, textures, 0)
                        textures.fill(0)
                    }
                    if (program != 0) {
                        GLES30.glDeleteProgram(program)
                        program = 0
                    }
                    if (vertexShader != 0) {
                        GLES30.glDeleteShader(vertexShader)
                        vertexShader = 0
                    }
                    if (fragmentShader != 0) {
                        GLES30.glDeleteShader(fragmentShader)
                        fragmentShader = 0
                    }
                }
            }
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            // Do NOT call eglTerminate on EGL_DEFAULT_DISPLAY: Android's HWUI / Compose RenderThread
            // shares the process-wide default EGL display on Adreno/Mali real-device drivers.
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val info = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("Error compiling GLES3 shader: $info")
        }
        return shader
    }

    companion object {
        private const val TAG = "EglWarpingRenderer"
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val TEX_FLOW_INDEX = 6

        private const val VERTEX_SHADER =
            """#version 300 es
in vec4 aPosition;
in vec2 aTexCoord;
out vec2 vTexCoord;
void main() {
  gl_Position = aPosition;
  vTexCoord = aTexCoord;
}
"""

        private const val YUV_TO_RGB_FUNC =
            """
vec3 yuvToRgb(float yRaw, float uRaw, float vRaw) {
  float y = max(0.0, (yRaw - 0.0627451) * 1.16438356);
  float u = uRaw - 0.5;
  float v = vRaw - 0.5;
  if (uUseBt709 == 1) {
    return clamp(vec3(
      y + 1.792741 * v,
      y - 0.213249 * u - 0.532909 * v,
      y + 2.112402 * u
    ), 0.0, 1.0);
  } else {
    return clamp(vec3(
      y + 1.596027 * v,
      y - 0.391762 * u - 0.812968 * v,
      y + 2.017232 * u
    ), 0.0, 1.0);
  }
}
"""

        private const val FRAGMENT_SHADER_YUV_RG32F =
            """#version 300 es
precision mediump float;
uniform sampler2D uTexPrevY;
uniform sampler2D uTexPrevU;
uniform sampler2D uTexPrevV;
uniform sampler2D uTexCurrY;
uniform sampler2D uTexCurrU;
uniform sampler2D uTexCurrV;
uniform sampler2D uTexFlow;
uniform float uT;
uniform vec2 uTexSize;
uniform int uUseBt709;
in vec2 vTexCoord;
out vec4 fragColor;
$YUV_TO_RGB_FUNC
void main() {
  vec2 flow = texture(uTexFlow, vTexCoord).rg;

  // Bidirectional optical-flow warping for past/future pixel interpolation
  vec2 coordPrev = clamp(vTexCoord - flow * uT / uTexSize, vec2(0.0), vec2(1.0));
  vec2 coordCurr = clamp(vTexCoord + flow * (1.0 - uT) / uTexSize, vec2(0.0), vec2(1.0));

  vec3 colorPrev = yuvToRgb(
    texture(uTexPrevY, coordPrev).r,
    texture(uTexPrevU, coordPrev).r,
    texture(uTexPrevV, coordPrev).r
  );
  vec3 colorCurr = yuvToRgb(
    texture(uTexCurrY, coordCurr).r,
    texture(uTexCurrU, coordCurr).r,
    texture(uTexCurrV, coordCurr).r
  );

  fragColor = vec4(mix(colorPrev, colorCurr, uT), 1.0);
}
"""

        private const val FRAGMENT_SHADER_YUV_PACKED =
            """#version 300 es
precision mediump float;
uniform sampler2D uTexPrevY;
uniform sampler2D uTexPrevU;
uniform sampler2D uTexPrevV;
uniform sampler2D uTexCurrY;
uniform sampler2D uTexCurrU;
uniform sampler2D uTexCurrV;
uniform sampler2D uTexFlow;
uniform float uT;
uniform vec2 uTexSize;
uniform int uUseBt709;
uniform float uFlowMaxMag;
in vec2 vTexCoord;
out vec4 fragColor;
$YUV_TO_RGB_FUNC
void main() {
  vec4 packed = texture(uTexFlow, vTexCoord);
  float nx = (packed.r * 255.0 * 256.0 + packed.g * 255.0) / 65535.0;
  float ny = (packed.b * 255.0 * 256.0 + packed.a * 255.0) / 65535.0;
  vec2 flow = (vec2(nx, ny) * 2.0 - 1.0) * uFlowMaxMag;

  vec2 coordPrev = clamp(vTexCoord - flow * uT / uTexSize, vec2(0.0), vec2(1.0));
  vec2 coordCurr = clamp(vTexCoord + flow * (1.0 - uT) / uTexSize, vec2(0.0), vec2(1.0));

  vec3 colorPrev = yuvToRgb(
    texture(uTexPrevY, coordPrev).r,
    texture(uTexPrevU, coordPrev).r,
    texture(uTexPrevV, coordPrev).r
  );
  vec3 colorCurr = yuvToRgb(
    texture(uTexCurrY, coordCurr).r,
    texture(uTexCurrU, coordCurr).r,
    texture(uTexCurrV, coordCurr).r
  );

  fragColor = vec4(mix(colorPrev, colorCurr, uT), 1.0);
}
"""
    }
}
