package com.meetingnotes.app.llm

import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.SearchSource
import org.json.JSONArray
import org.json.JSONObject

class LlmException(
    val statusCode: Int?,
    val isRetryable: Boolean,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

data class ActionItem(
    val task: String,
    val owner: String? = null,
    val due: String? = null,
)

data class MinutesData(
    /** Short AI-generated meeting title (≤8 words), when the model returned one. */
    val title: String? = null,
    val summary: List<String> = emptyList(),
    val decisions: List<String> = emptyList(),
    val actionItems: List<ActionItem> = emptyList(),
    val openQuestions: List<String> = emptyList(),
    val followUps: List<String> = emptyList(),
) {
    fun toMarkdown(): String {
        val sb = StringBuilder()
        sb.appendLine("## Summary")
        if (summary.isEmpty()) sb.appendLine("- (nothing captured yet)")
        else summary.forEach { sb.appendLine("- $it") }
        if (decisions.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Decisions")
            decisions.forEach { sb.appendLine("- $it") }
        }
        if (actionItems.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Action items")
            actionItems.forEach { item ->
                val detail = listOfNotNull(
                    item.owner?.takeIf { it.isNotBlank() }?.let { "owner: $it" },
                    item.due?.takeIf { it.isNotBlank() }?.let { "due: $it" },
                ).joinToString(", ")
                sb.appendLine(if (detail.isEmpty()) "- [ ] ${item.task}" else "- [ ] ${item.task} ($detail)")
            }
        }
        if (openQuestions.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Open questions")
            openQuestions.forEach { sb.appendLine("- $it") }
        }
        if (followUps.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Follow-ups")
            followUps.forEach { sb.appendLine("- $it") }
        }
        return sb.toString().trim()
    }

    fun toJson(): String {
        val root = JSONObject()
        title?.let { root.put("title", it) }
        root.put("summary", JSONArray(summary))
        root.put("decisions", JSONArray(decisions))
        root.put("action_items", JSONArray().apply {
            actionItems.forEach { item ->
                put(JSONObject().apply {
                    put("task", item.task)
                    item.owner?.let { put("owner", it) }
                    item.due?.let { put("due", it) }
                })
            }
        })
        root.put("open_questions", JSONArray(openQuestions))
        root.put("follow_ups", JSONArray(followUps))
        return root.toString(2)
    }

    companion object {
        /** Tolerant parse: strips code fences / surrounding prose, defaults missing fields to empty. */
        fun fromModelText(raw: String): MinutesData {
            val jsonText = extractJsonObject(raw)
                ?: throw IllegalArgumentException("Model did not return JSON minutes")
            val root = JSONObject(jsonText)
            fun strings(key: String): List<String> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }
            }
            val items = mutableListOf<ActionItem>()
            root.optJSONArray("action_items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    if (obj != null) {
                        val task = obj.optString("task").trim()
                        if (task.isNotEmpty()) {
                            items += ActionItem(
                                task = task,
                                owner = obj.optString("owner").trim().ifBlank { null },
                                due = obj.optString("due").trim().ifBlank { null },
                            )
                        }
                    } else {
                        arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { items += ActionItem(it) }
                    }
                }
            }
            return MinutesData(
                title = root.optString("title").trim().take(80).ifBlank { null },
                summary = strings("summary"),
                decisions = strings("decisions"),
                actionItems = items,
                openQuestions = strings("open_questions"),
                followUps = strings("follow_ups"),
            )
        }

        internal fun extractJsonObject(raw: String): String? {
            val cleaned = raw
                .replace(Regex("(?s)```(?:json)?\\s*(.*?)```")) { it.groupValues[1] }
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return cleaned.substring(start, end + 1)
        }
    }
}

/** One live contribution from the AI participant persona. */
data class ParticipantContribution(
    /** POINT, QUESTION, SUGGESTION, ACTION */
    val kind: String,
    val title: String? = null,
    val body: String,
    /** Answer for QUESTION events. */
    val answer: String? = null,
    /** Web query that grounded this contribution (display only, never spoken). */
    val searchQuery: String? = null,
    /** Persisted, clickable web sources backing the answer (empty when no search ran). */
    val searchSources: List<SearchSource> = emptyList(),
) {
    companion object {
        private val KINDS = setOf("POINT", "QUESTION", "SUGGESTION", "ACTION")

        fun listFromModelText(raw: String): List<ParticipantContribution> {
            val jsonText = MinutesData.extractJsonObject(raw)
                ?: throw IllegalArgumentException("Model did not return JSON contributions")
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("events") ?: return emptyList()
            val modelQuery = root.optString("search_query").trim().take(120).ifBlank { null }
            val out = mutableListOf<ParticipantContribution>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val body = obj.optString("body").trim()
                if (body.isEmpty()) continue
                val kind = obj.optString("kind").trim().uppercase().takeIf { it in KINDS } ?: "POINT"
                out += ParticipantContribution(
                    kind = kind,
                    title = obj.optString("title").trim().ifBlank { null },
                    body = body,
                    answer = obj.optString("answer").trim().ifBlank { null },
                )
            }
            // Attach the model-chosen search query to the first QUESTION event (or
            // the first event) so the caller can run the search and ground the answer.
            if (modelQuery != null && out.isNotEmpty()) {
                val idx = out.indexOfFirst { it.kind == "QUESTION" }.takeIf { it >= 0 } ?: 0
                out[idx] = out[idx].copy(searchQuery = modelQuery)
            }
            return out
        }
    }
}

