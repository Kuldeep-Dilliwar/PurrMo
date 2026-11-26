package com.example.engine

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
 * Pre-allocated, zero-churn memory workspace for [DenseOpticalFlow].
 *
 * Eliminates dozens of per-frame FloatArray allocations and GC pauses by reusing all pyramid
 * levels, gradients, O(1) integral-image structure tensor tables, multi-core patch solver outputs,
 * and final packed RG32F output across consecutive video frames.
 */
class FlowWorkspace(
    val frameWidth: Int,
    val frameHeight: Int,
    val preset: SmoothnessPreset,
) {
    val baseW: Int
    val baseH: Int
    val levels: List<LevelBuffers>
    val packedFlow: FloatArray
    val flowField: FlowField

    init {
        val (bw, bh) = DenseOpticalFlow.computeBaseDimensions(frameWidth, frameHeight, preset)
        baseW = bw
        baseH = bh

        val builtLevels = mutableListOf<LevelBuffers>()
        var w = baseW
        var h = baseH
        for (lvl in 0 until preset.pyramidLevels) {
            if (lvl > 0) {
                w /= 2
                h /= 2
                if (w < 20 || h < 20) break
            }
            builtLevels.add(LevelBuffers(w, h, preset.patchRadius))
        }
        levels = builtLevels
        packedFlow = FloatArray(baseW * baseH * 2)
        flowField = FlowField(width = baseW, height = baseH, data = packedFlow)
    }

    class LevelBuffers(
        val width: Int,
        val height: Int,
        patchRadius: Int,
    ) {
        val size = width * height
        val prev = FloatArray(size)
        val curr = FloatArray(size)
        val ix = FloatArray(size)
        val iy = FloatArray(size)

        // Integral images ((width + 1) x (height + 1)) for O(1) patch structure tensor lookup
        val integralStride = width + 1
        val integralSize = (width + 1) * (height + 1)
        val intIxx = FloatArray(integralSize)
        val intIxy = FloatArray(integralSize)
        val intIyy = FloatArray(integralSize)

        val flowU = FloatArray(size)
        val flowV = FloatArray(size)
        val accumU = FloatArray(size)
        val accumV = FloatArray(size)
        val accumW = FloatArray(size)
        val smoothTmp = FloatArray(size)

        // Precomputed patch grid coordinates for lock-free multi-core parallel solving
        val stride = max(2, patchRadius)
        val patchXs: IntArray
        val patchYs: IntArray
        val patchGridW: Int
        val patchGridH: Int
        val patchFlowU: FloatArray
        val patchFlowV: FloatArray

        init {
            val xs = mutableListOf<Int>()
            var px = patchRadius
            while (px < width - patchRadius) {
                xs.add(px)
                px += stride
            }
            val ys = mutableListOf<Int>()
            var py = patchRadius
            while (py < height - patchRadius) {
                ys.add(py)
                py += stride
            }
            patchXs = xs.toIntArray()
            patchYs = ys.toIntArray()
            patchGridW = patchXs.size
            patchGridH = patchYs.size
            val totalPatches = (patchGridW * patchGridH).coerceAtLeast(1)
            patchFlowU = FloatArray(totalPatches)
            patchFlowV = FloatArray(totalPatches)
        }
    }
}

/**
 * Turbo-accelerated coarse-to-fine pyramidal DIS (Dense Inverse Search) optical flow solver.
 *
 * Computes dense (dx, dy) motion vectors from [prevGray] to [currGray] such that:
 *   curr(x + dx, y + dy) ≈ prev(x, y)
 * matching the bidirectional GLSL ES 3.0 warping math:
 *   coordPrev = vTexCoord - flow * uT / uTexSize
 *   coordCurr = vTexCoord + flow * (1.0 - uT) / uTexSize
 *
 * Performance architecture upgrades (zero quality compromise):
 * 1. Reusable [FlowWorkspace] eliminating per-frame heap allocations & GC pauses.
 * 2. 2D Integral Image structure tensor lookup (computes 2x2 patch Hessian H in O(1) 4 taps
 *    instead of O(R^2) 81 taps per patch).
 * 3. Lock-free multi-core parallel patch refinement and row-partitioned densification across CPU cores.
 * 4. Accepts pre-downsampled base-grid grayscale (`baseW x baseH`) directly from the YUV extractor.
 */
object DenseOpticalFlow {

