package com.meetingnotes.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.data.ActionItemEntity
import com.meetingnotes.app.data.ActionItemRow
import com.meetingnotes.app.data.AppFontFamily
import com.meetingnotes.app.data.ChapterEntity
import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.data.FontScale
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.MeetingPointEntity
import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.ParticipantEventEntity
import com.meetingnotes.app.data.SegmentEntity
import com.meetingnotes.app.data.SegmentSearchHit
import com.meetingnotes.app.data.SettingsSnapshot
import com.meetingnotes.app.data.SummaryEntity
import com.meetingnotes.app.data.ThemeMode
import com.meetingnotes.app.service.RecordingService
import com.meetingnotes.app.service.RecordingState
import com.meetingnotes.app.service.RecordingUiState
import com.meetingnotes.app.stt.SttModel
import com.meetingnotes.app.widget.LastMeetingWidget
import com.meetingnotes.app.worker.DiarisationWorker
import com.meetingnotes.app.worker.buildSummarizer
import com.meetingnotes.app.worker.enqueueFinalSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DownloadTarget { STT, DIARISATION, LANGUAGE_ID }

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MeetingNotesApp
    private val dao = app.database.meetingDao()
    private val workManager = WorkManager.getInstance(app)

    private val _meetingsLoaded = MutableStateFlow(false)
    val meetingsLoaded: StateFlow<Boolean> = _meetingsLoaded.asStateFlow()

    val meetings: StateFlow<List<MeetingEntity>> = dao.observeAll()
        .map { list ->
            _meetingsLoaded.value = true
            list
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recordingState: StateFlow<RecordingUiState> = RecordingState.flow
    val recordingLevel: StateFlow<Float> = RecordingState.levelFlow
    val recordingElapsedMs: StateFlow<Long> = RecordingState.elapsedFlow

    val settings: StateFlow<SettingsSnapshot> = app.settings.flow
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsSnapshot())

    private val _apiKeyState = MutableStateFlow("")
    val apiKeyState: StateFlow<String> = _apiKeyState.asStateFlow()

    private val _apiKeyEncrypted = MutableStateFlow(true)
    val apiKeyEncrypted: StateFlow<Boolean> = _apiKeyEncrypted.asStateFlow()
    private val apiKeyMutex = Mutex()
    private val diarisationJobs = ConcurrentHashMap<Long, Job>()

    // Full-text segment search (debounced by the UI query setter below).
    val searchHits = MutableStateFlow<List<SegmentSearchHit>>(emptyList())
    private var searchJob: Job? = null

    // Hoisted Ask AI state (survives tab switches and navigation).
    private val _meetingAskHistory =
        MutableStateFlow<Map<Long, List<Triple<String, String, List<SegmentEntity>>>>>(emptyMap())
    val meetingAskHistory: StateFlow<Map<Long, List<Triple<String, String, List<SegmentEntity>>>>> =
        _meetingAskHistory.asStateFlow()

    private val _meetingAsking = MutableStateFlow<Set<Long>>(emptySet())
    val meetingAsking: StateFlow<Set<Long>> = _meetingAsking.asStateFlow()

    private val _globalAskHistory =
        MutableStateFlow<List<Triple<String, String, List<SegmentSearchHit>>>>(emptyList())
    val globalAskHistory: StateFlow<List<Triple<String, String, List<SegmentSearchHit>>>> =
        _globalAskHistory.asStateFlow()

    private val _globalAsking = MutableStateFlow(false)
    val globalAsking: StateFlow<Boolean> = _globalAsking.asStateFlow()

    val modelStates = MutableStateFlow(SttModel.entries.associateWith { false })
    val diarisationReady = MutableStateFlow(false)
    val diarisationCorrupt = MutableStateFlow(false)
    val languageIdReady = MutableStateFlow(false)
    val languageIdCorrupt = MutableStateFlow(false)

    val downloadProgress = MutableStateFlow<Float?>(null)
    val downloadLabel = MutableStateFlow<String?>(null)
    private val _downloadTarget = MutableStateFlow<DownloadTarget?>(null)
    val downloadTarget: StateFlow<DownloadTarget?> = _downloadTarget.asStateFlow()
    private var downloadJob: Job? = null
    private var downloadToken: Any? = null

    val testResult = MutableStateFlow<String?>(null)
    val testRunning = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    val diarisingMeetingIds: StateFlow<Set<Long>> = workManager
        .getWorkInfosByTagFlow(DiarisationWorker.WORK_TAG)
        .map { infos ->
            infos.filter { !it.state.isFinished }
                .mapNotNull { info ->
                    info.tags.firstOrNull { it.startsWith(DiarisationWorker.MEETING_TAG_PREFIX) }
                        ?.removePrefix(DiarisationWorker.MEETING_TAG_PREFIX)
                        ?.toLongOrNull()
                }
                .toSet()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            apiKeyMutex.withLock {
                _apiKeyState.value = app.apiKeyStore.get()
                _apiKeyEncrypted.value = app.apiKeyStore.isEncrypted()
            }
            refreshModelStatesNow()
            refreshDiarisationStatesNow()
            refreshLanguageIdStatesNow()
        }
    }

    fun observeMeeting(id: Long): Flow<MeetingEntity?> = dao.observeById(id)
    fun observeSegments(id: Long): Flow<List<SegmentEntity>> = dao.observeSegments(id)
    fun observeSummaries(id: Long): Flow<List<SummaryEntity>> = dao.observeSummaries(id)
    fun observeParticipantEvents(id: Long): Flow<List<ParticipantEventEntity>> = dao.observeParticipantEvents(id)
    fun observeChapters(id: Long): Flow<List<ChapterEntity>> = dao.observeChapters(id)
    fun observePoints(id: Long): Flow<List<MeetingPointEntity>> = dao.observePoints(id)

    fun onSearchQuery(query: String) {
        searchJob?.cancel()
        // Never leave hits from the previous query visible under the new text.
        searchHits.value = emptyList()
        if (query.isBlank()) return
        val trimmed = query.trim()
        searchJob = viewModelScope.launch {
            delay(300)
            searchHits.value = withContext(Dispatchers.IO) {
                runCatching { dao.searchSegments(escapeLike(trimmed)) }.getOrDefault(emptyList())
            }
        }
    }

    /**
     * One meeting-scoped Ask-AI exchange. Appends the resulting Q&A pair to
     * [meetingAskHistory] AND invokes [onDone] on Main for caller compatibility.
     */
    fun askAboutMeeting(
        meetingId: Long,
        question: String,
        history: String? = null,
        onDone: (Result<Pair<String, List<SegmentEntity>>>) -> Unit = {},
    ) {
        val q = question.trim()
        if (q.isEmpty() || meetingId in _meetingAsking.value) return
        val existing = _meetingAskHistory.value[meetingId].orEmpty()
        val effectiveHistory = history ?: existing.takeLast(4)
            .joinToString("\n") { (pq, pa, _) -> "Q: $pq\nA: $pa" }
            .takeIf { it.isNotBlank() }

        _meetingAsking.update { it + meetingId }
        viewModelScope.launch {
            val result: Result<Pair<String, List<SegmentEntity>>> = try {
                val segments = withContext(Dispatchers.IO) { dao.getSegments(meetingId) }
                val (sources, excerpts) = withContext(Dispatchers.Default) {
                    val src = retrieveSources(segments, q)
                    val exc = src.joinToString("\n") { "[${Format.clock(it.startMs)}] ${it.text}" }
                    src to exc
                }
                val snap = app.settings.snapshot()
                val summarizer = buildSummarizer(app, snap.provider, snap.baseUrl, snap.model, snap.webSearchEnabled)
                summarizer.askAboutMeeting(q, excerpts.take(14_000), effectiveHistory)
                    .map { it to sources }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                _meetingAsking.update { it - meetingId }
            }

            result.fold(
                onSuccess = { (answer, sources) ->
                    _meetingAskHistory.update { current ->
                        val updated = current[meetingId].orEmpty() + Triple(q, answer, sources)
                        current + (meetingId to updated)
                    }
                },
                onFailure = { error ->
                    _meetingAskHistory.update { current ->
                        val updated = current[meetingId].orEmpty() +
                            Triple(q, "Could not answer: ${error.message}", emptyList())
                        current + (meetingId to updated)
                    }
                },
            )
            onDone(result)
        }
    }

    private fun questionKeywords(question: String): Set<String> {
        return KEYWORD_REGEX.findAll(question.lowercase())
            .map { it.value.trim('\'') }.filter { it.length >= 4 && it !in ASK_STOPWORDS }.toSet()
    }

    /** Escapes LIKE wildcards for ESCAPE '!' (backslash escaping broke in the SQL literal). */
    private fun escapeLike(raw: String): String = raw
        .replace("!", "!!").replace("%", "!%").replace("_", "!_")

    /**
     * Cross-meeting Ask: keyword retrieval across all transcripts, then a grounded answer.
     * Appends the resulting Q&A pair to [globalAskHistory] AND invokes [onDone].
     */
    fun askAcrossMeetings(
        question: String,
        history: String? = null,
        onDone: (Result<Pair<String, List<SegmentSearchHit>>>) -> Unit = {},
    ) {
        val q = question.trim()
        if (q.isEmpty() || _globalAsking.value) return
        val effectiveHistory = history ?: _globalAskHistory.value.takeLast(4)
            .joinToString("\n") { (pq, pa, _) -> "Q: $pq\nA: $pa" }
            .takeIf { it.isNotBlank() }

        _globalAsking.value = true
        viewModelScope.launch {
            val result: Result<Pair<String, List<SegmentSearchHit>>> = try {
                val keywords = withContext(Dispatchers.Default) {
                    questionKeywords(q).take(6)
                }
                val hitsByKeyword = withContext(Dispatchers.IO) {
                    keywords.map { kw -> kw to dao.searchSegments(escapeLike(kw)) }
                }
                val (sources, excerpts) = withContext(Dispatchers.Default) {
                    val scored = mutableMapOf<Long, Pair<SegmentSearchHit, Int>>()
                    for ((kw, hits) in hitsByKeyword) {
                        for (hit in hits) {
                            val occurrences = hit.text.lowercase().split(kw).size - 1
                            val current = scored[hit.segmentId]
                            scored[hit.segmentId] =
                                hit to ((current?.second ?: 0) + occurrences.coerceAtLeast(1))
                        }
                    }
                    val src = scored.values
                        .sortedByDescending { it.second }.take(12).map { it.first }
                        .sortedWith(
                            compareByDescending<SegmentSearchHit> { it.meetingCreatedAt }
                                .thenBy { it.startMs }
                        )
                    val exc = src.joinToString("\n") { hit ->
                        val label = hit.meetingTitle ?: hit.meetingAiTitle
                            ?: Format.dateTime(hit.meetingCreatedAt)
                        "[$label \u00b7 ${Format.clock(hit.startMs)}] ${hit.text}"
                    }
                    src to exc
                }
                if (sources.isEmpty()) {
                    Result.success(
                        "I couldn't find anything about that in your meetings' transcripts yet. " +
                            "Try different keywords, or record a meeting on the topic first." to emptyList()
                    )
                } else {
                    val snap = app.settings.snapshot()
                    val summarizer = buildSummarizer(app, snap.provider, snap.baseUrl, snap.model, snap.webSearchEnabled)
                    summarizer.askAboutMeeting(q, excerpts.take(14_000), effectiveHistory, global = true)
                        .map { it to sources }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                _globalAsking.value = false
            }

            result.fold(
                onSuccess = { (answer, sources) ->
                    _globalAskHistory.update { it + Triple(q, answer, sources) }
                },
                onFailure = { error ->
                    _globalAskHistory.update {
                        it + Triple(q, "Could not answer: ${error.message}", emptyList())
                    }
                },
            )
            onDone(result)
        }
    }

    private fun retrieveSources(segments: List<SegmentEntity>, question: String): List<SegmentEntity> {
        if (segments.isEmpty()) return emptyList()
        val keywords = questionKeywords(question)
        if (keywords.isEmpty()) return segments.take(40)
        val scored = segments.mapNotNull { seg ->
            val lower = seg.text.lowercase()
            val score = keywords.sumOf { kw -> lower.split(kw).size - 1 }
            if (score > 0) seg to score else null
        }
        if (scored.isEmpty()) return segments.take(40)
        return scored.sortedByDescending { it.second }.take(12).map { it.first }.sortedBy { it.seq }
    }

    val actionItems: StateFlow<List<ActionItemRow>> =
        dao.observeActionItemsWithMeeting()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setActionItemDone(row: ActionItemRow, done: Boolean) {
        viewModelScope.launch {
            dao.updateActionItem(
                ActionItemEntity(
                    id = row.id, meetingId = row.meetingId, seq = row.seq, task = row.task,
                    owner = row.owner, due = row.due, done = done, createdAt = row.createdAt,
                )
            )
        }
    }

    fun downloaded(model: SttModel): Boolean = modelStates.value[model] ?: false

    private fun refreshModelStatesNow() {
        modelStates.value = SttModel.entries.associateWith { app.modelManager.isDownloaded(it) }
    }

    private fun refreshDiarisationStatesNow() {
        diarisationReady.value = app.diarisationModels.isReady()
        diarisationCorrupt.value = app.diarisationModels.isCorrupt()
    }

    private fun refreshLanguageIdStatesNow() {
        languageIdReady.value = app.languageIdModels.isReady()
        languageIdCorrupt.value = app.languageIdModels.isCorrupt()
    }

    fun setSttModel(model: SttModel) {
        viewModelScope.launch { app.settings.setSttModel(model) }
    }

    fun setAutoSelectModel(enabled: Boolean) {
        viewModelScope.launch { app.settings.setAutoSelectModel(enabled) }
    }

    fun clearMessage() {
        message.value = null
    }

    fun clearRecordingError() {
        RecordingState.flow.update { it.copy(error = null, statusMessage = null) }
    }

    fun startRecording() = RecordingService.start(app)

    fun stopRecording() = RecordingService.stop(app)

    fun pauseRecording() = RecordingService.pause(app)

    fun resumeRecording() = RecordingService.resume(app)

    fun regenerateMinutes(meeting: MeetingEntity) {
        if (RecordingState.flow.value.meetingId == meeting.id || meeting.status == "RECORDING") return
        viewModelScope.launch {
            dao.update(meeting.copy(status = "SUMMARIZING"))
            val snap = app.settings.snapshot()
            enqueueFinalSummary(
                app, meeting.id,
                requireNetwork = snap.provider == LlmProvider.OPENCODE_GO,
            )
        }
    }

    /** Regenerate minutes with a user-chosen template (AUTO clears the per-meeting
     *  choice so the worker re-detects the type from the transcript). */
    fun regenerateWithTemplate(meeting: MeetingEntity, template: MinutesTemplate) {
        if (RecordingState.flow.value.meetingId == meeting.id || meeting.status == "RECORDING") return
        viewModelScope.launch {
            dao.update(
                meeting.copy(
                    status = "SUMMARIZING",
                    template = if (template == MinutesTemplate.AUTO) null else template.name,
                )
            )
            val snap = app.settings.snapshot()
            enqueueFinalSummary(
                app, meeting.id,
                requireNetwork = snap.provider == LlmProvider.OPENCODE_GO,
            )
        }
    }

    fun runDiarisation(meetingId: Long, onDone: ((Result<Int>) -> Unit)? = null) {
        val requestId = DiarisationWorker.enqueue(app, meetingId) ?: return
        if (onDone == null) return
        diarisationJobs.remove(meetingId)?.cancel()
        val job = viewModelScope.launch {
            var trackedId: UUID? = null
            val finishedInfo = workManager.getWorkInfosForUniqueWorkFlow(DiarisationWorker.workName(meetingId))
                .mapNotNull { infos ->
                    val current = infos.firstOrNull() ?: return@mapNotNull null
                    if (current.id == requestId) {
                        trackedId = requestId
                        current.takeIf { it.state.isFinished }
                    } else if (!current.state.isFinished) {
                        // ExistingWorkPolicy.KEEP kept an already-running work request with another ID.
                        trackedId = current.id
                        null
                    } else if (trackedId != null && current.id == trackedId) {
                        current
                    } else {
                        // Ignore stale finished WorkInfo from a prior run before enqueue commits.
                        null
                    }
                }
                .first()
            when (finishedInfo.state) {
                WorkInfo.State.SUCCEEDED -> {
                    val count = finishedInfo.outputData.getInt(DiarisationWorker.KEY_LABELED_COUNT, 0)
                    onDone(Result.success(count))
                }
                WorkInfo.State.FAILED -> {
                    val err = finishedInfo.outputData.getString(DiarisationWorker.KEY_ERROR)
                        ?: "Speaker identification failed"
                    onDone(Result.failure(IllegalStateException(err)))
                }
                WorkInfo.State.CANCELLED -> {
                    onDone(Result.failure(CancellationException("Speaker identification cancelled")))
                }
                else -> Unit
            }
        }
        diarisationJobs[meetingId] = job
        job.invokeOnCompletion {
            diarisationJobs.remove(meetingId, job)
        }
    }

    fun deleteMeeting(meeting: MeetingEntity) {
        if (RecordingState.flow.value.meetingId == meeting.id || meeting.status == "RECORDING") return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                meeting.audioPath?.let { runCatching { File(it).delete() } }
                val meetingsDir = File(app.filesDir, "meetings")
                if (meetingsDir.isDirectory) {
                    val prefix = "meeting-${meeting.id}."
                    meetingsDir.listFiles()?.forEach { file ->
                        if (file.name.startsWith(prefix)) {
                            runCatching { file.delete() }
                        }
                    }
                }
                dao.deleteById(meeting.id)
            }
            LastMeetingWidget.updateAll(app)
        }
    }

    fun renameMeeting(meetingId: Long, title: String) {
        viewModelScope.launch {
            dao.getById(meetingId)?.let { dao.update(it.copy(title = title.trim().ifBlank { null })) }
            LastMeetingWidget.updateAll(app)
        }
    }

    // ---- settings --------------------------------------------------------------

    fun saveApiKey(key: String) {
        val trimmed = key.trim()
        viewModelScope.launch {
            val encrypted = apiKeyMutex.withLock {
                withContext(Dispatchers.IO) {
                    app.apiKeyStore.set(trimmed)
                    _apiKeyState.value = app.apiKeyStore.get()
                    val enc = app.apiKeyStore.isEncrypted()
                    _apiKeyEncrypted.value = enc
                    enc
                }
            }
            message.value = when {
                trimmed.isBlank() -> "API key cleared"
                encrypted -> "API key saved securely on this device"
                else -> "API key saved on this device (keystore encryption unavailable)"
            }
        }
    }

    fun currentApiKey(): String = _apiKeyState.value

    fun saveBaseUrl(url: String) {
        viewModelScope.launch { app.settings.setBaseUrl(url) }
    }

    fun saveModel(model: String) {
        viewModelScope.launch { app.settings.setModel(model) }
    }

    fun setProvider(provider: LlmProvider) {
        viewModelScope.launch { app.settings.setProvider(provider) }
    }

    fun setEnginePref(pref: EnginePref) {
        viewModelScope.launch { app.settings.setEnginePref(pref) }
    }

    fun setParticipantEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settings.setParticipantEnabled(enabled) }
    }

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settings.setTtsEnabled(enabled) }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settings.setOverlayEnabled(enabled) }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settings.setWebSearchEnabled(enabled) }
    }

    fun setPlaybackCaptureEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settings.setPlaybackCaptureEnabled(enabled) }
    }

    fun setMinutesTemplate(template: MinutesTemplate) {
        viewModelScope.launch { app.settings.setMinutesTemplate(template) }
    }

    fun setCustomPromptInstruction(text: String) {
        viewModelScope.launch { app.settings.setCustomPromptInstruction(text) }
    }

    fun setSttLanguageTag(tag: String) {
        viewModelScope.launch { app.settings.setSttLanguageTag(tag) }
    }

    fun addBookmark() = RecordingService.bookmark(app)

    fun addPrePoint(text: String) {
        val clean = text.trim().take(200)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val current = app.settings.snapshot().preMeetingPoints
            app.settings.setPreMeetingPoints((current + clean).take(20))
        }
    }

    fun removePrePoint(index: Int) {
        viewModelScope.launch {
            val current = app.settings.snapshot().preMeetingPoints
            app.settings.setPreMeetingPoints(current.filterIndexed { i, _ -> i != index })
        }
    }

    fun restorePrePoint(point: String, index: Int) {
        val clean = point.trim().take(200)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val current = app.settings.snapshot().preMeetingPoints.toMutableList()
            val insertAt = index.coerceIn(0, current.size)
            current.add(insertAt, clean)
            app.settings.setPreMeetingPoints(current.take(20))
        }
    }

    fun modelCorrupt(model: SttModel): Boolean = app.modelManager.isCorrupt(model)

    /** Wipe a corrupt/partial model and download it fresh. */
    fun repairModel(model: SttModel) {
        if (downloadProgress.value != null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.modelManager.deleteAll(model)
                refreshModelStatesNow()
            }
            downloadModel(model)
        }
    }

    /** Wipe corrupt/partial diarisation models and download them fresh. */
    fun repairDiarisation() {
        if (downloadProgress.value != null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.diarisationModels.deleteAll()
                refreshDiarisationStatesNow()
            }
            downloadDiarisation()
        }
    }

    /** Wipe corrupt/partial language-detector files and download them fresh. */
    fun repairLanguageId() {
        if (downloadProgress.value != null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.languageIdModels.deleteAll()
                refreshLanguageIdStatesNow()
            }
            downloadLanguageId()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { app.settings.setThemeMode(mode) }
    }

    fun setFontScale(scale: FontScale) {
        viewModelScope.launch { app.settings.setFontScale(scale) }
    }

    fun setFontFamily(family: AppFontFamily) {
        viewModelScope.launch { app.settings.setFontFamily(family) }
    }

    fun testConnection() {
        if (testRunning.value) return
        viewModelScope.launch { testConnectionNow() }
    }

    fun clearTestResult() {
        if (!testRunning.value) testResult.value = null
    }

    /** Save endpoint/model (and optional API key) first, then test — so Test never reads stale values. */
    fun saveEndpointAndTest(baseUrl: String, model: String, apiKey: String? = null) {
        if (testRunning.value) return
        viewModelScope.launch {
            if (apiKey != null) {
                val trimmed = apiKey.trim()
                apiKeyMutex.withLock {
                    withContext(Dispatchers.IO) {
                        app.apiKeyStore.set(trimmed)
                        _apiKeyState.value = app.apiKeyStore.get()
                        _apiKeyEncrypted.value = app.apiKeyStore.isEncrypted()
                    }
                }
            } else {
                // Ensure any concurrent saveApiKey() write finishes before reading apiKeyStore.
                apiKeyMutex.withLock { }
            }
            app.settings.setBaseUrl(baseUrl)
            app.settings.setModel(model)
            testConnectionNow()
        }
    }

    private suspend fun testConnectionNow() {
        if (testRunning.value) return
        testRunning.value = true
        testResult.value = "Connecting…"
        try {
            val snap = app.settings.snapshot()
            val summarizer = buildSummarizer(
                app = app,
                provider = snap.provider,
                baseUrl = snap.baseUrl,
                model = snap.model,
                webSearchEnabled = snap.webSearchEnabled,
                minutesTemplate = snap.minutesTemplate,
                customPromptInstruction = snap.customPromptInstruction,
            )
            testResult.value = summarizer.testConnection().fold(
                onSuccess = { it },
                onFailure = { "Failed: ${it.message}" },
            )
        } finally {
            testRunning.value = false
        }
    }

    // ---- model download ---------------------------------------------------------

    fun cancelDownload() {
        val job = downloadJob ?: return
        downloadJob = null
        downloadToken = null
        job.cancel()
        downloadProgress.value = null
        downloadLabel.value = null
        _downloadTarget.value = null
        message.value = "Download cancelled"
        viewModelScope.launch(Dispatchers.IO) {
            refreshModelStatesNow()
            refreshDiarisationStatesNow()
            refreshLanguageIdStatesNow()
        }
    }

    private fun startDownload(
        target: DownloadTarget,
        onSuccessMessage: String,
        failurePrefix: String,
        refresh: suspend () -> Unit,
        block: suspend ((Float, String) -> Unit) -> Unit,
    ) {
        if (downloadProgress.value != null) return
        val token = Any()
        downloadToken = token
        _downloadTarget.value = target
        downloadProgress.value = 0f
        downloadLabel.value = null
        downloadJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                runCatching {
                    block { progress, file ->
                        if (downloadToken === token) {
                            downloadProgress.value = progress
                            downloadLabel.value = file
                        }
                    }
                }.fold(
                    onSuccess = {
                        refresh()
                        if (downloadToken === token) message.value = onSuccessMessage
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        refresh()
                        if (downloadToken === token) {
                            downloadLabel.value = null
                            message.value = "$failurePrefix: ${err.message}"
                        }
                    },
                )
            } finally {
                // A cancelled job's finally must never clobber a newer download.
                if (downloadToken === token) {
                    downloadProgress.value = null
                    downloadLabel.value = null
                    _downloadTarget.value = null
                    downloadJob = null
                    downloadToken = null
                }
            }
        }.also { it.start() }
    }

    fun downloadDiarisation() {
        startDownload(
            target = DownloadTarget.DIARISATION,
            onSuccessMessage = "Speaker identification ready — speakers are labeled after each recording",
            failurePrefix = "Speaker-identification download failed",
            refresh = { withContext(Dispatchers.IO) { refreshDiarisationStatesNow() } },
        ) { onProgress ->
            app.diarisationModels.download(onProgress)
        }
    }

    fun downloadLanguageId() {
        startDownload(
            target = DownloadTarget.LANGUAGE_ID,
            onSuccessMessage = "Language detector ready — auto-pick can now choose the model from speech",
            failurePrefix = "Language-detector download failed",
            refresh = { withContext(Dispatchers.IO) { refreshLanguageIdStatesNow() } },
        ) { onProgress ->
            app.languageIdModels.download(onProgress)
        }
    }

    fun downloadModel(model: SttModel = SttModel.ZIPFORMER) {
        startDownload(
            target = DownloadTarget.STT,
            onSuccessMessage = "${model.label} downloaded — next recording uses Sherpa-onnx",
            failurePrefix = "Model download failed",
            refresh = { withContext(Dispatchers.IO) { refreshModelStatesNow() } },
        ) { onProgress ->
            app.modelManager.download(model, onProgress)
        }
    }

    private companion object {
        val KEYWORD_REGEX = Regex("[a-z0-9']+")
        val ASK_STOPWORDS = setOf(
            "what", "when", "where", "who", "whom", "which", "were", "was", "are", "the", "and",
            "from", "last", "week", "this", "that", "with", "about", "did", "does", "have", "has",
            "will", "would", "there", "their", "them", "then", "than", "into", "over", "under",
        )
    }
}