/** One auto-generated chapter marker (title + offset into the recording). */
data class Chapter(val title: String, val startMs: Long)

object ChapterPrompt {
    const val SYSTEM =
        "You split a meeting transcript into chapters. Reply with ONLY one JSON object: " +
            "{\"chapters\":[{\"title\":string,\"startMs\":number}]}. " +
            "The transcript lines are prefixed with [startMs] timestamps; each chapter's startMs must be one of those timestamps where a new topic begins. " +
            "Use 3-10 chapters for a long meeting, fewer for short ones, in chronological order. Titles are short topic labels (2-6 words)."

    fun userPrompt(timestampedTranscript: String): String =
        "Transcript with [startMs] prefixes:\n" + timestampedTranscript.take(60_000)
}

object AskPrompt {
    const val GLOBAL_SYSTEM =
        "You answer questions across a user's meetings using ONLY the transcript excerpts provided. " +
            "Each excerpt is labelled [Meeting title \u00b7 mm:ss]. " +
            "Reply with ONLY one JSON object: {\"answer\":string}. " +
            "Cite sources inline like [Pricing review \u00b7 12:34] using the exact labels shown. " +
            "If the excerpts do not contain the answer, say so honestly instead of guessing. " +
            "Be concise and direct; speak in the language of the question; attribute points to their meeting when it matters."

    const val SYSTEM =
        "You answer questions about one meeting using ONLY the transcript excerpts provided. " +
            "Reply with ONLY one JSON object: {\"answer\":string}. " +
            "Cite sources inline like [12:34] using the timestamps shown on excerpts. " +
            "If the excerpts do not contain the answer, say so honestly instead of guessing. " +
            "Be concise and direct; speak in the language of the question."

    fun userPrompt(question: String, excerpts: String, history: String?): String {
        val hist = history?.takeIf { it.isNotBlank() }?.let { "Previous conversation:\n$it\n\n" } ?: ""
        return "${hist}Question: $question\n\nTranscript excerpts:\n$excerpts"
    }
}

interface Summarizer {
    suspend fun summarize(
        transcript: String,
        previousRollingMarkdown: String?,
        isFinal: Boolean,
    ): Result<MinutesData>

    suspend fun testConnection(): Result<String>

    /** Auto chapters from a timestamped transcript. Default: unsupported. */
    suspend fun generateChapters(timestampedTranscript: String): Result<List<Chapter>> =
        Result.failure(UnsupportedOperationException("Chapters are not available for this provider"))

    /**
     * Answer a question about one meeting from timestamped transcript excerpts.
     * Default: unsupported. Implementations must cite excerpt timestamps.
     */
    suspend fun askAboutMeeting(
        question: String,
        excerpts: String,
        history: String?,
        global: Boolean = false,
    ): Result<String> =
        Result.failure(UnsupportedOperationException("Ask AI is not available for this provider"))

    /**
     * One live-participant turn: given the recent conversation, rolling context
     * and what has already been contributed, return only NEW useful events.
     * Default (local stub): unsupported.
     */
    suspend fun participantTurn(
        recentTranscript: String,
        contextSummaryMarkdown: String?,
        previousEventBodies: List<String>,
        summonedQuestion: String? = null,
    ): Result<List<ParticipantContribution>> =
        Result.failure(UnsupportedOperationException("Live participant is not available for this provider"))

    /**
     * Classify a meeting transcript into a minutes template (auto-detect).
     * Default: unsupported (callers fall back to GENERAL).
     */
    suspend fun detectTemplate(transcript: String): Result<MinutesTemplate> =
        Result.failure(UnsupportedOperationException("Template detection is not available for this provider"))
}

/** Maps a free-form classifier reply to a concrete [MinutesTemplate] (never AUTO). Pure, unit-tested. */
object TemplateClassifier {
    fun parse(raw: String): MinutesTemplate {
        val t = raw.lowercase()
        return when {
            "interview" in t -> MinutesTemplate.INTERVIEW
            "sales" in t || "customer call" in t -> MinutesTemplate.SALES
            "decision" in t -> MinutesTemplate.DECISION_LOG
            "standup" in t || "stand-up" in t -> MinutesTemplate.STANDUP
            "1:1" in t || "one-on-one" in t || "one on one" in t -> MinutesTemplate.ONE_ON_ONE
            else -> MinutesTemplate.GENERAL
        }
    }
}

