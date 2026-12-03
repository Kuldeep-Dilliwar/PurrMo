package com.example.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single pyramid resolution level for on-GPU coarse-to-fine optical flow estimation.
 */
data class GpuFlowLevel(
    val width: Int,
    val height: Int,
    val maxFlowPx: Float,
)

/**
 * Complete GPU optical-flow pyramid budget tailored to the video dimensions and user smoothness preset.
 */
data class GpuFlowPyramidConfig(
    val levels: List<GpuFlowLevel>,
    val iterationsPerLevel: Int,
    val smoothPasses: Int,
) {
    val finestLevel: GpuFlowLevel
        get() = levels.first()

    val levelCount: Int
        get() = levels.size

    companion object {
        private const val MIN_LEVEL_DIM = 24

        fun forPreset(
            targetWidth: Int,
            targetHeight: Int,
            preset: SmoothnessPreset,
        ): GpuFlowPyramidConfig {
            val safeW = targetWidth.coerceAtLeast(32)
            val safeH = targetHeight.coerceAtLeast(32)

            val (maxLongSide, maxLevels, iterations, smoothPasses) = when (preset) {
                SmoothnessPreset.FAST -> Quad(256, 3, 2, 1)
                SmoothnessPreset.BALANCED -> Quad(320, 4, 3, 1)
                SmoothnessPreset.SILKY -> Quad(400, 4, 4, 2)
            }

            val longSide = max(safeW, safeH)
            val scale = if (longSide > maxLongSide) {
                maxLongSide.toFloat() / longSide.toFloat()
            } else {
                1f
            }

            val baseW = alignEven((safeW * scale).roundToInt().coerceAtLeast(MIN_LEVEL_DIM))
            val baseH = alignEven((safeH * scale).roundToInt().coerceAtLeast(MIN_LEVEL_DIM))
            val baseMaxFlow = (max(baseW, baseH) * 0.14f).coerceIn(16f, 64f)

            val levels = mutableListOf<GpuFlowLevel>()
            var curW = baseW
            var curH = baseH
            var curMaxFlow = baseMaxFlow

            for (i in 0 until maxLevels) {
                levels.add(GpuFlowLevel(width = curW, height = curH, maxFlowPx = curMaxFlow))
                val nextW = alignEven(curW / 2)
                val nextH = alignEven(curH / 2)
                if (nextW < MIN_LEVEL_DIM || nextH < MIN_LEVEL_DIM) {
                    break
                }
                curW = nextW
                curH = nextH
                curMaxFlow = (curMaxFlow * 0.5f).coerceAtLeast(8f)
            }

            return GpuFlowPyramidConfig(
                levels = levels,
                iterationsPerLevel = iterations,
                smoothPasses = smoothPasses,
            )
        }

        private fun alignEven(v: Int): Int = ((v + 1) / 2) * 2

        private data class Quad(
            val maxLongSide: Int,
            val maxLevels: Int,
            val iterations: Int,
            val smoothPasses: Int,
        )
    }
}

/**
 * Parsed OpenGL ES 3.0 GPU extension support flags probed off-thread for PurrMo's zero-copy engine.
 */
data class GpuExtensionSupport(
    val supportsZeroCopyOes: Boolean,
    val supportsOesEssl3: Boolean,
    val supportsHalfFloatColorBuffer: Boolean,
) {
    companion object {
        fun parse(extensionsString: String?): GpuExtensionSupport {
            if (extensionsString.isNullOrBlank()) {
                return GpuExtensionSupport(
                    supportsZeroCopyOes = false,
                    supportsOesEssl3 = false,
                    supportsHalfFloatColorBuffer = false,
                )
            }
            val tokens = extensionsString
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .toSet()

            val hasEssl3 = "GL_OES_EGL_image_external_essl3" in tokens
            val hasOes = hasEssl3 || "GL_OES_EGL_image_external" in tokens
            val hasHalfFloat = "GL_EXT_color_buffer_half_float" in tokens ||
                "GL_EXT_color_buffer_float" in tokens

            return GpuExtensionSupport(
                supportsZeroCopyOes = hasOes,
                supportsOesEssl3 = hasEssl3,
                supportsHalfFloatColorBuffer = hasHalfFloat,
            )
        }
    }
}

