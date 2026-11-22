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

/**
 * Headless EGL14 + OpenGL ES 3.0 bidirectional optical-flow warping renderer.
 *
 * Implements the exact GLSL ES 3.0 warping mathematics:
 *   coordPrev = vTexCoord - flow * uT / uTexSize
 *   coordCurr = vTexCoord + flow * (1.0 - uT) / uTexSize
 *   fragColor = mix(colorPrev, colorCurr, uT)
 *
 * Key optimizations preserved & improved:
 * - GL_UNPACK_ALIGNMENT = 1 & GL_PACK_ALIGNMENT = 1 for cropped/odd resolutions.
 * - GL_NEAREST on float optical flow texture (GL_RG32F) for strict GLES 3.0 compliance.
 * - Prev/Curr/Flow textures uploaded ONCE outside the intermediate-frame interpolation loop.
 * - Renders directly into the MediaCodec H.264 encoder Surface with rotation applied in-shader,
 *   eliminating glReadPixels CPU bottlenecks and BGR/RGB "Smurf Vision" color swaps.
 */
class EglWarpingRenderer(
    private val encoderSurface: Surface,
    private val srcWidth: Int,
    private val srcHeight: Int,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val rotationDegrees: Int,
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program: Int = 0
    private var vertexShader: Int = 0
    private var fragmentShader: Int = 0
    private val textures = IntArray(3)

    private var posLoc = -1
    private var texLoc = -1
    private var texPrevLoc = -1
    private var texCurrLoc = -1
    private var texFlowLoc = -1
    private var texSizeLoc = -1
    private var tLoc = -1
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
            // Fallback without EGL_RECORDABLE_ANDROID if driver is strict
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

        val config = configs[0]!!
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

        // Prevent memory alignment crashes on cropped / odd-resolution textures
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
        val fragSource = if (packedFallback) FRAGMENT_SHADER_PACKED_FALLBACK else FRAGMENT_SHADER_RG32F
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
        texPrevLoc = GLES30.glGetUniformLocation(program, "uTexPrev")
        texCurrLoc = GLES30.glGetUniformLocation(program, "uTexCurr")
        texFlowLoc = GLES30.glGetUniformLocation(program, "uTexFlow")
        texSizeLoc = GLES30.glGetUniformLocation(program, "uTexSize")
        tLoc = GLES30.glGetUniformLocation(program, "uT")
        packedFlowScaleLoc = GLES30.glGetUniformLocation(program, "uFlowMaxMag")

        GLES30.glUniform2f(texSizeLoc, srcWidth.toFloat(), srcHeight.toFloat())
        GLES30.glUniform1i(texPrevLoc, 0)
        GLES30.glUniform1i(texCurrLoc, 1)
        GLES30.glUniform1i(texFlowLoc, 2)

        GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 0, vertexBuffer)
        GLES30.glEnableVertexAttribArray(posLoc)
        GLES30.glVertexAttribPointer(texLoc, 2, GLES30.GL_FLOAT, false, 0, texCoordBuffer)
        GLES30.glEnableVertexAttribArray(texLoc)

        if (textures[0] == 0) {
            GLES30.glGenTextures(3, textures, 0)
        }
        for (i in 0 until 3) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[i])
            // Float textures (optical flow) require GL_NEAREST to function reliably in GLES 3.0
            val filter = if (i == 2 && !packedFallback) GLES30.GL_NEAREST else GLES30.GL_LINEAR
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
    }

    /**
     * Uploads prevFrame, currFrame, and optical flow field ONCE outside the intermediate-frame loop.
     */
    fun uploadPairAndFlow(
        prevRgba: ByteBuffer,
        currRgba: ByteBuffer,
        flowField: FlowField,
    ) {
        prevRgba.position(0)
        currRgba.position(0)

        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA,
            srcWidth, srcHeight, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, prevRgba,
        )

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[1])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA,
            srcWidth, srcHeight, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, currRgba,
        )

        uploadFlowTexture(flowField)
    }

    /**
     * Uploads a single frame to both prev & curr with zero flow for the very first frame.
     */
    fun uploadSingleFrame(frameRgba: ByteBuffer) {
        val zeroFlow = FlowField(width = 2, height = 2, data = FloatArray(8))
        uploadPairAndFlow(frameRgba, frameRgba, zeroFlow)
    }

    private fun uploadFlowTexture(flowField: FlowField) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[2])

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

            // Clear stale errors before testing GL_RG32F upload
            while (GLES30.glGetError() != GLES30.GL_NO_ERROR) Unit

            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG32F,
                flowField.width, flowField.height, 0,
                GLES30.GL_RG, GLES30.GL_FLOAT, buf,
            )

            val err = GLES30.glGetError()
            if (err != GLES30.GL_NO_ERROR) {
                Log.w(TAG, "GL_RG32F returned error $err on this GPU driver; switching to packed RGBA8 flow texture.")
                initGlProgram(packedFallback = true)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[2])
                uploadPackedFlow(flowField)
            }
        } else {
            uploadPackedFlow(flowField)
        }
    }

    private fun uploadPackedFlow(flowField: FlowField) {
        var maxMag = 1f
        for (v in flowField.data) {
            val a = kotlin.math.abs(v)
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
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA,
            flowField.width, flowField.height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf,
        )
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
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (textures[0] != 0) {
                GLES30.glDeleteTextures(3, textures, 0)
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
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            // Do NOT call eglTerminate on EGL_DEFAULT_DISPLAY: Android's HWUI / Compose RenderThread
            // shares the process-wide default EGL display on many Adreno/Mali real-device drivers.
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

        private const val FRAGMENT_SHADER_RG32F =
            """#version 300 es
precision mediump float;
uniform sampler2D uTexPrev;
uniform sampler2D uTexCurr;
uniform sampler2D uTexFlow;
uniform float uT;
uniform vec2 uTexSize;
in vec2 vTexCoord;
out vec4 fragColor;
void main() {
  vec2 flow = texture(uTexFlow, vTexCoord).rg;

  // Bidirectional optical-flow warping for past/future pixel interpolation
  vec2 coordPrev = clamp(vTexCoord - flow * uT / uTexSize, vec2(0.0), vec2(1.0));
  vec2 coordCurr = clamp(vTexCoord + flow * (1.0 - uT) / uTexSize, vec2(0.0), vec2(1.0));

  vec4 colorPrev = texture(uTexPrev, coordPrev);
  vec4 colorCurr = texture(uTexCurr, coordCurr);

  fragColor = mix(colorPrev, colorCurr, uT);
}
"""

        private const val FRAGMENT_SHADER_PACKED_FALLBACK =
            """#version 300 es
precision mediump float;
uniform sampler2D uTexPrev;
uniform sampler2D uTexCurr;
uniform sampler2D uTexFlow;
uniform float uT;
uniform vec2 uTexSize;
uniform float uFlowMaxMag;
in vec2 vTexCoord;
out vec4 fragColor;
void main() {
  vec4 packed = texture(uTexFlow, vTexCoord);
  float nx = (packed.r * 255.0 * 256.0 + packed.g * 255.0) / 65535.0;
  float ny = (packed.b * 255.0 * 256.0 + packed.a * 255.0) / 65535.0;
  vec2 flow = (vec2(nx, ny) * 2.0 - 1.0) * uFlowMaxMag;

  vec2 coordPrev = clamp(vTexCoord - flow * uT / uTexSize, vec2(0.0), vec2(1.0));
  vec2 coordCurr = clamp(vTexCoord + flow * (1.0 - uT) / uTexSize, vec2(0.0), vec2(1.0));

  vec4 colorPrev = texture(uTexPrev, coordPrev);
  vec4 colorCurr = texture(uTexCurr, coordCurr);

  fragColor = mix(colorPrev, colorCurr, uT);
}
"""
    }
}
