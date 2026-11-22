package com.example

import com.example.engine.DenseOpticalFlow
import com.example.engine.SmoothnessPreset
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class DenseOpticalFlowTest {

    @Test
    fun `dense optical flow recovers rightward Gaussian blob motion with positive dx`() {
        val w = 96
        val h = 96
        val shiftX = 4f
        val shiftY = -2f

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

                val dx1 = x - (cx + shiftX)
                val dy1 = y - (cy + shiftY)
                curr[y * w + x] = 255f * exp(-(dx1 * dx1 + dy1 * dy1) / (2f * sigmaSq))
            }
        }

        val flow = DenseOpticalFlow.computeFlow(
            prevGray = prev,
            currGray = curr,
            frameWidth = w,
            frameHeight = h,
            preset = SmoothnessPreset.BALANCED,
        )

        val centerIdx = ((flow.height / 2) * flow.width + (flow.width / 2)) * 2
        val estimatedDx = flow.data[centerIdx]
        val estimatedDy = flow.data[centerIdx + 1]

        assertTrue("Expected positive rightward flow dx (~4f), got $estimatedDx", estimatedDx > 2.0f && estimatedDx < 6.5f)
        assertTrue("Expected negative upward flow dy (~-2f), got $estimatedDy", estimatedDy < -0.8f && estimatedDy > -4.0f)
    }
}
