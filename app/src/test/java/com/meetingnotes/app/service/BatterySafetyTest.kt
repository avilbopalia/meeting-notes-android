package com.meetingnotes.app.service

import com.meetingnotes.app.stt.sherpaStreamingThreadCount
import com.meetingnotes.app.worker.DiarisationWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatterySafetyTest {
    @Test
    fun autoStopAllowsNormalActiveAndPausedRecordings() {
        assertNull(
            RecordingService.checkAutoStopReason(
                elapsedMs = RecordingService.MAX_RECORDING_DURATION_MS - 1L,
                paused = false,
                pausedElapsedMs = 0L,
            )
        )
        assertNull(
            RecordingService.checkAutoStopReason(
                elapsedMs = 60_000L,
                paused = true,
                pausedElapsedMs = RecordingService.MAX_PAUSED_DURATION_MS - 1L,
            )
        )
    }

    @Test
    fun autoStopTriggersAtPausedAndActiveSafetyLimits() {
        val pausedReason = RecordingService.checkAutoStopReason(
            elapsedMs = 60_000L,
            paused = true,
            pausedElapsedMs = RecordingService.MAX_PAUSED_DURATION_MS,
        )
        assertNotNull(pausedReason)
        assertTrue(pausedReason!!.contains("paused"))

        val activeReason = RecordingService.checkAutoStopReason(
            elapsedMs = RecordingService.MAX_RECORDING_DURATION_MS,
            paused = false,
            pausedElapsedMs = 0L,
        )
        assertNotNull(activeReason)
        assertTrue(activeReason!!.contains("4-hour"))
    }

    @Test
    fun wakeLockTimeoutExceedsMaxRecordingDuration() {
        assertTrue(RecordingService.WAKE_LOCK_TIMEOUT_MS > RecordingService.MAX_RECORDING_DURATION_MS)
    }

    @Test
    fun sherpaStreamingThreadsCappedBetweenOneAndTwo() {
        assertEquals(1, sherpaStreamingThreadCount(0))
        assertEquals(1, sherpaStreamingThreadCount(1))
        assertEquals(2, sherpaStreamingThreadCount(2))
        assertEquals(2, sherpaStreamingThreadCount(8))
    }

    @Test
    fun diarisationRetryStopsAfterCap() {
        assertTrue(DiarisationWorker.shouldRetryWhileRecording(0))
        assertTrue(DiarisationWorker.shouldRetryWhileRecording(DiarisationWorker.MAX_DEFERRED_RETRIES - 1))
        assertFalse(DiarisationWorker.shouldRetryWhileRecording(DiarisationWorker.MAX_DEFERRED_RETRIES))
        assertFalse(DiarisationWorker.shouldRetryWhileRecording(DiarisationWorker.MAX_DEFERRED_RETRIES + 3))
    }
}
