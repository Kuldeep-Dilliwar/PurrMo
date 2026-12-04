package com.example.engine

/**
 * Pure-Kotlin playback & seek state logic for trimmed video previewing.
 *
 * Eliminates the classic Android `MediaPlayer` async-seek race where `currentPosition` still
 * reports the old pre-seek timestamp for 150–400ms after `seekTo(...)`, which otherwise causes
 * a polling loop to falsely detect "past trim end" and repeatedly re-seek or keep playing the old
 * trim segment.
 */
object TrimPlaybackController {

    /** Safety ceiling in case an OEM MediaPlayer never invokes `OnSeekCompleteListener`. */
    const val SEEK_TIMEOUT_MS: Long = 1_200L

    /** Loop back slightly before `trimEndMs` so NuPlayer never slips past EOF or into excluded frames. */
    const val LOOP_END_MARGIN_MS: Long = 45L

    /**
     * Tracks single-in-flight asynchronous `MediaPlayer.seekTo` operations so rapid handle drags
     * coalesce cleanly to the latest requested timestamp without flooding NuPlayer's seek queue.
     */
    class SeekGate {
        var inFlightTargetMs: Long? = null
            private set
        var inFlightStartedAtMs: Long = 0L
            private set
        var queuedTargetMs: Long? = null
            private set
        var pendingResumeAfterSeek: Boolean = false
            private set

        /**
         * Requests a seek to [targetMs]. Returns the timestamp to pass to `MediaPlayer.seekTo`
         * right now, or `null` if a seek is already in flight (in which case [targetMs] is
         * coalesced into [queuedTargetMs] and dispatched automatically when `OnSeekComplete` fires).
         */
        fun requestSeek(
            targetMs: Long,
            nowMs: Long,
            resumeOnComplete: Boolean = false,
            forceImmediate: Boolean = false,
        ): Long? {
            val safeTarget = targetMs.coerceAtLeast(0L)
            if (resumeOnComplete) {
                pendingResumeAfterSeek = true
            }
            val active = inFlightTargetMs
            val isStaleInFlight = active != null && (nowMs - inFlightStartedAtMs) >= SEEK_TIMEOUT_MS
            if (active == null || isStaleInFlight || forceImmediate) {
                inFlightTargetMs = safeTarget
                inFlightStartedAtMs = nowMs
                queuedTargetMs = null
                return safeTarget
            }
            queuedTargetMs = safeTarget
            return null
        }

        /**
         * Called when `MediaPlayer.OnSeekCompleteListener` fires.
         * Returns `(nextQueuedSeekMs, shouldResumeNow)`.
         */
        fun onSeekComplete(nowMs: Long): Pair<Long?, Boolean> {
            val next = queuedTargetMs
            if (next != null) {
                queuedTargetMs = null
                inFlightTargetMs = next
                inFlightStartedAtMs = nowMs
                return next to false
            }
            inFlightTargetMs = null
            inFlightStartedAtMs = 0L
            val resume = pendingResumeAfterSeek
            pendingResumeAfterSeek = false
            return null to resume
        }

        /**
         * Returns true while an async seek is in flight (within [SEEK_TIMEOUT_MS]) so polling loops
         * ignore stale `MediaPlayer.currentPosition` values until the seek lands.
         */
        fun isSeekInFlight(nowMs: Long): Boolean {
            if (inFlightTargetMs == null) return false
            if ((nowMs - inFlightStartedAtMs) >= SEEK_TIMEOUT_MS) {
                // Safety auto-release if OEM codec dropped OnSeekComplete
                inFlightTargetMs = null
                inFlightStartedAtMs = 0L
                queuedTargetMs = null
                return false
            }
            return true
        }

        fun cancelPendingResume() {
            pendingResumeAfterSeek = false
        }

        fun reset() {
            inFlightTargetMs = null
            inFlightStartedAtMs = 0L
            queuedTargetMs = null
            pendingResumeAfterSeek = false
        }
    }

    /**
     * Evaluates a polled absolute `MediaPlayer` timestamp against the active `[trimStartMs, trimEndMs]`
     * window. Returns true if playback has drifted outside the trim window and must loop to
     * [trimStartMs]. Always returns false while a seek is in flight.
     */
    fun shouldLoopToStart(
        absolutePosMs: Long,
        trimStartMs: Long,
        trimEndMs: Long,
        isSeekInFlight: Boolean,
    ): Boolean {
        if (isSeekInFlight) return false
        val safeStart = trimStartMs.coerceAtLeast(0L)
        if (trimEndMs == Long.MAX_VALUE || trimEndMs <= safeStart) return false
        val loopThreshold = (trimEndMs - LOOP_END_MARGIN_MS).coerceAtLeast(safeStart + 100L)
        return absolutePosMs >= loopThreshold
    }

    /**
     * Computes the clean relative timecode (`0 .. clipDuration`) shown in the preview player badge
     * from an absolute source timestamp.
     */
    fun computeRelativeDisplayPosMs(
        absolutePosMs: Long,
        trimStartMs: Long,
        trimEndMs: Long,
        totalDurationMs: Long,
    ): Long {
        val safeStart = trimStartMs.coerceAtLeast(0L)
        val clipDuration = computeDisplayedClipDurationMs(totalDurationMs, safeStart, trimEndMs)
        val relative = (absolutePosMs - safeStart).coerceAtLeast(0L)
        return if (clipDuration > 0L) relative.coerceAtMost(clipDuration) else relative
    }

    fun computeDisplayedClipDurationMs(
        totalDurationMs: Long,
        trimStartMs: Long,
        trimEndMs: Long,
    ): Long {
        val safeStart = trimStartMs.coerceAtLeast(0L)
        return if (trimEndMs < Long.MAX_VALUE && trimEndMs > safeStart) {
            (trimEndMs - safeStart).coerceAtLeast(0L)
        } else {
            (totalDurationMs - safeStart).coerceAtLeast(0L)
        }
    }
}
