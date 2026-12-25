package com.example

import com.example.service.DrainExitOutcome
import com.example.service.DrainOwnershipCoordinator
import com.example.service.ServiceDestroyOutcome
import com.example.service.ServiceIdleOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrainOwnershipCoordinatorTest {

    @Test
    fun staleDrainLoop_afterRestart_cannotClearReplacementDrain() {
        val coordinator = DrainOwnershipCoordinator()
        val service1 = coordinator.claimService(0L)
        val drain1 = coordinator.tryClaimDrain(isFallback = false)
        assertNotNull(drain1)
        assertTrue(coordinator.isServiceActive())
        assertTrue(coordinator.isDrainRunning())

        // Service 1 dies while drain1 is unwinding and job 2 is waiting
        assertEquals(
            ServiceDestroyOutcome.RESTART_PENDING,
            coordinator.onServiceDestroyed(
                serviceToken = service1,
                hasActiveFallbackDrain = false,
                hasUncancelledPending = true,
            ),
        )
        assertFalse(coordinator.isServiceActive())
        assertFalse(coordinator.isDrainRunning())

        // Replacement service 2 and drain 2 start for job 2
        val service2 = coordinator.claimService(0L)
        assertNotEquals(service1, service2)
        val drain2 = coordinator.tryClaimDrain(isFallback = false)
        assertNotNull(drain2)
        assertNotEquals(drain1, drain2)

        // Old unwinding drain1 exits -> must be a complete no-op
        assertEquals(
            DrainExitOutcome.STALE_LOOP,
            coordinator.exitDrain(drain1!!, hasUncancelledPending = false),
        )
        assertTrue(coordinator.isDrainRunning())
        assertTrue(coordinator.isServiceActive())

        // Active drain2 cannot be bypassed by a third concurrent drain claim
        assertNull(coordinator.tryClaimDrain(isFallback = false))

        // Active drain2 exits cleanly once idle
        assertEquals(
            DrainExitOutcome.IDLE,
            coordinator.exitDrain(drain2!!, hasUncancelledPending = false),
        )
        assertFalse(coordinator.isDrainRunning())
    }

    @Test
    fun staleDrainLoop_beforeReplacementClaims_isStillIgnored() {
        val coordinator = DrainOwnershipCoordinator()
        val service1 = coordinator.claimService(0L)
        val drain1 = coordinator.tryClaimDrain(isFallback = false)!!

        // onServiceDestroyed revokes drain1 before service2 even starts
        assertEquals(
            ServiceDestroyOutcome.RESTART_PENDING,
            coordinator.onServiceDestroyed(
                serviceToken = service1,
                hasActiveFallbackDrain = false,
                hasUncancelledPending = true,
            ),
        )

        // drain1 finishes unwinding before replacement loop calls tryClaimDrain
        assertEquals(
            DrainExitOutcome.STALE_LOOP,
            coordinator.exitDrain(drain1, hasUncancelledPending = true),
        )
        assertFalse(coordinator.isDrainRunning())

        // Replacement drain claims a new monotonic token
        val drain2 = coordinator.tryClaimDrain(isFallback = false)
        assertNotNull(drain2)
        assertNotEquals(drain1, drain2)
        assertTrue(coordinator.isDrainRunning())
    }

    @Test
    fun tryMarkServiceIdle_respectsTokenActiveJobAndPendingQueue() {
        val coordinator = DrainOwnershipCoordinator()
        val service1 = coordinator.claimService(0L)
        val drain1 = coordinator.tryClaimDrain(isFallback = false)!!

        // Outdated or zero service token is rejected while service1 owns activeServiceToken
        assertEquals(
            ServiceIdleOutcome.STALE_SERVICE,
            coordinator.tryMarkServiceIdle(
                serviceToken = 0L,
                hasActiveJob = false,
                hasUncancelledPending = false,
            ),
        )
        assertEquals(
            ServiceIdleOutcome.STALE_SERVICE,
            coordinator.tryMarkServiceIdle(
                serviceToken = service1 + 99L,
                hasActiveJob = false,
                hasUncancelledPending = false,
            ),
        )
        assertTrue(coordinator.isServiceActive())

        // Active job keeps service alive even when pending queue is empty
        assertEquals(
            ServiceIdleOutcome.KEEP_ALIVE,
            coordinator.tryMarkServiceIdle(
                serviceToken = service1,
                hasActiveJob = true,
                hasUncancelledPending = false,
            ),
        )
        assertTrue(coordinator.isServiceActive())

        // Pending job with a running drain loop keeps service alive without duplicate restart
        assertEquals(
            ServiceIdleOutcome.KEEP_ALIVE,
            coordinator.tryMarkServiceIdle(
                serviceToken = service1,
                hasActiveJob = false,
                hasUncancelledPending = true,
            ),
        )
        assertTrue(coordinator.isServiceActive())

        // Drain stops, pending job arrives -> asks to restart
        assertEquals(
            DrainExitOutcome.IDLE,
            coordinator.exitDrain(drain1, hasUncancelledPending = false),
        )
        assertEquals(
            ServiceIdleOutcome.RESTART_PENDING,
            coordinator.tryMarkServiceIdle(
                serviceToken = service1,
                hasActiveJob = false,
                hasUncancelledPending = true,
            ),
        )
        assertTrue(coordinator.isServiceActive())

        // Truly idle (no active job, no pending) -> marks service idle
        assertEquals(
            ServiceIdleOutcome.MARKED_IDLE,
            coordinator.tryMarkServiceIdle(
                serviceToken = service1,
                hasActiveJob = false,
                hasUncancelledPending = false,
            ),
        )
        assertFalse(coordinator.isServiceActive())
    }

    @Test
    fun onServiceDestroyed_preservesFallbackDrainAndIgnoresStaleService() {
        val coordinator = DrainOwnershipCoordinator()
        val service1 = coordinator.claimService(0L)
        val fallbackDrain = coordinator.tryClaimDrain(isFallback = true)!!

        // Dying service while fallback drain owns the token must keep fallback alive
        assertEquals(
            ServiceDestroyOutcome.KEEP_FALLBACK_ALIVE,
            coordinator.onServiceDestroyed(
                serviceToken = service1,
                hasActiveFallbackDrain = false,
                hasUncancelledPending = true,
            ),
        )
        assertFalse(coordinator.isServiceActive())
        assertTrue(coordinator.isDrainRunning())

        // Explicit hasActiveFallbackDrain flag also preserves drain token
        val service2 = coordinator.claimService(0L)
        assertEquals(
            ServiceDestroyOutcome.KEEP_FALLBACK_ALIVE,
            coordinator.onServiceDestroyed(
                serviceToken = service2,
                hasActiveFallbackDrain = true,
                hasUncancelledPending = false,
            ),
        )
        assertTrue(coordinator.isDrainRunning())

        // Another service takes over; stale service1 and token 0L cannot tear it down
        val service3 = coordinator.claimService(0L)
        assertEquals(
            ServiceDestroyOutcome.STALE_SERVICE,
            coordinator.onServiceDestroyed(
                serviceToken = service1,
                hasActiveFallbackDrain = false,
                hasUncancelledPending = false,
            ),
        )
        assertEquals(
            ServiceDestroyOutcome.STALE_SERVICE,
            coordinator.onServiceDestroyed(
                serviceToken = 0L,
                hasActiveFallbackDrain = false,
                hasUncancelledPending = false,
            ),
        )
        assertTrue(coordinator.isServiceActive())
        assertTrue(coordinator.isDrainRunning())

        // Fallback drain itself can still exit cleanly and report pending restart
        assertEquals(
            DrainExitOutcome.RESTART_PENDING,
            coordinator.exitDrain(fallbackDrain, hasUncancelledPending = true),
        )
        assertFalse(coordinator.isDrainRunning())
    }

    @Test
    fun activeDrainExit_withPendingJob_signalsRestartAndAllowsFreshClaim() {
        val coordinator = DrainOwnershipCoordinator()
        coordinator.claimService(0L)
        val drain1 = coordinator.tryClaimDrain(isFallback = true)!!

        assertEquals(
            DrainExitOutcome.RESTART_PENDING,
            coordinator.exitDrain(drain1, hasUncancelledPending = true),
        )
        assertFalse(coordinator.isDrainRunning())

        val drain2 = coordinator.tryClaimDrain(isFallback = false)
        assertNotNull(drain2)
        assertNotEquals(drain1, drain2)
        assertTrue(coordinator.isDrainRunning())
    }
}
