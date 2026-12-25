package com.example

import com.example.service.CancelCurrentOutcome
import com.example.service.RenderCancelCoordinator
import com.example.service.resolveCancelCurrentOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderCancelCoordinatorTest {

    @Test
    fun cancellingOneJobDoesNotCancelOrGetResetByNextJob() {
        val coordinator = RenderCancelCoordinator()
        val gen = coordinator.beginNewBatch()

        val token1 = coordinator.registerJob(jobId = 1L, batchGeneration = gen)
        val token2 = coordinator.registerJob(jobId = 2L, batchGeneration = gen)

        coordinator.cancelJob(1L)

        assertTrue(token1.get())
        assertTrue(coordinator.isJobCancelled(1L, gen, token1))
        assertFalse(token2.get())
        assertFalse(coordinator.isJobCancelled(2L, gen, token2))

        // Polling/registering job 2 again must NEVER reset job 1's cancelled token
        val token2Again = coordinator.registerJob(jobId = 2L, batchGeneration = gen)
        assertFalse(token2Again.get())
        assertTrue(token1.get())
        assertTrue(coordinator.isJobCancelled(1L, gen, token1))
    }

    @Test
    fun staleProgressFromCancelledOrPreviousJobIsRejected() {
        val coordinator = RenderCancelCoordinator()
        val gen = coordinator.beginNewBatch()
        val token1 = coordinator.registerJob(jobId = 1L, batchGeneration = gen)
        val token2 = coordinator.registerJob(jobId = 2L, batchGeneration = gen)

        assertTrue(coordinator.shouldAcceptProgress(1L, gen, activeJobId = 1L, token = token1))

        coordinator.cancelJob(1L)
        assertFalse(coordinator.shouldAcceptProgress(1L, gen, activeJobId = 1L, token = token1))
        assertFalse(coordinator.shouldAcceptProgress(1L, gen, activeJobId = 2L, token = token1))

        // Job 2 remains accepted while active and not cancelled
        assertTrue(coordinator.shouldAcceptProgress(2L, gen, activeJobId = 2L, token = token2))
    }

    @Test
    fun cancelAllBlocksProgressNotificationsAndCommitForOldBatch() {
        val coordinator = RenderCancelCoordinator()
        val gen = coordinator.beginNewBatch()
        val token1 = coordinator.registerJob(jobId = 1L, batchGeneration = gen)
        val token2 = coordinator.registerJob(jobId = 2L, batchGeneration = gen)

        coordinator.cancelAll(activeJobId = 1L)

        assertTrue(coordinator.isBatchCancelled(gen))
        assertTrue(coordinator.isCurrentBatchCancelled())
        assertTrue(token1.get())
        assertTrue(token2.get())
        assertFalse(coordinator.shouldAcceptProgress(1L, gen, activeJobId = null, token = token1))
        assertFalse(coordinator.shouldAcceptProgress(1L, gen, activeJobId = 1L, token = token1))
        assertFalse(coordinator.shouldCommitJobOutput(1L, gen, token = token1))
        assertFalse(coordinator.shouldCommitJobOutput(2L, gen, token = token2))
        assertFalse(
            coordinator.shouldPostProgressNotification(
                isServiceActive = true,
                jobId = 1L,
                batchGeneration = gen,
                activeJobId = 1L,
                token = token1,
            ),
        )
    }

    @Test
    fun newBatchAfterCancelAllRunsCleanlyWhileOldBatchStaysCancelled() {
        val coordinator = RenderCancelCoordinator()
        val oldGen = coordinator.beginNewBatch()
        val oldToken = coordinator.registerJob(jobId = 1L, batchGeneration = oldGen)

        coordinator.cancelAll(activeJobId = 1L)

        val newGen = coordinator.beginNewBatch()
        val newToken = coordinator.registerJob(jobId = 2L, batchGeneration = newGen)

        assertTrue(coordinator.isBatchCancelled(oldGen))
        assertFalse(coordinator.isBatchCancelled(newGen))
        assertFalse(coordinator.isCurrentBatchCancelled())

        // Old unwinding thread must stay permanently cancelled & rejected
        assertTrue(oldToken.get())
        assertTrue(coordinator.isJobCancelled(1L, oldGen, oldToken))
        assertFalse(coordinator.shouldCommitJobOutput(1L, oldGen, oldToken))
        assertFalse(coordinator.shouldAcceptProgress(1L, oldGen, activeJobId = 2L, token = oldToken))

        // New batch job runs cleanly
        assertFalse(newToken.get())
        assertTrue(coordinator.shouldCommitJobOutput(2L, newGen, newToken))
        assertTrue(coordinator.shouldAcceptProgress(2L, newGen, activeJobId = 2L, token = newToken))
        assertTrue(
            coordinator.shouldPostProgressNotification(
                isServiceActive = true,
                jobId = 2L,
                batchGeneration = newGen,
                activeJobId = 2L,
                token = newToken,
            ),
        )
        assertFalse(
            coordinator.shouldPostProgressNotification(
                isServiceActive = false,
                jobId = 2L,
                batchGeneration = newGen,
                activeJobId = 2L,
                token = newToken,
            ),
        )
    }

    @Test
    fun releaseJobKeepsExistingTokenReferenceCancelled() {
        val coordinator = RenderCancelCoordinator()
        val gen = coordinator.beginNewBatch()
        val token = coordinator.registerJob(jobId = 42L, batchGeneration = gen)

        coordinator.cancelJob(42L)
        coordinator.releaseJob(42L)

        assertTrue(token.get())
        assertFalse(coordinator.shouldCommitJobOutput(42L, gen, token = token))
    }

    @Test
    fun resolveCancelCurrentOutcomeMatchesQueueState() {
        assertEquals(
            CancelCurrentOutcome.NO_ACTIVE_JOB,
            resolveCancelCurrentOutcome(hasActiveJob = false, pendingCount = 0),
        )
        assertEquals(
            CancelCurrentOutcome.NO_ACTIVE_JOB,
            resolveCancelCurrentOutcome(hasActiveJob = false, pendingCount = 2),
        )
        assertEquals(
            CancelCurrentOutcome.CANCELLING_SINGLE,
            resolveCancelCurrentOutcome(hasActiveJob = true, pendingCount = 0),
        )
        assertEquals(
            CancelCurrentOutcome.CANCELLING_ADVANCING_QUEUE,
            resolveCancelCurrentOutcome(hasActiveJob = true, pendingCount = 1),
        )
    }

    @Test
    fun staleCancelAllGenerationDoesNotAbortNewerBatch() {
        val coordinator = RenderCancelCoordinator()
        val gen1 = coordinator.beginNewBatch()
        assertEquals(gen1, coordinator.currentBatchGeneration())
        assertTrue(coordinator.shouldAbortBatchForGeneration(gen1))
        assertTrue(coordinator.shouldAbortBatchForGeneration(-1L))

        val gen2 = coordinator.beginNewBatch()
        assertEquals(gen2, coordinator.currentBatchGeneration())
        assertFalse(coordinator.shouldAbortBatchForGeneration(gen1))
        assertTrue(coordinator.shouldAbortBatchForGeneration(gen2))
        assertTrue(coordinator.shouldAbortBatchForGeneration(-1L))
    }

    @Test
    fun soleActiveJobCancelAdvancesCancelledGenerationForFreshBatch() {
        val coordinator = RenderCancelCoordinator()
        val gen1 = coordinator.beginNewBatch()
        val token1 = coordinator.registerJob(jobId = 10L, batchGeneration = gen1)

        // Sole active job cancel (pending queue empty) uses cancelAll(active.jobId)
        coordinator.cancelAll(activeJobId = 10L)

        assertTrue(token1.get())
        assertTrue(coordinator.isCurrentBatchCancelled())
        assertTrue(coordinator.isBatchCancelled(gen1))

        val gen2 = coordinator.beginNewBatch()
        val token2 = coordinator.registerJob(jobId = 11L, batchGeneration = gen2)
        assertFalse(coordinator.isCurrentBatchCancelled())
        assertFalse(coordinator.isBatchCancelled(gen2))
        assertTrue(coordinator.shouldCommitJobOutput(11L, gen2, token2))
        assertFalse(coordinator.shouldCommitJobOutput(10L, gen1, token1))
    }
}
