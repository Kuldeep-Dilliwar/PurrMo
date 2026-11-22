package com.example.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dense optical flow result packed as interleaved (dx, dy) float vectors in full-frame pixel units,
 * ready for direct upload into a GLES 3.0 GL_RG32F texture (`uTexFlow`).
 */
data class FlowField(
    val width: Int,
    val height: Int,
    val data: FloatArray,
)

/**
 * Coarse-to-fine pyramidal DIS-inspired (Dense Inverse Search) optical flow solver.
 *
 * Computes dense (dx, dy) motion vectors from [prevGray] to [currGray] such that:
 *   curr(x + dx, y + dy) ≈ prev(x, y)
 * matching the bidirectional GLSL ES 3.0 warping math:
 *   coordPrev = vTexCoord - flow * uT / uTexSize
 *   coordCurr = vTexCoord + flow * (1.0 - uT) / uTexSize
 */
object DenseOpticalFlow {

    fun computeFlow(
        prevGray: FloatArray,
        currGray: FloatArray,
        frameWidth: Int,
        frameHeight: Int,
        preset: SmoothnessPreset,
    ): FlowField {
        val maxDim = max(frameWidth, frameHeight)
        val scale = if (maxDim > preset.maxFlowDimension) {
            preset.maxFlowDimension.toFloat() / maxDim.toFloat()
        } else {
            1f
        }
        val baseW = max(24, (frameWidth * scale).roundToInt() and 0x7FFFFFFE)
        val baseH = max(24, (frameHeight * scale).roundToInt() and 0x7FFFFFFE)

        val basePrev = if (baseW == frameWidth && baseH == frameHeight) {
            prevGray
        } else {
            downsampleGray(prevGray, frameWidth, frameHeight, baseW, baseH)
        }
        val baseCurr = if (baseW == frameWidth && baseH == frameHeight) {
            currGray
        } else {
            downsampleGray(currGray, frameWidth, frameHeight, baseW, baseH)
        }

        // Build Gaussian-like image pyramids (level 0 = finest, last = coarsest)
        val prevPyramid = mutableListOf(PyramidLevel(basePrev, baseW, baseH))
        val currPyramid = mutableListOf(PyramidLevel(baseCurr, baseW, baseH))

        for (lvl in 1 until preset.pyramidLevels) {
            val prevL = prevPyramid.last()
            val nextW = prevL.width / 2
            val nextH = prevL.height / 2
            if (nextW < 20 || nextH < 20) break
            prevPyramid.add(PyramidLevel(downsampleHalf(prevL.gray, prevL.width, prevL.height, nextW, nextH), nextW, nextH))
            val currL = currPyramid.last()
            currPyramid.add(PyramidLevel(downsampleHalf(currL.gray, currL.width, currL.height, nextW, nextH), nextW, nextH))
        }

        val numLevels = prevPyramid.size
        var flowU = FloatArray(prevPyramid.last().width * prevPyramid.last().height)
        var flowV = FloatArray(prevPyramid.last().width * prevPyramid.last().height)
        var curFlowW = prevPyramid.last().width
        var curFlowH = prevPyramid.last().height

        for (lvl in numLevels - 1 downTo 0) {
            val prevL = prevPyramid[lvl]
            val currL = currPyramid[lvl]
            val w = prevL.width
            val h = prevL.height

            if (curFlowW != w || curFlowH != h) {
                val upU = FloatArray(w * h)
                val upV = FloatArray(w * h)
                upsampleFlow(flowU, flowV, curFlowW, curFlowH, upU, upV, w, h)
                flowU = upU
                flowV = upV
                curFlowW = w
                curFlowH = h
            }

            refineLevelDis(
                prev = prevL.gray,
                curr = currL.gray,
                width = w,
                height = h,
                flowU = flowU,
                flowV = flowV,
                patchRadius = preset.patchRadius,
                iterations = preset.iterationsPerLevel,
            )

            repeat(preset.smoothingPasses) {
                boxSmoothInPlace(flowU, w, h)
                boxSmoothInPlace(flowV, w, h)
            }
        }

        // Convert flow vectors from working pyramid grid to full-frame pixel units
        val scaleX = frameWidth.toFloat() / baseW.toFloat()
        val scaleY = frameHeight.toFloat() / baseH.toFloat()
        val maxShiftX = frameWidth * 0.22f
        val maxShiftY = frameHeight * 0.22f

        val packed = FloatArray(baseW * baseH * 2)
        for (i in 0 until baseW * baseH) {
            packed[i * 2] = (flowU[i] * scaleX).coerceIn(-maxShiftX, maxShiftX)
            packed[i * 2 + 1] = (flowV[i] * scaleY).coerceIn(-maxShiftY, maxShiftY)
        }
        return FlowField(width = baseW, height = baseH, data = packed)
    }

