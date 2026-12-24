package com.meetingnotes.app.worker

import android.content.Context
import android.util.Log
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
        // capturing/decoding speech. Retry when the device is idle again.
        if (RecordingState.flow.value.isRecording) {
            Log.i(TAG, "Deferring speaker identification for meeting $meetingId until recording stops")
            return Result.retry()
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

        fun workName(meetingId: Long): String = "diarisation-$meetingId"

        fun meetingTag(meetingId: Long): String = "$MEETING_TAG_PREFIX$meetingId"

        fun enqueue(context: Context, meetingId: Long): UUID? {
            if (meetingId < 0L) return null
            val request = OneTimeWorkRequestBuilder<DiarisationWorker>()
                .addTag(WORK_TAG)
                .addTag(meetingTag(meetingId))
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
