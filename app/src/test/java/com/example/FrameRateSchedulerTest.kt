package com.example

import com.example.engine.DeviceHardwareInspector
import com.example.engine.FrameRateScheduler
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("240fps", SpeedPreset.badgeLabelForClip(1.0f, 240))
        assertEquals("0.25x", SpeedPreset.badgeLabelForClip(0.25f, 30))
    }

    @Test
    fun thirtyToTwoFortyFpsBoostProducesEightXFramesWithExactDuration() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.NORMAL_BOOST.factor,
            targetFps = 240,
        )

        val emitted = mutableListOf<FrameRateScheduler.ScheduledFrame>()
        emitted.add(scheduler.onFirstSourceFrame(0L))

        // 1.0 second of 30fps source => 241 frames (t=0 .. t=1.0s at 240fps)
        for (i in 1..30) {
            val ptsUs = (i.toLong() * 1_000_000L) / 30L
            emitted.addAll(scheduler.onNextSourceFrame(ptsUs))
        }

        assertEquals(241, emitted.size)
        assertEquals(0L, emitted.first().presentationTimeUs)
        assertEquals(1_000_000L, emitted.last().presentationTimeUs)
        assertEquals(1_000_000L, scheduler.totalScheduledDurationUs)
    }

    @Test
    fun sixtyToTwoFortyFpsBoostProducesFourFramesPerStepAndCapsWhenHardwareLower() {
        val scheduler = FrameRateScheduler(
            speedFactor = SpeedPreset.NORMAL_BOOST.factor,
            targetFps = 240,
        )
        scheduler.onFirstSourceFrame(0L)

        // One 60fps interval = 16,667us => 4 frames at 240fps
        val stepFrames = scheduler.onNextSourceFrame(16_667L)
        assertEquals(4, stepFrames.size)
        assertEquals(0.25f, stepFrames[0].t, 0.01f)
        assertEquals(1.00f, stepFrames[3].t, 0.01f)

        // Hardware cap guard for 240fps preset
        assertEquals(
            120,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.FPS_240,
                maxHardwareFps = 120,
            ),
        )
        assertEquals(
            60,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.FPS_240,
                maxHardwareFps = 60,
            ),
        )
        assertEquals(
            240,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.FPS_240,
                maxHardwareFps = 240,
            ),
        )
    }

    @Test
    fun passthroughAudioPtsLocksToVideoOriginAndTrimsTrailingTail() {
        val videoOrigin = 2_000_000L
        val videoDuration = 1_500_000L

        // Pre-origin audio packet far before first video frame must be dropped
        assertEquals(
            null,
            FrameRateScheduler.shiftPassthroughAudioPtsUs(
                sampleTimeUs = 1_950_000L,
                videoOriginPtsUs = videoOrigin,
                maxVideoDurationUs = videoDuration,
                lastWrittenAudioPtsUs = -1L,
            ),
        )

        // First audio packet slightly after video origin keeps its exact positive phase offset
        val firstPts = FrameRateScheduler.shiftPassthroughAudioPtsUs(
            sampleTimeUs = 2_012_000L,
            videoOriginPtsUs = videoOrigin,
            maxVideoDurationUs = videoDuration,
            lastWrittenAudioPtsUs = -1L,
        )
        assertEquals(12_000L, firstPts)

        // Duplicate/jittered timestamp remains strictly monotonic
        val nextPts = FrameRateScheduler.shiftPassthroughAudioPtsUs(
            sampleTimeUs = 2_012_000L,
            videoOriginPtsUs = videoOrigin,
            maxVideoDurationUs = videoDuration,
            lastWrittenAudioPtsUs = firstPts!!,
        )
        assertEquals(12_001L, nextPts)

        // Trailing audio past video end + tolerance is trimmed cleanly
        assertEquals(
            null,
            FrameRateScheduler.shiftPassthroughAudioPtsUs(
                sampleTimeUs = videoOrigin + videoDuration + 30_000L,
                videoOriginPtsUs = videoOrigin,
                maxVideoDurationUs = videoDuration,
                lastWrittenAudioPtsUs = 1_490_000L,
            ),
        )
    }

    @Test
    fun stretchedSlowMoAudioFramesLockToActualVideoDuration() {
        // 1.0s source PCM at 48kHz slowed to 0.5x where VFR video rendered 2.04s -> lock to 2.04s
        val lockedFrames = FrameRateScheduler.resolveStretchedAudioOutFrames(
            inPcmFrames = 48_000,
            sampleRate = 48_000,
            speedFactor = SpeedPreset.HALF.factor,
            actualVideoDurationUs = 2_040_000L,
        )
        assertEquals(97_920, lockedFrames)

        // Invalid video duration safely falls back to mathematical speedFactor stretch
        val fallbackFrames = FrameRateScheduler.resolveStretchedAudioOutFrames(
            inPcmFrames = 48_000,
            sampleRate = 48_000,
            speedFactor = SpeedPreset.QUARTER.factor,
            actualVideoDurationUs = 0L,
        )
        assertEquals(192_000, fallbackFrames)
    }

    @Test
    fun customFpsClampsParsesAndRespectsHardwareCap() {
        assertEquals(15, TargetFpsPreset.clampCustomFps(5))
        assertEquals(240, TargetFpsPreset.clampCustomFps(360))
        assertEquals(90, TargetFpsPreset.clampCustomFps(90))
        assertEquals(144, TargetFpsPreset.parseCustomFpsInput(" 144 "))
        assertEquals(15, TargetFpsPreset.parseCustomFpsInput("8"))
        assertEquals(240, TargetFpsPreset.parseCustomFpsInput("999"))
        assertNull(TargetFpsPreset.parseCustomFpsInput(""))
        assertNull(TargetFpsPreset.parseCustomFpsInput("abc"))

        // Custom 90 fps on 120fps-capable hardware stays uncapped
        assertEquals(
            90,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.CUSTOM,
                maxHardwareFps = 120,
                customTargetFps = 90,
            ),
        )
        assertNull(
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.CUSTOM,
                sourceFps = 30,
                maxHardwareFps = 120,
                customTargetFps = 90,
            ),
        )

        // Custom 144 fps on 120fps-capped 4K hardware reports cap at 120 fps
        assertEquals(
            120,
            FrameRateScheduler.resolveSafeOutputFps(
                sourceFps = 30,
                preset = TargetFpsPreset.CUSTOM,
                maxHardwareFps = 120,
                customTargetFps = 144,
            ),
        )
        assertEquals(
            120,
            DeviceHardwareInspector.cappedFpsForPreset(
                preset = TargetFpsPreset.CUSTOM,
                sourceFps = 30,
                maxHardwareFps = 120,
                customTargetFps = 144,
            ),
        )
    }

    @Test
    fun customDisplayRefreshRatesScheduleExactZeroDriftTimeline() {
        for (customHz in TargetFpsPreset.QUICK_CUSTOM_FPS_PRESETS) {
            val scheduler = FrameRateScheduler(
                speedFactor = SpeedPreset.NORMAL_BOOST.factor,
                targetFps = customHz,
            )
            val emitted = mutableListOf<FrameRateScheduler.ScheduledFrame>()
            emitted.add(scheduler.onFirstSourceFrame(0L))

            // Feed 1.0s of 30fps video
            for (i in 1..30) {
                val ptsUs = (i.toLong() * 1_000_000L) / 30L
                emitted.addAll(scheduler.onNextSourceFrame(ptsUs))
            }

            assertEquals("Expected exact frame count for ${customHz}Hz", customHz + 1, emitted.size)
            assertEquals(0L, emitted.first().presentationTimeUs)
            assertEquals(1_000_000L, emitted.last().presentationTimeUs)
            assertEquals(1_000_000L, scheduler.totalScheduledDurationUs)
        }
    }
}