    private val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    private val threadId = AtomicInteger(1)
    private val parallelPool = Executors.newFixedThreadPool(workerCount) { runnable ->
        Thread(runnable, "PurrMo-FlowWorker-${threadId.getAndIncrement()}").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    fun computeBaseDimensions(
        frameWidth: Int,
        frameHeight: Int,
        preset: SmoothnessPreset,
    ): Pair<Int, Int> {
        val maxDim = max(frameWidth, frameHeight)
        val scale = if (maxDim > preset.maxFlowDimension) {
            preset.maxFlowDimension.toFloat() / maxDim.toFloat()
        } else {
            1f
        }
        val baseW = max(24, (frameWidth * scale).roundToInt() and 0x7FFFFFFE)
        val baseH = max(24, (frameHeight * scale).roundToInt() and 0x7FFFFFFE)
        return baseW to baseH
    }

    fun computeFlow(
        prevGray: FloatArray,
        currGray: FloatArray,
        frameWidth: Int,
        frameHeight: Int,
        preset: SmoothnessPreset,
        workspace: FlowWorkspace? = null,
    ): FlowField {
        val ws = if (workspace != null &&
            workspace.frameWidth == frameWidth &&
            workspace.frameHeight == frameHeight &&
            workspace.preset == preset
        ) {
            workspace
        } else {
            FlowWorkspace(frameWidth, frameHeight, preset)
        }

        val baseW = ws.baseW
        val baseH = ws.baseH
        val baseSize = baseW * baseH
        val level0 = ws.levels[0]

        // Support both direct base-grid Luma inputs (zero extra downsample pass) and full-frame inputs
        if (prevGray.size == baseSize) {
            System.arraycopy(prevGray, 0, level0.prev, 0, baseSize)
        } else {
            downsampleGrayInto(prevGray, frameWidth, frameHeight, level0.prev, baseW, baseH)
        }

        if (currGray.size == baseSize) {
            System.arraycopy(currGray, 0, level0.curr, 0, baseSize)
        } else {
            downsampleGrayInto(currGray, frameWidth, frameHeight, level0.curr, baseW, baseH)
        }

        // Build Gaussian-like image pyramids in-place (level 0 = finest, last = coarsest)
        val numLevels = ws.levels.size
        for (lvl in 1 until numLevels) {
            val finer = ws.levels[lvl - 1]
            val coarser = ws.levels[lvl]
            downsampleHalfInto(finer.prev, finer.width, finer.height, coarser.prev, coarser.width, coarser.height)
            downsampleHalfInto(finer.curr, finer.width, finer.height, coarser.curr, coarser.width, coarser.height)
        }

        val coarsest = ws.levels.last()
        coarsest.flowU.fill(0f)
        coarsest.flowV.fill(0f)

        for (lvl in numLevels - 1 downTo 0) {
            val levelBuf = ws.levels[lvl]
            if (lvl < numLevels - 1) {
                val prevCoarse = ws.levels[lvl + 1]
                upsampleFlowInto(
                    srcU = prevCoarse.flowU,
                    srcV = prevCoarse.flowV,
                    srcW = prevCoarse.width,
                    srcH = prevCoarse.height,
                    dstU = levelBuf.flowU,
                    dstV = levelBuf.flowV,
                    dstW = levelBuf.width,
                    dstH = levelBuf.height,
                )
            }

            refineLevelDisTurbo(
                buf = levelBuf,
                patchRadius = preset.patchRadius,
                iterations = preset.iterationsPerLevel,
            )

            repeat(preset.smoothingPasses) {
                boxSmoothInPlace(levelBuf.flowU, levelBuf.smoothTmp, levelBuf.width, levelBuf.height)
                boxSmoothInPlace(levelBuf.flowV, levelBuf.smoothTmp, levelBuf.width, levelBuf.height)
            }
        }

        // Convert flow vectors from working pyramid grid to full-frame pixel units in-place
        val scaleX = frameWidth.toFloat() / baseW.toFloat()
        val scaleY = frameHeight.toFloat() / baseH.toFloat()
        val maxShiftX = frameWidth * 0.22f
        val maxShiftY = frameHeight * 0.22f

        val finestU = level0.flowU
        val finestV = level0.flowV
        val packed = ws.packedFlow
        for (i in 0 until baseSize) {
            packed[i * 2] = (finestU[i] * scaleX).coerceIn(-maxShiftX, maxShiftX)
            packed[i * 2 + 1] = (finestV[i] * scaleY).coerceIn(-maxShiftY, maxShiftY)
        }
        return ws.flowField
    }

    /**
     * Turbo DIS inverse-compositional refinement:
     * 1. Central-difference gradients + 2D Integral Image for O(1) 2x2 structure tensor lookup.
     * 2. Multi-core parallel patch refinement into `patchFlowU/V`.
     * 3. Multi-core row-partitioned densification with inverse photometric error weighting.
     */
    private fun refineLevelDisTurbo(
        buf: FlowWorkspace.LevelBuffers,
        patchRadius: Int,
        iterations: Int,
    ) {
        val width = buf.width
        val height = buf.height
        val prev = buf.prev
        val curr = buf.curr
        val ix = buf.ix
        val iy = buf.iy
        val intIxx = buf.intIxx
        val intIxy = buf.intIxy
        val intIyy = buf.intIyy
        val intStride = buf.integralStride

        ix.fill(0f)
        iy.fill(0f)

        // 1. Central difference gradients on prev frame
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                ix[idx] = 0.5f * (prev[idx + 1] - prev[idx - 1])
                iy[idx] = 0.5f * (prev[idx + width] - prev[idx - width])
            }
        }

