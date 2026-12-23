package com.meetingnotes.app.llm

import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.SearchSource
import com.meetingnotes.app.util.HttpClients
import com.meetingnotes.app.util.UrlValidator
import com.meetingnotes.app.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Any OpenAI-compatible `/chat/completions` endpoint. Default base URL points at
 * OpenCode Go (`https://opencode.ai/zen/go/v1`); the user can point it anywhere.
 * The API key is read from encrypted storage at call time and never logged.
 */
class OpenCodeGoSummarizer(
    private val baseUrl: String,
    private val model: String,
    private val apiKeyProvider: () -> String,
    private val searchProvider: SearchProvider? = null,
    private val searchThrottle: SearchThrottle = SearchThrottle.shared,
    private val minutesTemplate: MinutesTemplate = MinutesTemplate.GENERAL,
    private val customPromptInstruction: String = "",
) : Summarizer {

    private val sessionId: String get() = SESSION_ID
    private val client: OkHttpClient get() = HttpClients.api

    private fun validatedBaseUrl(): String =
        UrlValidator.normalizeBaseUrl(baseUrl).getOrElse { err ->
            throw LlmException(
                statusCode = null,
                isRetryable = false,
                message = err.message ?: "Invalid base URL",
                cause = err,
            )
        }

    private fun requireKey(): String {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw LlmException(
                statusCode = null,
                isRetryable = false,
                message = "No API key set. Add your OpenCode Go key in Settings.",
            )
        }
        return apiKey
    }

    override suspend fun summarize(
        transcript: String,
        previousRollingMarkdown: String?,
        isFinal: Boolean,
    ): Result<MinutesData> = runCatchingCancellable {
        require(transcript.isNotBlank()) { "Transcript is empty." }
        withContext(Dispatchers.IO) {
            val apiKey = requireKey()
            val system = MinutesPrompt.systemFor(minutesTemplate, customPromptInstruction)
            val content = postChatMessages(
                apiKey, system,
                MinutesPrompt.userPrompt(transcript, previousRollingMarkdown, isFinal),
                useJsonMode = true,
            ) ?: postChatMessages(
                apiKey, system,
                MinutesPrompt.userPrompt(transcript, previousRollingMarkdown, isFinal),
                useJsonMode = false,
            ) ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
            MinutesData.fromModelText(content)
        }
    }

    override suspend fun participantTurn(
        recentTranscript: String,
        contextSummaryMarkdown: String?,
        previousEventBodies: List<String>,
        summonedQuestion: String?,
    ): Result<List<ParticipantContribution>> = runCatchingCancellable {
        require(recentTranscript.isNotBlank()) { "Transcript is empty." }
        withContext(Dispatchers.IO) {
            val apiKey = requireKey()
            val system = if (summonedQuestion != null) ParticipantPrompt.SUMMONED_SYSTEM
            else ParticipantPrompt.SYSTEM
            val user = if (summonedQuestion != null) {
                ParticipantPrompt.summonUserPrompt(
                    summonedQuestion, recentTranscript, contextSummaryMarkdown, previousEventBodies,
                )
            } else {
                ParticipantPrompt.userPrompt(
                    recentTranscript, contextSummaryMarkdown, previousEventBodies,
                )
            }
            if (summonedQuestion != null) {
                // Summoned: search the user's question first, answer grounded.
                val web = webContextSection(summonedQuestion, recentTranscript)
                val promptText = user + (web?.section ?: "")
                val content = postChatMessages(apiKey, system, promptText, useJsonMode = true)
                    ?: postChatMessages(apiKey, system, promptText, useJsonMode = false)
                    ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
                val contributions = ParticipantContribution.listFromModelText(content)
                return@withContext if (web == null) contributions
                else contributions.map { c ->
                    if (c.kind == "QUESTION") {
                        c.copy(searchQuery = web.query, searchSources = web.sources)
                    } else c
                }
            }

            // Normal turn. Phase 1: the model may propose a search_query for a
            // factual claim it is unsure about (no more "?" needed).
            val content1 = postChatMessages(apiKey, system, user, useJsonMode = true)
                ?: postChatMessages(apiKey, system, user, useJsonMode = false)
                ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
            val contributions1 = ParticipantContribution.listFromModelText(content1)
            val modelQuery = contributions1.firstOrNull { !it.searchQuery.isNullOrBlank() }?.searchQuery
            val fallbackQuery = if (modelQuery == null && searchThrottle.canRunFallback()) {
                lastQuestion(recentTranscript)
            } else null
            val query = modelQuery ?: fallbackQuery

            if (query.isNullOrBlank()) return@withContext contributions1
            val provider = searchProvider ?: return@withContext contributions1
            val results = runCatchingCancellable { provider.search(query) }.getOrNull()?.getOrNull()
                ?.takeIf { it.isNotEmpty() } ?: return@withContext contributions1
            if (fallbackQuery != null) searchThrottle.markFallback()
            val sources = results.map { SearchSource(it.title, it.url, it.snippet) }
            val webSection = "\n\nWeb search results for \"$query\" (ground factual claims in these and cite [1], [2]...):\n" +
                results.mapIndexed { i, r -> "${i + 1}. ${r.title} \u2014 ${r.snippet} (${r.url})" }.joinToString("\n")

            if (contributions1.none { it.kind == "QUESTION" }) {
                // No question to ground: attach the query/sources to the first event
                // so the user can see the lookup happened, without an extra model call.
                return@withContext if (contributions1.isEmpty()) contributions1
                else contributions1.mapIndexed { i, c ->
                    if (i == 0) c.copy(searchQuery = query, searchSources = sources) else c
                }
            }

            // Phase 2: re-run with the web results so answers are grounded.
            val content2 = postChatMessages(apiKey, system, user + webSection, useJsonMode = true)
                ?: postChatMessages(apiKey, system, user + webSection, useJsonMode = false)
            val grounded = content2?.let {
                runCatching { ParticipantContribution.listFromModelText(it) }.getOrNull()
            }
            val finalEvents = grounded ?: contributions1
            finalEvents.map { c ->
                if (c.kind == "QUESTION") {
                    c.copy(searchQuery = query, searchSources = sources)
                } else c
            }
        }
    }

    /**
     * Web grounding for participant turns: search the summoned/asked question,
     * format cited snippets. Returns the (query, section) pair so the query can be
     * shown next to the grounded answer in the UI; null when no search ran.
     */
    private data class WebGrounding(
        val query: String,
        val section: String,
        val sources: List<SearchSource>,
    )

    private suspend fun webContextSection(summonedQuestion: String?, recentTranscript: String): WebGrounding? {
        val provider = searchProvider ?: return null
        val query = summonedQuestion?.trim()?.takeIf { it.isNotBlank() }
            ?: lastQuestion(recentTranscript)
            ?: return null
        val results = runCatchingCancellable { provider.search(query) }.getOrNull()
            ?.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val section = "\n\nWeb search results for \"$query\" (ground factual claims in these and cite [1], [2]...):\n" +
            results.mapIndexed { i, r -> "${i + 1}. ${r.title} \u2014 ${r.snippet} (${r.url})" }
                .joinToString("\n")
        val sources = results.map { SearchSource(it.title, it.url, it.snippet) }
        return WebGrounding(query, section, sources)
    }

    override suspend fun detectTemplate(transcript: String): Result<MinutesTemplate> =
        runCatchingCancellable {
            require(transcript.isNotBlank()) { "Transcript is empty." }
            withContext(Dispatchers.IO) {
                val apiKey = requireKey()
                // Classify from the opening and closing stretches: meetings usually
                // reveal their type early, and wrap up with commitments at the end.
                val excerpt = if (transcript.length <= 7_000) transcript
                else transcript.take(3_500) + "\n[...middle omitted...]\n" + transcript.takeLast(3_500)
                val content = postChatMessages(
                    apiKey,
                    "You classify meeting transcripts by type. Reply with ONLY one of these exact labels: " +
                        "General, Standup, 1:1, Decision log, Interview, Sales call. No other text.",
                    "Classify this meeting transcript:\n$excerpt",
                    useJsonMode = false,
                ) ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
                TemplateClassifier.parse(content)
            }
        }

    /** Last interrogative sentence in the recent transcript, if any (for normal participant turns). */
    private fun lastQuestion(recentTranscript: String): String? {
        val qIndex = recentTranscript.lastIndexOf('?')
        if (qIndex < 0) return null
        val start = maxOf(
            recentTranscript.lastIndexOf('.', qIndex - 1),
            recentTranscript.lastIndexOf('\n', qIndex - 1),
        ) + 1
        return recentTranscript.substring(start, qIndex + 1).trim().take(180).takeIf { it.length >= 8 }
    }

    /** One chat completion. Returns null on HTTP 400 in JSON mode so callers can retry without `response_format`. */
    private suspend fun postChatMessages(
        apiKey: String,
        system: String,
        user: String,
        useJsonMode: Boolean,
    ): String? {
        val base = validatedBaseUrl()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.2)
            if (useJsonMode) put("response_format", JSONObject().put("type", "json_object"))
        }.toString()

        val request = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("User-Agent", "MeetingNotes/1.0 (Android)")
            .header("x-opencode-session", sessionId)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            LlmException(
                                statusCode = null,
                                isRetryable = !call.isCanceled(),
                                message = e.message ?: "Network error",
                                cause = e,
                            )
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val text = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                if (resp.code == 400 && useJsonMode) {
                                    // Only retry without JSON mode for a response_format rejection,
                                    // not for e.g. context-length 400s (retrying those just repeats the failure).
                                    val lower = text.lowercase()
                                    if (lower.contains("response_format") || lower.contains("json_object") || lower.contains("json mode")) {
                                        if (cont.isActive) cont.resume(null)
                                        return
                                    }
                                }
                                val detail = runCatching {
                                    JSONObject(text).optJSONObject("error")?.optString("message")
                                }.getOrNull().orEmpty()
                                val retryable = isRetryableStatus(resp.code)
                                val msg = "HTTP ${resp.code}${if (detail.isNotEmpty()) ": $detail" else ""}"
                                if (cont.isActive) {
                                    cont.resumeWithException(LlmException(resp.code, retryable, msg))
                                }
                                return
                            }
                            val choices = JSONObject(text).optJSONArray("choices")
                            val content = choices?.optJSONObject(0)
                                ?.optJSONObject("message")?.optString("content")
                                ?.takeIf { it.isNotBlank() }
                            if (cont.isActive) cont.resume(content)
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                if (t is LlmException) t
                                else LlmException(null, isRetryable = false, message = t.message ?: "Invalid model response", cause = t)
                            )
                        }
                    }
                }
            })
        }
    }

    override suspend fun generateChapters(timestampedTranscript: String): Result<List<Chapter>> =
        runCatchingCancellable {
            require(timestampedTranscript.isNotBlank()) { "Transcript is empty." }
            withContext(Dispatchers.IO) {
                val apiKey = requireKey()
                val content = postChatMessages(apiKey, ChapterPrompt.SYSTEM, ChapterPrompt.userPrompt(timestampedTranscript), useJsonMode = true)
                    ?: postChatMessages(apiKey, ChapterPrompt.SYSTEM, ChapterPrompt.userPrompt(timestampedTranscript), useJsonMode = false)
                    ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
                val jsonText = MinutesData.extractJsonObject(content)
                    ?: throw IllegalArgumentException("Model did not return JSON chapters")
                val arr = JSONObject(jsonText).optJSONArray("chapters") ?: return@withContext emptyList()
                val out = mutableListOf<Chapter>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim().take(80)
                    val startMs = when {
                        obj.has("startMs") -> obj.optLong("startMs", -1L)
                        obj.has("start_ms") -> obj.optLong("start_ms", -1L)
                        else -> -1L
                    }
                    if (title.isNotEmpty() && startMs >= 0L) out += Chapter(title, startMs)
                }
                out
            }
        }

    override suspend fun askAboutMeeting(
        question: String,
        excerpts: String,
        history: String?,
        global: Boolean,
    ): Result<String> =
        runCatchingCancellable {
            require(question.isNotBlank()) { "Question is empty." }
            withContext(Dispatchers.IO) {
                val apiKey = requireKey()
                val user = AskPrompt.userPrompt(question, excerpts, history)
                val system = if (global) AskPrompt.GLOBAL_SYSTEM else AskPrompt.SYSTEM
                val content = postChatMessages(apiKey, system, user, useJsonMode = true)
                    ?: postChatMessages(apiKey, system, user, useJsonMode = false)
                    ?: throw LlmException(null, isRetryable = true, message = "Empty response from model endpoint")
                val jsonText = MinutesData.extractJsonObject(content)
                val answer = if (jsonText != null) {
                    JSONObject(jsonText).optString("answer").trim()
                } else {
                    content.trim().removePrefix("```").removeSuffix("```").trim()
                }
                answer.takeIf { it.isNotBlank() } ?: error("Empty answer from model")
            }
        }

    override suspend fun testConnection(): Result<String> = runCatchingCancellable {
        val base = validatedBaseUrl()
        withContext(Dispatchers.IO) {
            val apiKey = requireKey()
            val request = Request.Builder()
                .url("$base/models")
                .header("Authorization", "Bearer $apiKey")
                .header("User-Agent", "MeetingNotes/1.0 (Android)")
                .get()
                .build()

            suspendCancellableCoroutine { cont ->
                val call = client.newCall(request)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                LlmException(null, isRetryable = !call.isCanceled(), e.message ?: "Network error", e)
                            )
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use { resp ->
                                val text = resp.body?.string().orEmpty()
                                if (!resp.isSuccessful) {
                                    val detail = runCatching {
                                        JSONObject(text).optJSONObject("error")?.optString("message")
                                            ?.let { ": $it" }.orEmpty()
                                    }.getOrDefault("")
                                    if (cont.isActive) {
                                        cont.resumeWithException(
                                            LlmException(resp.code, isRetryableStatus(resp.code), "HTTP ${resp.code}$detail")
                                        )
                                    }
                                    return
                                }
                                val count = runCatching { JSONObject(text).optJSONArray("data")?.length() }.getOrNull()
                                val msg = if (count != null) "Connected \u00b7 $count models available" else "Connected"
                                if (cont.isActive) cont.resume(msg)
                            }
                        } catch (t: Throwable) {
                            if (cont.isActive) {
                                cont.resumeWithException(
                                    LlmException(null, isRetryable = false, t.message ?: "Connection error", t)
                                )
                            }
                        }
                    }
                })
            }
        }
    }

    private companion object {
        val SESSION_ID: String = UUID.randomUUID().toString()

        fun isRetryableStatus(code: Int): Boolean =
            code == 408 || code == 429 || code >= 500
    }
}

/**
 * Fully-offline local LLM (LiteRT-LM) behind the same interface.
 * Engine lands when a model file is bundled/downloaded; until then it fails
 * with an actionable message instead of silently producing nothing.
 * [participantTurn] inherits the interface default (unsupported).
 */
class LocalLiteRtSummarizer : Summarizer {
    private val notReady = IllegalStateException(
        "On-device LLM is not set up on this build yet. " +
            "Switch provider to OpenCode Go in Settings for cloud minutes, or wait for the local-model update."
    )

    override suspend fun summarize(
        transcript: String,
        previousRollingMarkdown: String?,
        isFinal: Boolean,
    ): Result<MinutesData> = Result.failure(notReady)

    override suspend fun testConnection(): Result<String> = Result.failure(notReady)
}