    private data class PyramidLevel(val gray: FloatArray, val width: Int, val height: Int)

    /**
     * Inverse compositional dense patch matching (DIS core step) using precomputed gradients on
     * [prev] and bilinear lookup on [curr], with Tikhonov regularization for smooth pastel regions.
     */
    private fun refineLevelDis(
        prev: FloatArray,
        curr: FloatArray,
        width: Int,
        height: Int,
        flowU: FloatArray,
        flowV: FloatArray,
        patchRadius: Int,
        iterations: Int,
    ) {
        val ix = FloatArray(width * height)
        val iy = FloatArray(width * height)

        // Central difference gradients on prev frame
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                ix[idx] = 0.5f * (prev[idx + 1] - prev[idx - 1])
                iy[idx] = 0.5f * (prev[idx + width] - prev[idx - width])
            }
        }

        // Patch stride (overlap >= 50%, like DIS) + densification accumulators
        val stride = max(2, patchRadius)
        val accumU = FloatArray(width * height)
        val accumV = FloatArray(width * height)
        val accumW = FloatArray(width * height)

        val maxLocalDelta = max(6f, min(width, height) * 0.18f)
        val regLambda = 40f // stabilizes flat / low-texture regions cleanly

        var py = patchRadius
        while (py < height - patchRadius) {
            var px = patchRadius
            while (px < width - patchRadius) {
                val centerIdx = py * width + px
                var u = flowU[centerIdx]
                var v = flowV[centerIdx]

                // Precompute 2x2 structure tensor H on the template patch in prev
                var sxx = regLambda
                var sxy = 0f
                var syy = regLambda
                for (dy in -patchRadius..patchRadius) {
                    val row = (py + dy) * width
                    for (dx in -patchRadius..patchRadius) {
                        val idx = row + px + dx
                        val gx = ix[idx]
                        val gy = iy[idx]
                        sxx += gx * gx
                        sxy += gx * gy
                        syy += gy * gy
                    }
                }
                val det = sxx * syy - sxy * sxy
                if (det > 1e-3f) {
                    val invDet = 1f / det
                    val h00 = syy * invDet
                    val h01 = -sxy * invDet
                    val h11 = sxx * invDet

                    // Iterative inverse compositional refinement
                    for (iter in 0 until iterations) {
                        var bx = 0f
                        var by = 0f
                        for (dy in -patchRadius..patchRadius) {
                            val sy = py + dy
                            val row = sy * width
                            val wy = sy + v
                            for (dx in -patchRadius..patchRadius) {
                                val sx = px + dx
                                val idx = row + sx
                                val cVal = sampleBilinear(curr, width, height, sx + u, wy)
                                val diff = prev[idx] - cVal
                                bx += ix[idx] * diff
                                by += iy[idx] * diff
                            }
                        }
                        val du = (h00 * bx + h01 * by).coerceIn(-4f, 4f)
                        val dv = (h01 * bx + h11 * by).coerceIn(-4f, 4f)
                        u = (u + du).coerceIn(-maxLocalDelta, maxLocalDelta)
                        v = (v + dv).coerceIn(-maxLocalDelta, maxLocalDelta)
                        if (abs(du) < 0.05f && abs(dv) < 0.05f) break
                    }
                }

                // Densification: splat refined patch flow weighted by inverse photometric error
                for (dy in -patchRadius..patchRadius) {
                    val sy = py + dy
                    val row = sy * width
                    val wy = sy + v
                    for (dx in -patchRadius..patchRadius) {
                        val sx = px + dx
                        val idx = row + sx
                        val cVal = sampleBilinear(curr, width, height, sx + u, wy)
                        val err = abs(prev[idx] - cVal)
                        val weight = 1f / (1f + err * 0.15f)
                        accumU[idx] += u * weight
                        accumV[idx] += v * weight
                        accumW[idx] += weight
                    }
                }
                px += stride
            }
            py += stride
        }

        // Normalize densified flow field
        for (i in 0 until width * height) {
            val wSum = accumW[i]
            if (wSum > 1e-4f) {
                flowU[i] = accumU[i] / wSum
                flowV[i] = accumV[i] / wSum
            }
        }
    }

    private fun sampleBilinear(img: FloatArray, width: Int, height: Int, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, (width - 1).toFloat())
        val cy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = cx - x0
        val fy = cy - y0

        val r0 = y0 * width
        val r1 = y1 * width
        val top = img[r0 + x0] + fx * (img[r0 + x1] - img[r0 + x0])
        val bot = img[r1 + x0] + fx * (img[r1 + x1] - img[r1 + x0])
        return top + fy * (bot - top)
    }

    private fun downsampleGray(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): FloatArray {
        val dst = FloatArray(dstW * dstH)
        val rx = srcW.toFloat() / dstW.toFloat()
        val ry = srcH.toFloat() / dstH.toFloat()
        for (y in 0 until dstH) {
            val sy = ((y + 0.5f) * ry - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
            val row = y * dstW
            for (x in 0 until dstW) {
                val sx = ((x + 0.5f) * rx - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
                dst[row + x] = sampleBilinear(src, srcW, srcH, sx, sy)
            }
        }
        return dst
    }

    private fun downsampleHalf(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): FloatArray {
        val dst = FloatArray(dstW * dstH)
        for (y in 0 until dstH) {
            val sy0 = min(y * 2, srcH - 1)
            val sy1 = min(sy0 + 1, srcH - 1)
            val r0 = sy0 * srcW
            val r1 = sy1 * srcW
            val outRow = y * dstW
            for (x in 0 until dstW) {
                val sx0 = min(x * 2, srcW - 1)
                val sx1 = min(sx0 + 1, srcW - 1)
                dst[outRow + x] = 0.25f * (src[r0 + sx0] + src[r0 + sx1] + src[r1 + sx0] + src[r1 + sx1])
            }
        }
        return dst
    }

    private fun upsampleFlow(
        srcU: FloatArray,
        srcV: FloatArray,
        srcW: Int,
        srcH: Int,
        dstU: FloatArray,
        dstV: FloatArray,
        dstW: Int,
        dstH: Int,
    ) {
        val sxScale = srcW.toFloat() / dstW.toFloat()
        val syScale = srcH.toFloat() / dstH.toFloat()
        val multX = dstW.toFloat() / srcW.toFloat()
        val multY = dstH.toFloat() / srcH.toFloat()
        for (y in 0 until dstH) {
            val sy = ((y + 0.5f) * syScale - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
            val outRow = y * dstW
            for (x in 0 until dstW) {
                val sx = ((x + 0.5f) * sxScale - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
                dstU[outRow + x] = sampleBilinear(srcU, srcW, srcH, sx, sy) * multX
                dstV[outRow + x] = sampleBilinear(srcV, srcW, srcH, sx, sy) * multY
            }
        }
    }

    private fun boxSmoothInPlace(field: FloatArray, width: Int, height: Int) {
        val tmp = FloatArray(width * height)
        // Horizontal 3-tap [1, 2, 1] / 4
        for (y in 0 until height) {
            val row = y * width
            tmp[row] = field[row]
            for (x in 1 until width - 1) {
                val idx = row + x
                tmp[idx] = 0.25f * field[idx - 1] + 0.5f * field[idx] + 0.25f * field[idx + 1]
            }
            tmp[row + width - 1] = field[row + width - 1]
        }
        // Vertical 3-tap [1, 2, 1] / 4
        for (x in 0 until width) {
            field[x] = tmp[x]
            field[(height - 1) * width + x] = tmp[(height - 1) * width + x]
        }
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                field[idx] = 0.25f * tmp[idx - width] + 0.5f * tmp[idx] + 0.25f * tmp[idx + width]
            }
        }
    }
}