        // 2. Build 2D Integral Images for Ixx, Ixy, Iyy so any (2R+1)x(2R+1) patch structure tensor
        // is fetched in 4 array lookups instead of 81 inner-loop multiply-adds.
        for (x in 0..width) {
            intIxx[x] = 0f
            intIxy[x] = 0f
            intIyy[x] = 0f
        }
        for (y in 1..height) {
            val imgRow = (y - 1) * width
            val intRow = y * intStride
            val prevIntRow = (y - 1) * intStride
            intIxx[intRow] = 0f
            intIxy[intRow] = 0f
            intIyy[intRow] = 0f
            var rowSumXX = 0f
            var rowSumXY = 0f
            var rowSumYY = 0f
            for (x in 1..width) {
                val gIdx = imgRow + (x - 1)
                val gx = ix[gIdx]
                val gy = iy[gIdx]
                rowSumXX += gx * gx
                rowSumXY += gx * gy
                rowSumYY += gy * gy
                intIxx[intRow + x] = intIxx[prevIntRow + x] + rowSumXX
                intIxy[intRow + x] = intIxy[prevIntRow + x] + rowSumXY
                intIyy[intRow + x] = intIyy[prevIntRow + x] + rowSumYY
            }
        }

        val patchXs = buf.patchXs
        val patchYs = buf.patchYs
        val gridW = buf.patchGridW
        val gridH = buf.patchGridH
        if (gridW == 0 || gridH == 0) return

        val flowU = buf.flowU
        val flowV = buf.flowV
        val patchOutU = buf.patchFlowU
        val patchOutV = buf.patchFlowV

        val maxLocalDelta = max(6f, min(width, height) * 0.18f)
        val regLambda = 40f

        // 3. Solve all patches (parallelized across CPU cores for larger pyramid levels)
        val useParallel = gridH >= 8 && width * height >= 2_500
        if (!useParallel) {
            solvePatchRows(
                gyStart = 0,
                gyEnd = gridH,
                gridW = gridW,
                patchXs = patchXs,
                patchYs = patchYs,
                patchRadius = patchRadius,
                iterations = iterations,
                width = width,
                height = height,
                prev = prev,
                curr = curr,
                ix = ix,
                iy = iy,
                intIxx = intIxx,
                intIxy = intIxy,
                intIyy = intIyy,
                intStride = intStride,
                flowU = flowU,
                flowV = flowV,
                patchOutU = patchOutU,
                patchOutV = patchOutV,
                maxLocalDelta = maxLocalDelta,
                regLambda = regLambda,
            )
        } else {
            val tasks = ArrayList<Callable<Unit>>(workerCount)
            val chunk = (gridH + workerCount - 1) / workerCount
            var startGy = 0
            while (startGy < gridH) {
                val fromGy = startGy
                val toGy = min(gridH, startGy + chunk)
                tasks.add(
                    Callable {
                        solvePatchRows(
                            gyStart = fromGy,
                            gyEnd = toGy,
                            gridW = gridW,
                            patchXs = patchXs,
                            patchYs = patchYs,
                            patchRadius = patchRadius,
                            iterations = iterations,
                            width = width,
                            height = height,
                            prev = prev,
                            curr = curr,
                            ix = ix,
                            iy = iy,
                            intIxx = intIxx,
                            intIxy = intIxy,
                            intIyy = intIyy,
                            intStride = intStride,
                            flowU = flowU,
                            flowV = flowV,
                            patchOutU = patchOutU,
                            patchOutV = patchOutV,
                            maxLocalDelta = maxLocalDelta,
                            regLambda = regLambda,
                        )
                    },
                )
                startGy = toGy
            }
            parallelPool.invokeAll(tasks)
        }

