package com.example

import com.example.engine.FrameRateScheduler
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateSchedulerTest {

    @Test
    fun thirtyToSixtyFpsBoostProducesDoubleFramesWithSameDuration() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.NORMAL_BOOST.factor,
            targetFps = 60,
        )

        val emitted = mutableListOf<FrameRateScheduler.ScheduledFrame>()
        emitted.add(scheduler.onFirstSourceFrame(0L))

        // Feed 1.0 second of 30fps frames (31 timestamps: 0..30)
        for (i in 1..30) {
            val ptsUs = (i.toLong() * 1_000_000L) / 30L
            emitted.addAll(scheduler.onNextSourceFrame(ptsUs))
        }

        // Expect 61 frames (t=0 .. t=1.0s at 60fps)
        assertEquals(61, emitted.size)
        assertEquals(0L, emitted.first().presentationTimeUs)
        assertEquals(1_000_000L, emitted.last().presentationTimeUs)
        assertTrue(FrameRateScheduler.requiresOpticalFlow(emitted))
    }

    @Test
    fun thirtyToOneTwentyFpsBoostProducesQuadrupleFrames() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.NORMAL_BOOST.factor,
            targetFps = 120,
        )

        val first = scheduler.onFirstSourceFrame(0L)
        assertEquals(0f, first.t, 0.0001f)
        assertEquals(0L, first.presentationTimeUs)

        // One 30fps step = 33,333us -> 4 frames at 120fps (t = 0.25, 0.50, 0.75, 1.00)
        val stepFrames = scheduler.onNextSourceFrame(33_333L)
        assertEquals(4, stepFrames.size)
        assertEquals(0.25f, stepFrames[0].t, 0.01f)
        assertEquals(0.50f, stepFrames[1].t, 0.01f)
        assertEquals(0.75f, stepFrames[2].t, 0.01f)
        assertEquals(1.00f, stepFrames[3].t, 0.01f)
    }

    @Test
    fun fractionalTwentyFourToSixtyFpsMaintainsExactOneSecondDuration() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.NORMAL_BOOST.factor,
            targetFps = 60,
        )

        val emitted = mutableListOf<FrameRateScheduler.ScheduledFrame>()
        emitted.add(scheduler.onFirstSourceFrame(0L))

        // 1.0 second of 24fps frames (25 timestamps: 0..24)
        for (i in 1..24) {
            val ptsUs = (i.toLong() * 1_000_000L) / 24L
            emitted.addAll(scheduler.onNextSourceFrame(ptsUs))
        }

        // 24fps -> 60fps over 1.0s yields exactly 61 frames ending at 1,000,000us (2.5x cadence)
        assertEquals(61, emitted.size)
        assertEquals(1_000_000L, emitted.last().presentationTimeUs)
    }

    @Test
    fun combinedHalfSpeedSlowMoAtSixtyFpsProducesFourXFramesAndDoubleDuration() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.HALF.factor,
            targetFps = 60,
        )

        val emitted = mutableListOf<FrameRateScheduler.ScheduledFrame>()
        emitted.add(scheduler.onFirstSourceFrame(0L))

        // 1.0 second of 30fps source at 0.5x speed & 60fps output => 2.0 seconds = 121 frames
        for (i in 1..30) {
            val ptsUs = (i.toLong() * 1_000_000L) / 30L
            emitted.addAll(scheduler.onNextSourceFrame(ptsUs))
        }

        assertEquals(121, emitted.size)
        assertEquals(2_000_000L, emitted.last().presentationTimeUs)
    }

    @Test
    fun hardwareFpsGuardCapsHighFpsGracefullyAndSkipsFlowOnPureAnchors() {
        assertEquals(
            60,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.FPS_120,
                maxHardwareFps = 60,
            ),
        )
        assertEquals(
            120,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.FPS_120,
                maxHardwareFps = 120,
            ),
        )
        assertEquals(
            24,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 24,
                preset = TargetFpsPreset.MATCH_SOURCE,
                maxHardwareFps = 60,
            ),
        )

        assertFalse(
            FrameRateScheduler.requiresOpticalFlow(
                listOf(FrameRateScheduler.ScheduledFrame(t = 1.0f, presentationTimeUs = 33_333L)),
            ),
        )
        assertEquals("60fps", SpeedPreset.badgeLabelForClip(1.0f, 60))
        assertEquals("0.25x", SpeedPreset.badgeLabelForClip(0.25f, 30))
    }
}
