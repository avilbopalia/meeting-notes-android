package com.meetingnotes.app.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.service.RecordingState
import com.meetingnotes.app.stt.DiarisationRunner
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Durable post-stop speaker diarisation worker. Enqueued with [ExistingWorkPolicy.KEEP]
 * per meeting so automatic post-stop runs and manual "Identify speakers" taps never
 * execute concurrent [OfflineSpeakerDiarization] passes on the same meeting.
 */
class DiarisationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val meetingId = inputData.getLong(KEY_MEETING_ID, -1L)
        if (meetingId < 0L) return Result.failure()
        // Never start a CPU-heavy diarisation pass while a new recording is
        // capturing/decoding speech. Retry with a cap so deferred work cannot
        // keep waking the device indefinitely.
        if (RecordingState.flow.value.isRecording) {
            if (shouldRetryWhileRecording(runAttemptCount)) {
                Log.i(TAG, "Deferring speaker identification for meeting $meetingId until recording stops (attempt ${runAttemptCount + 1}/$MAX_DEFERRED_RETRIES)")
                return Result.retry()
            }
            Log.w(TAG, "Stopping deferred speaker identification for meeting $meetingId after $runAttemptCount attempts")
            return Result.failure(
                workDataOf(
                    KEY_MEETING_ID to meetingId,
                    KEY_ERROR to "Speaker identification deferred too many times — tap Identify speakers to run it later",
                )
            )
        }
        val app = applicationContext as MeetingNotesApp
        val result = DiarisationRunner.run(app, meetingId)
        return result.fold(
            onSuccess = { count ->
                Result.success(workDataOf(KEY_MEETING_ID to meetingId, KEY_LABELED_COUNT to count))
            },
            onFailure = { error ->
                Log.w(TAG, "Diarisation failed for meeting $meetingId", error)
                Result.failure(
                    workDataOf(
                        KEY_MEETING_ID to meetingId,
                        KEY_ERROR to (error.message ?: "Speaker identification failed"),
                    )
                )
            },
        )
    }

    companion object {
        private const val TAG = "DiarisationWorker"
        const val WORK_TAG = "diarisation"
        const val MEETING_TAG_PREFIX = "diarisation-meeting-"
        const val KEY_MEETING_ID = "meeting_id"
        const val KEY_LABELED_COUNT = "labeled_count"
        const val KEY_ERROR = "error"
        internal const val MAX_DEFERRED_RETRIES = 5

        internal fun shouldRetryWhileRecording(runAttemptCount: Int): Boolean =
            runAttemptCount < MAX_DEFERRED_RETRIES

        fun workName(meetingId: Long): String = "diarisation-$meetingId"

        fun meetingTag(meetingId: Long): String = "$MEETING_TAG_PREFIX$meetingId"

        fun enqueue(context: Context, meetingId: Long): UUID? {
            if (meetingId < 0L) return null
            val request = OneTimeWorkRequestBuilder<DiarisationWorker>()
                .addTag(WORK_TAG)
                .addTag(meetingTag(meetingId))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_MEETING_ID to meetingId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(meetingId),
                ExistingWorkPolicy.KEEP,
                request,
            )
            return request.id
        }
    }
}