/**
 * Pure Kotlin helper for composing `SurfaceTexture.getTransformMatrix()` with video container
 * `KEY_ROTATION` safely across all Android OEM MediaCodec implementations so portrait and
 * upside-down videos are rotated exactly once (never double-rotated).
 */
object SurfaceTransformHelper {

    /**
     * Returns `true` if a 4×4 column-major `SurfaceTexture` matrix already swaps the U/V axes
     * (indicating Android's `MediaCodec` already baked a 90° or 270° rotation into the surface).
     */
    fun isMatrixAxisRotated90Or270(stMatrix: FloatArray): Boolean {
        if (stMatrix.size < 16) return false
        return abs(stMatrix[1]) > 0.5f || abs(stMatrix[4]) > 0.5f
    }

    /**
     * Returns `true` if the `SurfaceTexture` matrix already reflects a 180° orientation inversion
     * (negative horizontal X-axis scaling).
     */
    fun isMatrixFlipped180(stMatrix: FloatArray): Boolean {
        if (stMatrix.size < 16) return false
        return stMatrix[0] < -0.5f
    }

    /**
     * Composes an upright 4×4 column-major UV transform matrix for sampling `GL_TEXTURE_EXTERNAL_OES`.
     * - If `MediaCodec` already applied `KEY_ROTATION` into [stMatrix], returns [stMatrix] as-is.
     * - If an OEM decoder left [stMatrix] unrotated despite non-zero [containerRotationDegrees],
     *   applies the missing centered UV rotation so the resulting FBO is guaranteed upright.
     */
    fun composeUprightStMatrix(
        stMatrix: FloatArray,
        containerRotationDegrees: Int,
    ): FloatArray {
        require(stMatrix.size >= 16) { "SurfaceTexture matrix must have 16 floats" }
        val normalizedRot = ((containerRotationDegrees % 360) + 360) % 360
        if (normalizedRot == 0) {
            return stMatrix.copyOf(16)
        }

        val alreadyApplied = when (normalizedRot) {
            90, 270 -> isMatrixAxisRotated90Or270(stMatrix)
            180 -> isMatrixFlipped180(stMatrix)
            else -> true
        }
        if (alreadyApplied) {
            return stMatrix.copyOf(16)
        }

        val rotMat = buildCenteredUvRotationMatrix(normalizedRot)
        return multiply4x4(stMatrix, rotMat)
    }

    /**
     * Builds a 4×4 column-major UV rotation matrix around texture center `(0.5, 0.5)` matching
     * Android clockwise video display rotation semantics (`90`, `180`, `270`).
     */
    fun buildCenteredUvRotationMatrix(clockwiseDegrees: Int): FloatArray {
        val deg = ((clockwiseDegrees % 360) + 360) % 360
        // Column-major 4x4: M * [u, v, 0, 1]^T
        // Output upright quad has u=[0..1] left->right, v=[0..1] bottom->top.
        return when (deg) {
            // 90° CW display: upright (u, v) samples source (1 - v, u)
            90 -> floatArrayOf(
                0f, 1f, 0f, 0f,
                -1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f,
                1f, 0f, 0f, 1f,
            )
            // 180° display: upright (u, v) samples source (1 - u, 1 - v)
            180 -> floatArrayOf(
                -1f, 0f, 0f, 0f,
                0f, -1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                1f, 1f, 0f, 1f,
            )
            // 270° CW display: upright (u, v) samples source (v, 1 - u)
            270 -> floatArrayOf(
                0f, -1f, 0f, 0f,
                1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 1f, 0f, 1f,
            )
            else -> identity4x4()
        }
    }

    fun identity4x4(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    /**
     * Multiplies two column-major 4×4 matrices (`lhs * rhs`).
     */
    fun multiply4x4(lhs: FloatArray, rhs: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += lhs[k * 4 + row] * rhs[col * 4 + k]
                }
                out[col * 4 + row] = sum
            }
        }
        return out
    }

    /**
     * Applies a column-major 4×4 matrix to a 2D UV coordinate `(u, v, 0, 1)`.
     */
    fun transformUv(matrix: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val outU = matrix[0] * u + matrix[4] * v + matrix[12]
        val outV = matrix[1] * u + matrix[5] * v + matrix[13]
        return outU to outV
    }
}
