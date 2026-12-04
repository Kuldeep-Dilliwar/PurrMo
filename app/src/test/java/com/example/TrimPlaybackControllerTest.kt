package com.example

import com.example.engine.TrimPlaybackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimPlaybackControllerTest {

    @Test
    fun seekGate_coalescesRapidScrubSeeksToLatestTarget() {
        val gate = TrimPlaybackController.SeekGate()

        // First scrub dispatches immediately
        assertEquals(12_000L, gate.requestSeek(12_000L, nowMs = 1_000L))
        assertTrue(gate.isSeekInFlight(nowMs = 1_050L))

        // Subsequent scrubs while in flight coalesce to newest target without flooding MediaPlayer
        assertNull(gate.requestSeek(14_500L, nowMs = 1_020L))
        assertNull(gate.requestSeek(18_200L, nowMs = 1_040L))
        assertEquals(18_200L, gate.queuedTargetMs)

        // When first seek completes, SeekGate immediately dispatches the coalesced target
        val (nextTarget, shouldResume) = gate.onSeekComplete(nowMs = 1_120L)
        assertEquals(18_200L, nextTarget)
        assertFalse(shouldResume)
        assertTrue(gate.isSeekInFlight(nowMs = 1_130L))

        // Final seek completion clears in-flight state
        val (afterFinal, resumeFinal) = gate.onSeekComplete(nowMs = 1_240L)
        assertNull(afterFinal)
        assertFalse(resumeFinal)
        assertFalse(gate.isSeekInFlight(nowMs = 1_250L))
    }

    @Test
    fun seekGate_committedTrimResumesOnlyAfterFinalSeekLands() {
        val gate = TrimPlaybackController.SeekGate()

        // User was scrubbing, then released handle -> committed trim forces seek to new Start with resume=true
        assertEquals(20_000L, gate.requestSeek(20_000L, nowMs = 5_000L))
        assertEquals(
            35_000L,
            gate.requestSeek(35_000L, nowMs = 5_050L, resumeOnComplete = true, forceImmediate = true),
        )
        assertTrue(gate.pendingResumeAfterSeek)

        val (next, shouldResume) = gate.onSeekComplete(nowMs = 5_220L)
        assertNull(next)
        assertTrue(shouldResume)
        assertFalse(gate.pendingResumeAfterSeek)
    }

    @Test
    fun seekGate_cancelPendingResume_preventsAutoStartWhenNewScrubBegins() {
        val gate = TrimPlaybackController.SeekGate()
        gate.requestSeek(10_000L, nowMs = 100L, resumeOnComplete = true, forceImmediate = true)
        assertTrue(gate.pendingResumeAfterSeek)

        gate.cancelPendingResume()
        assertFalse(gate.pendingResumeAfterSeek)

        val (_, shouldResume) = gate.onSeekComplete(nowMs = 200L)
        assertFalse(shouldResume)
    }

    @Test
    fun seekGate_autoReleasesAfterSafetyTimeoutIfOemDropsCallback() {
        val gate = TrimPlaybackController.SeekGate()
        gate.requestSeek(40_000L, nowMs = 1_000L, resumeOnComplete = true)

        assertTrue(gate.isSeekInFlight(nowMs = 1_000L + TrimPlaybackController.SEEK_TIMEOUT_MS - 1L))
        assertFalse(gate.isSeekInFlight(nowMs = 1_000L + TrimPlaybackController.SEEK_TIMEOUT_MS))
        // Pending resume remains available for the polling loop safety net to consume
        assertTrue(gate.pendingResumeAfterSeek)
        val (next, shouldResume) = gate.onSeekComplete(nowMs = 1_000L + TrimPlaybackController.SEEK_TIMEOUT_MS)
        assertNull(next)
        assertTrue(shouldResume)
    }

    @Test
    fun shouldLoopToStart_suppressesLoopWhileSeekInFlight() {
        // Stale pre-seek position past the new trimEnd must NEVER trigger another loop seek while in flight
        assertFalse(
            TrimPlaybackController.shouldLoopToStart(
                absolutePosMs = 95_000L,
                trimStartMs = 10_000L,
                trimEndMs = 30_000L,
                isSeekInFlight = true,
            ),
        )
    }

    @Test
    fun shouldLoopToStart_triggersAtTrimEndMarginAndIgnoresInsideWindow() {
        assertFalse(
            TrimPlaybackController.shouldLoopToStart(
                absolutePosMs = 29_900L,
                trimStartMs = 10_000L,
                trimEndMs = 30_000L,
                isSeekInFlight = false,
            ),
        )
        assertTrue(
            TrimPlaybackController.shouldLoopToStart(
                absolutePosMs = 30_000L - TrimPlaybackController.LOOP_END_MARGIN_MS,
                trimStartMs = 10_000L,
                trimEndMs = 30_000L,
                isSeekInFlight = false,
            ),
        )
        // Unbounded full-clip playback delegates looping to MediaPlayer.isLooping
        assertFalse(
            TrimPlaybackController.shouldLoopToStart(
                absolutePosMs = 120_000L,
                trimStartMs = 0L,
                trimEndMs = Long.MAX_VALUE,
                isSeekInFlight = false,
            ),
        )
    }

    @Test
    fun relativeDisplayPos_neverMixesAbsoluteAndRelativeTimestamps() {
        // At trimStart (01:00), relative display must read 00:00 (not 01:00)
        assertEquals(
            0L,
            TrimPlaybackController.computeRelativeDisplayPosMs(
                absolutePosMs = 60_000L,
                trimStartMs = 60_000L,
                trimEndMs = 80_000L,
                totalDurationMs = 180_000L,
            ),
        )
        // 5 seconds into trimmed window -> 00:05
        assertEquals(
            5_000L,
            TrimPlaybackController.computeRelativeDisplayPosMs(
                absolutePosMs = 65_000L,
                trimStartMs = 60_000L,
                trimEndMs = 80_000L,
                totalDurationMs = 180_000L,
            ),
        )
        // Clamped to clip duration (20s) even if decoder overshoots by a few ms
        assertEquals(
            20_000L,
            TrimPlaybackController.computeRelativeDisplayPosMs(
                absolutePosMs = 82_000L,
                trimStartMs = 60_000L,
                trimEndMs = 80_000L,
                totalDurationMs = 180_000L,
            ),
        )
    }
}