        // 4. Densification: accumulate overlapping patch velocities weighted by inverse photometric error.
        // Partitioned by output image Y-rows so parallel threads never write to the same pixel index!
        val accumU = buf.accumU
        val accumV = buf.accumV
        val accumW = buf.accumW
        accumU.fill(0f)
        accumV.fill(0f)
        accumW.fill(0f)

        if (!useParallel) {
            densifyRowRange(
                yMin = 0,
                yMax = height,
                gridW = gridW,
                gridH = gridH,
                patchXs = patchXs,
                patchYs = patchYs,
                patchRadius = patchRadius,
                width = width,
                height = height,
                prev = prev,
                curr = curr,
                patchOutU = patchOutU,
                patchOutV = patchOutV,
                accumU = accumU,
                accumV = accumV,
                accumW = accumW,
                flowU = flowU,
                flowV = flowV,
            )
        } else {
            val tasks = ArrayList<Callable<Unit>>(workerCount)
            val rowChunk = (height + workerCount - 1) / workerCount
            var y0 = 0
            while (y0 < height) {
                val fromY = y0
                val toY = min(height, y0 + rowChunk)
                tasks.add(
                    Callable {
                        densifyRowRange(
                            yMin = fromY,
                            yMax = toY,
                            gridW = gridW,
                            gridH = gridH,
                            patchXs = patchXs,
                            patchYs = patchYs,
                            patchRadius = patchRadius,
                            width = width,
                            height = height,
                            prev = prev,
                            curr = curr,
                            patchOutU = patchOutU,
                            patchOutV = patchOutV,
                            accumU = accumU,
                            accumV = accumV,
                            accumW = accumW,
                            flowU = flowU,
                            flowV = flowV,
                        )
                    },
                )
                y0 = toY
            }
            parallelPool.invokeAll(tasks)
        }
    }

    private fun solvePatchRows(
        gyStart: Int,
        gyEnd: Int,
        gridW: Int,
        patchXs: IntArray,
        patchYs: IntArray,
        patchRadius: Int,
        iterations: Int,
        width: Int,
        height: Int,
        prev: FloatArray,
        curr: FloatArray,
        ix: FloatArray,
        iy: FloatArray,
        intIxx: FloatArray,
        intIxy: FloatArray,
        intIyy: FloatArray,
        intStride: Int,
        flowU: FloatArray,
        flowV: FloatArray,
        patchOutU: FloatArray,
        patchOutV: FloatArray,
        maxLocalDelta: Float,
        regLambda: Float,
    ) {
        val maxSampleX = (width - 1).toFloat()
        val maxSampleY = (height - 1).toFloat()

        for (gy in gyStart until gyEnd) {
            val py = patchYs[gy]
            val y0 = py - patchRadius
            val y1 = py + patchRadius + 1
            val intRow0 = y0 * intStride
            val intRow1 = y1 * intStride
            val patchRowOffset = gy * gridW

            for (gx in 0 until gridW) {
                val px = patchXs[gx]
                val centerIdx = py * width + px
                var u = flowU[centerIdx]
                var v = flowV[centerIdx]

                // O(1) 4-corner integral image sum for [px - R .. px + R] x [py - R .. py + R]
                val x0 = px - patchRadius
                val x1 = px + patchRadius + 1
                val i00 = intRow0 + x0
                val i01 = intRow0 + x1
                val i10 = intRow1 + x0
                val i11 = intRow1 + x1

                val sxx = regLambda + (intIxx[i11] - intIxx[i01] - intIxx[i10] + intIxx[i00])
                val sxy = intIxy[i11] - intIxy[i01] - intIxy[i10] + intIxy[i00]
                val syy = regLambda + (intIyy[i11] - intIyy[i01] - intIyy[i10] + intIyy[i00])

                val det = sxx * syy - sxy * sxy
                if (det > 1e-3f) {
                    val invDet = 1f / det
                    val h00 = syy * invDet
                    val h01 = -sxy * invDet
                    val h11 = sxx * invDet

                    for (iter in 0 until iterations) {
                        var bx = 0f
                        var by = 0f
                        for (dy in -patchRadius..patchRadius) {
                            val sy = py + dy
                            val row = sy * width
                            val wy = (sy + v).coerceIn(0f, maxSampleY)
                            val wy0 = wy.toInt()
                            val wy1 = min(wy0 + 1, height - 1)
                            val fy = wy - wy0
                            val r0 = wy0 * width
                            val r1 = wy1 * width

                            for (dx in -patchRadius..patchRadius) {
                                val sx = px + dx
                                val idx = row + sx
                                val wx = (sx + u).coerceIn(0f, maxSampleX)
                                val wx0 = wx.toInt()
                                val wx1 = min(wx0 + 1, width - 1)
                                val fx = wx - wx0

                                val top = curr[r0 + wx0] + fx * (curr[r0 + wx1] - curr[r0 + wx0])
                                val bot = curr[r1 + wx0] + fx * (curr[r1 + wx1] - curr[r1 + wx0])
                                val cVal = top + fy * (bot - top)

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

                val pIdx = patchRowOffset + gx
                patchOutU[pIdx] = u
                patchOutV[pIdx] = v
            }
        }
    }

    private fun densifyRowRange(
        yMin: Int,
        yMax: Int,
        gridW: Int,
        gridH: Int,
        patchXs: IntArray,
        patchYs: IntArray,
        patchRadius: Int,
        width: Int,
        height: Int,
        prev: FloatArray,
        curr: FloatArray,
        patchOutU: FloatArray,
        patchOutV: FloatArray,
        accumU: FloatArray,
        accumV: FloatArray,
        accumW: FloatArray,
        flowU: FloatArray,
        flowV: FloatArray,
    ) {
        val maxSampleX = (width - 1).toFloat()
        val maxSampleY = (height - 1).toFloat()

        for (gy in 0 until gridH) {
            val py = patchYs[gy]
            val syStart = max(yMin, py - patchRadius)
            val syEnd = min(yMax - 1, py + patchRadius)
            if (syStart > syEnd) continue

            val patchRowOffset = gy * gridW
            for (gx in 0 until gridW) {
                val px = patchXs[gx]
                val pIdx = patchRowOffset + gx
                val u = patchOutU[pIdx]
                val v = patchOutV[pIdx]

                val sxStart = px - patchRadius
                val sxEnd = px + patchRadius

                for (sy in syStart..syEnd) {
                    val row = sy * width
                    val wy = (sy + v).coerceIn(0f, maxSampleY)
                    val wy0 = wy.toInt()
                    val wy1 = min(wy0 + 1, height - 1)
                    val fy = wy - wy0
                    val r0 = wy0 * width
                    val r1 = wy1 * width

                    for (sx in sxStart..sxEnd) {
                        val idx = row + sx
                        val wx = (sx + u).coerceIn(0f, maxSampleX)
                        val wx0 = wx.toInt()
                        val wx1 = min(wx0 + 1, width - 1)
                        val fx = wx - wx0

                        val top = curr[r0 + wx0] + fx * (curr[r0 + wx1] - curr[r0 + wx0])
                        val bot = curr[r1 + wx0] + fx * (curr[r1 + wx1] - curr[r1 + wx0])
                        val cVal = top + fy * (bot - top)

                        val err = abs(prev[idx] - cVal)
                        val weight = 1f / (1f + err * 0.15f)
                        accumU[idx] += u * weight
                        accumV[idx] += v * weight
                        accumW[idx] += weight
                    }
                }
            }
        }

        val startIdx = yMin * width
        val endIdx = yMax * width
        for (i in startIdx until endIdx) {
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

    private fun downsampleGrayInto(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dst: FloatArray,
        dstW: Int,
        dstH: Int,
    ) {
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
    }

    private fun downsampleHalfInto(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dst: FloatArray,
        dstW: Int,
        dstH: Int,
    ) {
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
    }

    private fun upsampleFlowInto(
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

    private fun boxSmoothInPlace(
        field: FloatArray,
        tmp: FloatArray,
        width: Int,
        height: Int,
    ) {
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
