package com.meetingnotes.app.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.data.ActionItemEntity
import com.meetingnotes.app.data.ChapterEntity
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.SummaryEntity
import com.meetingnotes.app.llm.DuckDuckGoSearchProvider
import com.meetingnotes.app.llm.LlmException
import com.meetingnotes.app.llm.LocalLiteRtSummarizer
import com.meetingnotes.app.llm.MinutesData
import com.meetingnotes.app.llm.OpenCodeGoSummarizer
import com.meetingnotes.app.llm.Summarizer
import com.meetingnotes.app.widget.LastMeetingWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Builds the configured [Summarizer] from current settings + encrypted key. */
fun buildSummarizer(
    app: MeetingNotesApp,
    provider: LlmProvider,
    baseUrl: String,
    model: String,
    webSearchEnabled: Boolean = true,
    minutesTemplate: MinutesTemplate = MinutesTemplate.GENERAL,
    customPromptInstruction: String = "",
): Summarizer =
    when (provider) {
        LlmProvider.OPENCODE_GO -> OpenCodeGoSummarizer(
            baseUrl = baseUrl,
            model = model,
            apiKeyProvider = { app.apiKeyStore.get() },
            searchProvider = if (webSearchEnabled) DuckDuckGoSearchProvider() else null,
            minutesTemplate = minutesTemplate,
            customPromptInstruction = customPromptInstruction,
        )
        LlmProvider.LOCAL -> LocalLiteRtSummarizer()
    }

/**
 * Final minutes generation. Runs after recording stops (and on Regenerate):
 * retries with exponential backoff only on transient/retryable failures.
 */
class FinalSummaryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as MeetingNotesApp
        val meetingId = inputData.getLong(KEY_MEETING_ID, -1)
        if (meetingId < 0) return Result.failure()
        val dao = app.database.meetingDao()
        val meeting = dao.getById(meetingId) ?: return Result.failure()

        val segments = withContext(Dispatchers.IO) { dao.getSegments(meetingId) }
        val transcript = segments.joinToString("\n") { seg ->
            val speakerPrefix = seg.speaker?.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
            "$speakerPrefix${seg.text}"
        }
        // Backfill duration from the last segment when the row still has 0 (older recordings).
        val effectiveDuration = if (meeting.durationMs > 0) meeting.durationMs
        else segments.lastOrNull()?.endMs ?: meeting.durationMs
        if (transcript.isBlank()) {
            withContext(Dispatchers.IO) {
                dao.update(meeting.copy(status = "DONE"))
            }
            LastMeetingWidget.updateAll(applicationContext)
            return Result.success()
        }

        val settings = app.settings.snapshot()
        val hasApiKey = withContext(Dispatchers.IO) { app.apiKeyStore.get().isNotBlank() }
        if (settings.provider == LlmProvider.LOCAL ||
            (settings.provider == LlmProvider.OPENCODE_GO && !hasApiKey)
        ) {
            withContext(Dispatchers.IO) {
                dao.getById(meetingId)?.let { dao.update(it.copy(status = "FAILED")) }
            }
            LastMeetingWidget.updateAll(applicationContext)
            return Result.failure()
        }

        // Template resolution: a per-meeting choice (user override or earlier
        // detection) wins; otherwise the Settings preset; AUTO detects the type
        // from this transcript and stores it on the meeting for later changes.
        val storedTemplate = meeting.template
            ?.let { runCatching { MinutesTemplate.valueOf(it) }.getOrNull() }
        var resolvedTemplate = storedTemplate ?: settings.minutesTemplate
        var summarizer = buildSummarizer(
            app = app,
            provider = settings.provider,
            baseUrl = settings.baseUrl,
            model = settings.model,
            webSearchEnabled = settings.webSearchEnabled,
            minutesTemplate = resolvedTemplate,
            customPromptInstruction = settings.customPromptInstruction,
        )
        if (resolvedTemplate == MinutesTemplate.AUTO) {
            val detected = summarizer.detectTemplate(transcript).getOrNull()
                ?: MinutesTemplate.GENERAL
            resolvedTemplate = detected
            withContext(Dispatchers.IO) {
                dao.getById(meetingId)?.let { dao.update(it.copy(template = detected.name)) }
            }
            if (detected != MinutesTemplate.GENERAL) {
                summarizer = buildSummarizer(
                    app = app,
                    provider = settings.provider,
                    baseUrl = settings.baseUrl,
                    model = settings.model,
                    webSearchEnabled = settings.webSearchEnabled,
                    minutesTemplate = detected,
                    customPromptInstruction = settings.customPromptInstruction,
                )
            }
        }
        withContext(Dispatchers.IO) {
            dao.getById(meetingId)?.let { dao.update(it.copy(status = "SUMMARIZING")) }
        }

        val summaryResult: kotlin.Result<MinutesData> = if (transcript.length <= 12_000) {
            summarizer.summarize(transcript, previousRollingMarkdown = null, isFinal = true)
        } else {
            // Long meeting: chunk by segments (~8k chars), accumulate rolling minutes
            // chunk-by-chunk (map), then one final consolidation call (reduce).
            try {
                val chunks = mutableListOf<String>()
                val current = StringBuilder()
                for (segment in segments) {
                    val speakerPrefix = segment.speaker?.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
                    val line = "$speakerPrefix${segment.text}"
                    if (current.length + line.length + 1 > 8_000 && current.isNotEmpty()) {
                        chunks.add(current.toString()); current.clear()
                    }
                    current.append(line).append('\n')
                }
                if (current.isNotEmpty()) chunks.add(current.toString())
                var accumulated: String? = null
                for (chunk in chunks) {
                    val part = summarizer.summarize(chunk, accumulated, isFinal = false)
                        .getOrElse { throw it }
                    accumulated = part.toMarkdown()
                }
                val rolling = accumulated
                if (!rolling.isNullOrBlank()) {
                    summarizer.summarize(
                        transcript = "Consolidate the accumulated rolling minutes above into the final meeting minutes without adding any unstated facts.",
                        previousRollingMarkdown = rolling,
                        isFinal = true,
                    )
                } else {
                    summarizer.summarize(transcript, previousRollingMarkdown = null, isFinal = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                kotlin.Result.failure(t)
            }
        }
        return summaryResult.fold(
            onSuccess = { minutes ->
                withContext(Dispatchers.IO) {
                    dao.insertSummary(
                        SummaryEntity(
                            meetingId = meetingId,
                            kind = "FINAL",
                            markdown = minutes.toMarkdown(),
                            json = minutes.toJson(),
                            createdAt = System.currentTimeMillis(),
                        )
                    )
                    // Tracked action items: atomically replace this meeting's rows on regenerate.
                    val actionRows = minutes.actionItems.mapIndexed { idx, item ->
                        ActionItemEntity(
                            meetingId = meetingId, seq = idx, task = item.task,
                            owner = item.owner, due = item.due,
                            createdAt = System.currentTimeMillis(),
                        )
                    }
                    dao.replaceActionItems(meetingId, actionRows)
                    val fresh = dao.getById(meetingId) ?: meeting
                    // AI title: set once, never overwrite a manual rename or an earlier AI title.
                    val aiTitle = fresh.aiTitle ?: minutes.title?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
                    dao.update(fresh.copy(status = "DONE", durationMs = effectiveDuration, aiTitle = aiTitle))
                }
                // Auto chapters: best-effort second pass for longer meetings.
                // Failure here never fails the minutes themselves.
                if (transcript.length > 3_000 && segments.size >= 8) {
                    try {
                        val timestamped = segments.joinToString("\n") { seg ->
                            val speakerPrefix = seg.speaker?.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
                            "[${seg.startMs}] $speakerPrefix${seg.text}"
                        }
                        val chapters = summarizer.generateChapters(timestamped).getOrThrow()
                        val snapped = chapters.mapNotNull { chapter ->
                            val nearest = segments.minByOrNull { kotlin.math.abs(it.startMs - chapter.startMs) }
                                ?: return@mapNotNull null
                            ChapterEntity(
                                meetingId = meetingId, seq = 0,
                                title = chapter.title, startMs = nearest.startMs,
                            )
                        }.distinctBy { it.startMs }.sortedBy { it.startMs }.take(20)
                        if (snapped.isNotEmpty()) {
                            withContext(Dispatchers.IO) {
                                dao.replaceChapters(meetingId, snapped.mapIndexed { idx, c -> c.copy(seq = idx) })
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        android.util.Log.w("FinalSummaryWorker", "Chapter generation failed (minutes kept)", t)
                    }
                }
                LastMeetingWidget.updateAll(applicationContext)
                Result.success()
            },
            onFailure = { error ->
                val shouldRetry = runAttemptCount < 3 && when (error) {
                    is LlmException -> error.isRetryable
                    is UnsupportedOperationException -> false
                    else -> true
                }
                if (shouldRetry) {
                    withContext(Dispatchers.IO) {
                        dao.getById(meetingId)?.let {
                            if (it.status != "SUMMARIZING") dao.update(it.copy(status = "SUMMARIZING"))
                        }
                    }
                    Result.retry()
                } else {
                    withContext(Dispatchers.IO) {
                        dao.getById(meetingId)?.let { dao.update(it.copy(status = "FAILED")) }
                    }
                    LastMeetingWidget.updateAll(applicationContext)
                    Result.failure()
                }
            },
        )
    }

    companion object {
        const val KEY_MEETING_ID = "meeting_id"
    }
}

fun enqueueFinalSummary(context: Context, meetingId: Long, requireNetwork: Boolean) {
    val constraints = Constraints.Builder()
        .apply { if (requireNetwork) setRequiredNetworkType(NetworkType.CONNECTED) }
        .build()
    val request = OneTimeWorkRequestBuilder<FinalSummaryWorker>()
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .setInputData(workDataOf(FinalSummaryWorker.KEY_MEETING_ID to meetingId))
        .build()
    WorkManager.getInstance(context)
        .enqueueUniqueWork("final-summary-$meetingId", ExistingWorkPolicy.REPLACE, request)
}