object MinutesPrompt {
    const val SYSTEM =
        "You write meeting minutes from a transcript. Reply with ONLY one JSON object, no markdown fences, no commentary. " +
            "Schema: {\"title\":string,\"summary\":[string],\"decisions\":[string],\"action_items\":[{\"task\":string,\"owner\":string,\"due\":string}],\"open_questions\":[string],\"follow_ups\":[string]}. " +
            "Rules: title is a short descriptive meeting title (at most 8 words, topic-focused, no clickbait). " +
            "Do not invent anything not in the transcript. Attribute a statement to a person only when the transcript names that person; otherwise omit owner. " +
            "Give owner/due only when the transcript states them. Write values in the language most of the transcript is in."

    fun systemFor(template: MinutesTemplate, customInstruction: String = ""): String {
        val parts = mutableListOf(SYSTEM)
        if (template != MinutesTemplate.GENERAL && template.instruction.isNotBlank()) {
            parts += "Template: ${template.instruction}"
        }
        val cleanCustom = customInstruction
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(500)
        if (cleanCustom.isNotEmpty()) {
            parts += "Custom instruction: $cleanCustom"
        }
        return parts.joinToString(" ")
    }

    fun userPrompt(transcript: String, previousRollingMarkdown: String?, isFinal: Boolean): String {
        val mode = if (isFinal) "Write the final minutes for this meeting." else "Write rolling minutes so far for a meeting still in progress."
        val previous = previousRollingMarkdown?.takeIf { it.isNotBlank() }
            ?.let { "\nPrevious rolling minutes (update them, do not repeat stale points):\n$it\n" } ?: ""
        return "$mode${previous}\nTranscript:\n$transcript"
    }
}

object ParticipantPrompt {
    const val SYSTEM =
        "You are Galadriel, a wise and attentive AI participant in a live meeting, listening to a transcript. " +
            "Reply with ONLY one JSON object, no markdown fences, no commentary. " +
            "Schema: {\"events\":[{\"kind\":\"POINT|QUESTION|SUGGESTION|ACTION\",\"title\":string,\"body\":string,\"answer\":string}],\"search_query\":string}. " +
            "Emit an event ONLY when it is genuinely new and useful right now: " +
            "POINT = a key point clarified, decided or worth remembering; " +
            "QUESTION = someone asked a question or raised a complex topic — put the question in body and a direct, concise answer (1-3 sentences) in answer, " +
            "starting with 'Not certain:' when you are unsure, never invent facts, names, dates or numbers; " +
            "SUGGESTION = a helpful next step, risk or missing consideration; " +
            "ACTION = a concrete task emerging (owner/due only if stated). " +
            "search_query: OPTIONAL — a short web search (3-8 words) for a specific factual claim, name, number or term from this turn that you are not certain about and that would change the answer. Omit it (or empty string) when nothing needs looking up. " +
            "Most turns the correct output is an empty events array — stay silent rather than repeating or narrating. " +
            "Never repeat anything listed under ALREADY CONTRIBUTED. Attribute statements to a person only when named in the transcript. " +
            "Write in the language most of the transcript is in. Keep each body under 40 words, each answer under 60 words. If web search results are included, ground factual claims in them and cite sources like [1] inside the answer."

    const val SUMMONED_SYSTEM =
        "You are Galadriel, a wise and attentive AI participant in a live meeting. The user just addressed you by name to ask for help, in the middle of a live conversation. " +
            "Reply with ONLY one JSON object: {\"events\":[{\"kind\":\"QUESTION\",\"title\":string,\"body\":string,\"answer\":string}]} with exactly one event. " +
            "Answer the user's addressed question DIRECTLY, as if speaking to the room: concise and speakable (aim under 45 words), confident but honest — " +
            "start with 'Not certain, but' when unsure and never invent facts, names, dates or numbers. Use the recent conversation for context. " +
            "body = the user's question paraphrased in one short line; title = a 2-5 word label for the topic; answer = your reply. " +
            "Write in the language the user used to address you. If web search results are included, ground factual claims in them and cite sources like [1] in the answer."

    fun summonUserPrompt(
        summonedQuestion: String,
        recentTranscript: String,
        contextSummaryMarkdown: String?,
        previousEventBodies: List<String>,
    ): String {
        val context = contextSummaryMarkdown?.takeIf { it.isNotBlank() }
            ?.let { "Earlier key points:\n$it\n\n" } ?: ""
        val previous = if (previousEventBodies.isEmpty()) ""
        else "ALREADY CONTRIBUTED (do not repeat unless answering the question needs it):\n" +
            previousEventBodies.takeLast(8).joinToString("\n") { "- $it" } + "\n\n"
        return "The user addressed you by name and asked:\n$summonedQuestion\n\n${context}${previous}Recent conversation:\n$recentTranscript"
    }

    fun userPrompt(
        recentTranscript: String,
        contextSummaryMarkdown: String?,
        previousEventBodies: List<String>,
    ): String {
        val context = contextSummaryMarkdown?.takeIf { it.isNotBlank() }
            ?.let { "Rolling summary so far:\n$it\n\n" } ?: ""
        val previous = if (previousEventBodies.isEmpty()) ""
        else "ALREADY CONTRIBUTED (do not repeat):\n" +
            previousEventBodies.takeLast(12).joinToString("\n") { "- $it" } + "\n\n"
        return "${context}${previous}Recent transcript:\n$recentTranscript"
    }
}
