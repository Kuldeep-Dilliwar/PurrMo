package com.example

import com.example.engine.RenderProgressTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderProgressTrackerTest {

    @Test
    fun firstFrameStartsAtZeroInsteadOfJumpingToThreePercent() {
        val tracker = RenderProgressTracker(
            trimStartMs = 0L,
            trimEndMs = 10_000L,
            includeAudioStage = false,
        )

        val first = tracker.onVideoFrame(
            ptsUs = 0L,
            sourceFramesProcessed = 1,
            estimatedSourceFrames = 300,
            elapsedMs = 40L,
        )
        assertEquals(0f, first.fraction, 0.0001f)
        assertNull(first.estimatedRemainingMs)

        val second = tracker.onVideoFrame(
            ptsUs = 33_333L,
            sourceFramesProcessed = 2,
            estimatedSourceFrames = 300,
            elapsedMs = 80L,
        )
        assertTrue("Expected < 1% on frame 2, was ${second.fraction}", second.fraction < 0.01f)
        assertTrue("Expected > 0% on frame 2, was ${second.fraction}", second.fraction > 0f)
    }

    @Test
    fun variableFrameRateVideoStillReachesFullStageCeilingUsingTimestamps() {
        // Metadata claims 60fps (600 estimated frames for 10s), but actual VFR clip only has 240 frames (24fps)
        val tracker = RenderProgressTracker(
            trimStartMs = 2_000L,
            trimEndMs = 12_000L,
            includeAudioStage = false,
        )

        var lastFraction = 0f
        val totalActualFrames = 240
        for (i in 0 until totalActualFrames) {
            val ptsUs = 2_000_000L + (i.toLong() * 10_000_000L) / (totalActualFrames - 1)
            val update = tracker.onVideoFrame(
                ptsUs = ptsUs,
                sourceFramesProcessed = i + 1,
                estimatedSourceFrames = 600,
                elapsedMs = (i + 1) * 50L,
            )
            assertTrue("Progress must never go backwards", update.fraction >= lastFraction)
            lastFraction = update.fraction
        }

        // Reaches full 97% video ceiling despite only 240/600 estimated frames
        assertEquals(0.97f, lastFraction, 0.001f)

        val fin = tracker.onFinalizing(elapsedMs = 12_200L)
        assertEquals(0.98f, fin.fraction, 0.001f)

        val done = tracker.onCompleted()
        assertEquals(1f, done.fraction, 0.0001f)
        assertNull(done.estimatedRemainingMs)
    }

    @Test
    fun audioStageProgressesSmoothlyFromNinetyToHundredPercent() {
        val tracker = RenderProgressTracker(
            trimStartMs = 0L,
            trimEndMs = 5_000L,
            includeAudioStage = true,
        )

        val endVideo = tracker.onVideoFrame(
            ptsUs = 5_000_000L,
            sourceFramesProcessed = 150,
            estimatedSourceFrames = 150,
            elapsedMs = 9_000L,
        )
        assertEquals(0.90f, endVideo.fraction, 0.001f)

        val audioMid = tracker.onAudioStage(audioRatio = 0.5f, elapsedMs = 9_500L)
        assertEquals(0.94f, audioMid.fraction, 0.001f)

        val audioDone = tracker.onAudioStage(audioRatio = 1.0f, elapsedMs = 9_900L)
        assertEquals(0.98f, audioDone.fraction, 0.001f)

        val done = tracker.onCompleted()
        assertEquals(1.0f, done.fraction, 0.0001f)
        assertNull(done.estimatedRemainingMs)
    }

    @Test
    fun monotonicGuardPreventsBackwardJumpsOnTimestampJitter() {
        val tracker = RenderProgressTracker(
            trimStartMs = 0L,
            trimEndMs = 10_000L,
            includeAudioStage = false,
        )

        val forward = tracker.onVideoFrame(
            ptsUs = 5_000_000L,
            sourceFramesProcessed = 50,
            estimatedSourceFrames = 100,
            elapsedMs = 2_000L,
        )
        val jitterBack = tracker.onVideoFrame(
            ptsUs = 4_800_000L,
            sourceFramesProcessed = 51,
            estimatedSourceFrames = 100,
            elapsedMs = 2_050L,
        )
        assertEquals(forward.fraction, jitterBack.fraction, 0.0001f)
    }

    @Test
    fun etaComputesAccuratelyAndFormatsCleanly() {
        val tracker = RenderProgressTracker(
            trimStartMs = 0L,
            trimEndMs = 10_000L,
            includeAudioStage = true,
        )

        // At 50% of 0.90 = 0.45 after 4500ms => remaining should be ~5500ms
        val mid = tracker.onVideoFrame(
            ptsUs = 5_000_000L,
            sourceFramesProcessed = 20,
            estimatedSourceFrames = 40,
            elapsedMs = 4_500L,
        )
        assertNotNull(mid.estimatedRemainingMs)
        assertTrue(
            "Expected ETA around 5500ms, got ${mid.estimatedRemainingMs}",
            mid.estimatedRemainingMs in 5_000L..6_000L,
        )

        assertNull(RenderProgressTracker.formatEtaShort(null))
        assertEquals("<1s left", RenderProgressTracker.formatEtaShort(400L))
        assertEquals("~12s left", RenderProgressTracker.formatEtaShort(12_100L))
        assertEquals("~1m 05s left", RenderProgressTracker.formatEtaShort(65_000L))
    }
}
