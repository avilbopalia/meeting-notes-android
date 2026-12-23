package com.meetingnotes.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.SearchSource
import com.meetingnotes.app.data.SearchSourcesCodec
import com.meetingnotes.app.util.Exporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ACTION_META_REGEX = Regex("^(.*?)\\s*\\(((?:owner:|due:)[^)]*)\\)\\s*$")

private enum class DetailTab { TRANSCRIPT, MINUTES, PARTICIPANT, ASK, AUDIO }

private sealed interface MeetingLoadState {
    data object Loading : MeetingLoadState
    data object Missing : MeetingLoadState
    data class Found(val meeting: MeetingEntity) : MeetingLoadState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    viewModel: AppViewModel,
    meetingId: Long,
    jumpStartMs: Long = -1,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = MaterialTheme.colorScheme

    val meetingLoadFlow = remember(meetingId) {
        viewModel.observeMeeting(meetingId).map {
            if (it == null) MeetingLoadState.Missing else MeetingLoadState.Found(it)
        }
    }
    val meetingLoad by meetingLoadFlow.collectAsStateWithLifecycle(initialValue = MeetingLoadState.Loading)
    val segmentsFlow = remember(meetingId) { viewModel.observeSegments(meetingId) }
    val summariesFlow = remember(meetingId) { viewModel.observeSummaries(meetingId) }
    val participantEventsFlow = remember(meetingId) { viewModel.observeParticipantEvents(meetingId) }
    val chaptersFlow = remember(meetingId) { viewModel.observeChapters(meetingId) }
    val pointsFlow = remember(meetingId) { viewModel.observePoints(meetingId) }
    val segments by segmentsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val summaries by summariesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val participantEvents by participantEventsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val chapters by chaptersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val points by pointsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val diarisationReady by viewModel.diarisationReady.collectAsStateWithLifecycle()
    val diarisingMeetingIds by viewModel.diarisingMeetingIds.collectAsStateWithLifecycle()
    val diarising = meetingId in diarisingMeetingIds
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeyState by viewModel.apiKeyState.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(DetailTab.TRANSCRIPT) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val exportScope = rememberCoroutineScope()
    val transcriptListState = rememberLazyListState()
    var jumpIndex by remember { mutableIntStateOf(-1) }
    var jumpSignal by remember { mutableIntStateOf(0) }
    var initialJumpApplied by rememberSaveable(meetingId, jumpStartMs) { mutableStateOf(false) }

    LaunchedEffect(jumpSignal) {
        if (jumpSignal > 0 && jumpIndex >= 0) {
            delay(80)
            runCatching { transcriptListState.scrollToItem(jumpIndex) }
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }

    val m = (meetingLoad as? MeetingLoadState.Found)?.meeting
    if (m == null) {
        when (meetingLoad) {
            MeetingLoadState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            MeetingLoadState.Missing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = Icons.Filled.Description,
                    title = "Meeting not found",
                    body = "It may have been deleted.",
                    actionLabel = "Back",
                    onAction = onBack,
                )
            }
            is MeetingLoadState.Found -> Unit
        }
        return
    }

    val finalSummary = summaries.firstOrNull { it.kind == "FINAL" }
        ?: summaries.firstOrNull { it.kind == "IMPORTED" }
    val minutesToShow = finalSummary?.markdown
    val isSummarizing = m.status == "SUMMARIZING"
    // Older recordings may have duration 0 in the DB; fall back to the last segment end.
    val effectiveDuration = if (m.durationMs > 0) m.durationMs
    else segments.lastOrNull()?.endMs ?: 0

    val supportsDiarisation = m.audioPath?.let { path ->
        path.endsWith(".wav", ignoreCase = true) ||
            path.endsWith(".m4a", ignoreCase = true) ||
            path.endsWith(".mp4", ignoreCase = true)
    } == true
    val showDiariseItem = diarisationReady && supportsDiarisation &&
        segments.isNotEmpty() && segments.any { it.speaker == null }

    fun currentText(): String = when (tab) {
        DetailTab.MINUTES -> minutesToShow ?: ""
        DetailTab.PARTICIPANT -> participantEvents.joinToString("\n\n") { event ->
            val head = "[${Format.clock(event.offsetMs)}] ${event.kind}" +
                (event.title?.let { " — $it" } ?: "")
            val answer = event.answer?.let { "\n→ $it" } ?: ""
            "$head\n${event.body}$answer"
        }
        else -> Exporter.transcriptMarkdown(m, segments)
    }

    fun fullText(): String = Exporter.fullMarkdown(m, segments, finalSummary?.markdown)

    fun jumpTo(startMs: Long) {
        val segIdx = segments.indexOfFirst { it.startMs >= startMs }
            .let { if (it < 0) segments.lastIndex else it }
        if (segIdx < 0) return
        val headerCount = (if (showDiariseItem) 1 else 0) + (if (chapters.isNotEmpty()) 1 else 0)
        jumpIndex = segIdx + headerCount
        tab = DetailTab.TRANSCRIPT
        jumpSignal += 1
    }

    fun exportClip(offsetMs: Long) {
        val path = m.audioPath
        if (path.isNullOrBlank()) {
            toast = "No audio stored for this meeting"
            return
        }
        val startMs = (offsetMs - 15_000).coerceAtLeast(0)
        val endMs = offsetMs + 15_000
        val ext = if (path.endsWith(".wav", ignoreCase = true)) "wav" else "m4a"
        val mime = if (ext == "wav") "audio/wav" else "audio/mp4"
        val stamp = Format.clock(offsetMs).replace(":", "-")
        val fileName = "clip-$stamp.$ext"
        exportScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = java.io.File(path)
                    require(Exporter.isAllowedAudioFile(context, file)) { "Audio path is outside app storage" }
                    val bytes = Exporter.clipBytes(context, file, startMs, endMs)
                    Exporter.saveBytesToDownloads(context, fileName, mime, bytes).getOrThrow()
                }
            }
            result.fold(
                onSuccess = { toast = "clip saved to Download/MeetingNotes" },
                onFailure = { toast = "clip export failed: ${it.message}" },
            )
        }
    }

    LaunchedEffect(meetingId, jumpStartMs, segments.isNotEmpty()) {
        if (jumpStartMs >= 0 && !initialJumpApplied && segments.isNotEmpty()) {
            initialJumpApplied = true
            delay(200)
            jumpTo(jumpStartMs)
        }
    }

    fun tryGenerate() {
        if (m.status == "RECORDING") {
            toast = "Stop the recording first"
            return
        }
        if (settings.provider == LlmProvider.OPENCODE_GO && apiKeyState.isBlank()) {
            toast = "Add your OpenCode Go API key in Settings first"
            tab = DetailTab.MINUTES
            return
        }
        viewModel.regenerateMinutes(m)
        toast = "Writing minutes…"
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = m.title ?: m.aiTitle ?: Format.dateTime(m.createdAt),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Meeting actions")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuExpanded = false
                            renameText = m.title ?: ""
                            renaming = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = colors.error) },
                        onClick = {
                            menuExpanded = false
                            if (m.status == "RECORDING") toast = "Stop the recording first"
                            else confirmDelete = true
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (m.title != null || m.aiTitle != null)
                "${Format.dateTime(m.createdAt)} \u00b7 ${Format.ago(m.createdAt)}"
            else Format.ago(m.createdAt),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))

        // Meta chips wrap so every pill stays fully visible (no clipped
        // "Minutes ready" at the right edge, no sideways scrolling).
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (effectiveDuration > 0) {
                MetaChip(Icons.Filled.Schedule, Format.duration(effectiveDuration))
            }
            m.engine?.let { MetaChip(Icons.Filled.Mic, it) }
            if (m.audioPath != null) MetaChip(Icons.Filled.PlayArrow, "Audio saved")
            if (m.source == "OWL_IMPORT") MetaChip(Icons.Filled.Refresh, "Imported")
            when (m.status) {
                "DONE" -> StatusPill("Minutes ready", PillKind.SUCCESS)
                "SUMMARIZING" -> StatusPill("Writing minutes…", PillKind.INFO)
                "FAILED" -> StatusPill("Minutes failed", PillKind.ERROR)
            }
        }

        Spacer(Modifier.height(16.dp))
        PillTabs(
            options = listOf("Transcript", "Minutes", "Galadriel", "Ask", "Audio"),
            selectedIndex = tab.ordinal,
            onSelect = { tab = DetailTab.entries[it] },
        )
        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = tab,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier.fillMaxWidth().weight(1f),
            label = "detailTab",
        ) { currentTab ->
            when (currentTab) {
                DetailTab.TRANSCRIPT -> {
                    if (segments.isEmpty()) {
                        Text(
                            "No transcript yet.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        LazyColumn(state = transcriptListState, modifier = Modifier.fillMaxSize()) {
                            if (showDiariseItem) {
                                item(key = "diarise-header") {
                                    TextButton(
                                        onClick = {
                                            if (!diarising) {
                                                viewModel.runDiarisation(meetingId) { result ->
                                                    result.fold(
                                                        onSuccess = { n -> toast = "labeled $n segments with speakers" },
                                                        onFailure = { toast = "speaker ID failed: ${it.message}" },
                                                    )
                                                }
                                            }
                                        },
                                        enabled = !diarising,
                                    ) {
                                        if (diarising) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Identifying speakers\u2026")
                                        } else {
                                            Text("Identify speakers")
                                        }
                                    }
                                }
                            }
                            if (chapters.isNotEmpty()) {
                                item(key = "chapters-header") {
                                    Column(Modifier.padding(bottom = 10.dp)) {
                                        Text("Chapters", style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.height(6.dp))
                                        chapters.forEach { chapter ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth()
                                                    .clickable(role = Role.Button) { jumpTo(chapter.startMs) }
                                                    .semantics(mergeDescendants = true) {}
                                                    .padding(vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceVariant) {
                                                    Text(
                                                        Format.clock(chapter.startMs),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                    )
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Text(chapter.title, style = MaterialTheme.typography.bodyLarge)
                                            }
                                        }
                                    }
                                }
                            }
                            items(segments, key = { it.id }) { segment ->
                                Text(
                                    text = buildAnnotatedString {
                                        if (segment.startMs > 0) {
                                            withStyle(
                                                SpanStyle(
                                                    color = colors.primary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = MaterialTheme.typography.labelMedium.fontSize,
                                                )
                                            ) {
                                                append("[${Format.clock(segment.startMs)}] ")
                                            }
                                        }
                                        val speaker = segment.speaker
                                        if (speaker != null) {
                                            withStyle(
                                                SpanStyle(
                                                    color = colors.secondary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = MaterialTheme.typography.labelMedium.fontSize,
                                                )
                                            ) {
                                                append("$speaker: ")
                                            }
                                        }
                                        append(segment.text)
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                            item { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
                DetailTab.PARTICIPANT -> {
                    if (participantEvents.isEmpty() && points.isEmpty()) {
                        EmptyState(
                            icon = Icons.Filled.AutoAwesome,
                            title = "Galadriel hasn\u2019t spoken yet",
                            body = "Galadriel did not contribute to this meeting " +
                                "(older recordings have none). Say her name live to ask her anything.",
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            if (points.isNotEmpty()) {
                                item(key = "talking-points") {
                                    Column(Modifier.padding(bottom = 14.dp)) {
                                        Text("Talking points", style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.height(6.dp))
                                        points.forEach { point ->
                                            val covered = point.coveredOffsetMs != null
                                            Row(
                                                Modifier.padding(vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    if (covered) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                                    contentDescription = if (covered) "covered" else "not covered yet",
                                                    tint = if (covered) colors.secondary else colors.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Text(
                                                    point.text,
                                                    style = MaterialTheme.typography.bodyLarge.copy(
                                                        color = if (covered) colors.onSurfaceVariant else colors.onSurface,
                                                    ),
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (covered) {
                                                    Text(
                                                        Format.clock(point.coveredOffsetMs ?: 0),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (participantEvents.isEmpty()) {
                                item(key = "no-galadriel-events") {
                                    EmptyState(
                                        icon = Icons.Filled.AutoAwesome,
                                        title = "Galadriel hasn\u2019t spoken yet",
                                        body = "Galadriel did not contribute to this meeting. " +
                                            "Say her name live to ask her anything.",
                                    )
                                }
                            } else {
                                items(participantEvents, key = { it.id }) { event ->
                                    ParticipantEventRow(
                                        kind = event.kind,
                                        offsetMs = event.offsetMs,
                                        title = event.title,
                                        body = event.body,
                                        answer = event.answer,
                                        searchQuery = event.searchQuery,
                                        searchSources = SearchSourcesCodec.decode(event.searchSourcesJson),
                                        onExportClip = if (event.kind == "BOOKMARK") {
                                            { exportClip(event.offsetMs) }
                                        } else null,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                }
                            }
                            item { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
                DetailTab.ASK -> AskTab(
                    viewModel = viewModel,
                    meetingId = meetingId,
                    onJumpTo = { startMs -> jumpTo(startMs) },
                )
                DetailTab.MINUTES -> Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                ) {
                    if (segments.isNotEmpty() && !isSummarizing) {
                        val currentTemplate = m.template
                            ?.let { runCatching { MinutesTemplate.valueOf(it) }.getOrNull() }
                            ?: settings.minutesTemplate
                        Text("Minutes template", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MinutesTemplate.entries.forEach { template ->
                                FilterChip(
                                    selected = template == currentTemplate,
                                    onClick = {
                                        if (template != currentTemplate) {
                                            viewModel.regenerateWithTemplate(m, template)
                                            toast = "Writing minutes as ${template.label}\u2026"
                                        }
                                    },
                                    label = { Text(template.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                    when {
                        isSummarizing -> {
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = colors.surface),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("Writing the minutes…", style = MaterialTheme.typography.titleSmall)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Your configured model reads the transcript in the background.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        minutesToShow.isNullOrBlank() -> {
                            EmptyState(
                                icon = Icons.Filled.AutoAwesome,
                                title = if (m.status == "FAILED") "Minutes failed" else "No minutes yet",
                                body = if (m.status == "FAILED")
                                    "Check your API key and connection in Settings, then try again."
                                else "Let AI turn this transcript into a summary, decisions and action items.",
                                actionLabel = if (segments.isNotEmpty()) "Write minutes" else null,
                                onAction = if (segments.isNotEmpty()) ({ tryGenerate() }) else null,
                            )
                        }
                        else -> {
                            MinutesMarkdown(minutesToShow)
                            Spacer(Modifier.height(14.dp))
                            if (segments.isNotEmpty()) {
                                Button(onClick = { tryGenerate() }, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Write again")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                DetailTab.AUDIO -> Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                ) {
                    AudioTab(m)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }

        // Toast pill
        AnimatedVisibility(visible = toast != null, enter = fadeIn() + slideInVertically(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(50), color = colors.inverseSurface) {
                    Text(
                        toast ?: "",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Labeled action bar
        Surface(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Row(
                modifier = Modifier.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ActionItem(Icons.Filled.Share, "Share") {
                    Exporter.shareText(context, m.title ?: m.aiTitle ?: "Meeting notes", currentText())
                }
                ActionItem(Icons.Filled.ContentCopy, "Copy") {
                    clipboard.setText(AnnotatedString(currentText()))
                    toast = "copied"
                }
                ActionItem(Icons.Filled.FileDownload, "Export") {
                    showExport = true
                }
            }
        }
    }

    if (showExport) {
        fun exportFile(fileName: String, mime: String, build: () -> ByteArray) {
            showExport = false
            exportScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = build()
                        Exporter.saveBytesToDownloads(context, fileName, mime, bytes).getOrThrow()
                    }
                }
                result.fold(
                    onSuccess = { toast = "saved to Download/MeetingNotes" },
                    onFailure = { toast = "export failed: ${it.message}" },
                )
            }
        }
        val baseName = Exporter.sanitizeFileName(
            m.title ?: m.aiTitle ?: Format.dateTime(m.createdAt).replace(' ', '-').replace(":", ""),
            fallback = "meeting",
        )
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("Export this meeting") },
            text = {
                Column {
                    TextButton(onClick = {
                        exportFile("$baseName.md", "text/markdown") {
                            fullText().toByteArray()
                        }
                    }) { Text("Markdown (.md) — minutes + transcript") }
                    TextButton(onClick = {
                        exportFile("$baseName.srt", "application/x-subrip") {
                            Exporter.srtText(segments).toByteArray()
                        }
                    }) { Text("Subtitles (.srt) — timestamped transcript") }
                    TextButton(onClick = {
                        exportFile("$baseName.pdf", "application/pdf") {
                            Exporter.pdfBytes(
                                m.title ?: m.aiTitle ?: "Meeting notes",
                                minutesToShow ?: Exporter.transcriptMarkdown(m, segments),
                            )
                        }
                    }) { Text("Document (.pdf) — minutes or transcript") }
                    TextButton(onClick = {
                        exportFile("$baseName.html", "text/html") {
                            Exporter.htmlText(m, segments, minutesToShow).toByteArray()
                        }
                    }) { Text("Share page (.html) — minutes + transcript") }
                    TextButton(onClick = {
                        exportFile("$baseName.json", "application/json") {
                            Exporter.meetingJson(m, segments, minutesToShow, finalSummary?.json).toByteArray()
                        }
                    }) { Text("Structured data (.json) — metadata, transcript + minutes") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showExport = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this meeting?") },
            text = { Text("Transcript, minutes and audio will be removed permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteMeeting(m)
                    onBack()
                }) { Text("Delete", color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }

    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Meeting title") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    placeholder = { Text(Format.dateTime(m.createdAt)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameMeeting(m.id, renameText)
                    renaming = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun MetaChip(icon: ImageVector, text: String) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon, contentDescription = null, modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionItem(
    icon: ImageVector,
    label: String,
    tintError: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (tintError) colors.error else colors.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (tintError) colors.error else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun ParticipantEventRow(
    kind: String,
    offsetMs: Long,
    title: String?,
    body: String,
    answer: String?,
    onExportClip: (() -> Unit)? = null,
    searchQuery: String? = null,
    searchSources: List<SearchSource> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    Row {
        Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceVariant) {
            Text(
                Format.clock(offsetMs),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            KindPill(kind)
            Spacer(Modifier.height(4.dp))
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (title != null) FontWeight.Normal else FontWeight.Medium,
            )
            if (onExportClip != null) {
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = onExportClip) { Text("Export clip (\u00b115s)") }
            }
            if (!answer.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Row {
                    Box(
                        Modifier.padding(top = 2.dp, end = 8.dp).width(3.dp).height(34.dp)
                            .background(colors.secondary, RoundedCornerShape(50)),
                    )
                    ClickableAnswerText(
                        answer = answer,
                        sources = searchSources,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (!searchQuery.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Search, contentDescription = null,
                        tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Searched: $searchQuery",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (searchSources.isNotEmpty()) {
                SearchSourcesList(searchSources)
            }
        }
    }
}

@Composable
private fun MinutesMarkdown(markdown: String) {
    val colors = MaterialTheme.colorScheme
    Column {
        markdown.lines().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> Spacer(Modifier.height(6.dp))
                trimmed.startsWith("#") -> Row(
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.width(4.dp).height(18.dp)
                            .background(colors.primary, RoundedCornerShape(50)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = trimmed.trimStart('#').trim(),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                }
                trimmed.startsWith("- [ ]") || trimmed.startsWith("- [x]") -> {
                    val done = trimmed.startsWith("- [x]")
                    val rest = trimmed.removePrefix("- [ ]").removePrefix("- [x]").trim().replace("**", "")
                    val (task, meta) = splitActionMeta(rest)
                    Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier.padding(end = 10.dp, top = 2.dp).size(21.dp)
                                .border(1.5.dp, colors.primary, CircleShape)
                                .background(
                                    if (done) colors.primary else androidx.compose.ui.graphics.Color.Transparent,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) {
                                Icon(
                                    Icons.Filled.Check, contentDescription = "done",
                                    modifier = Modifier.size(14.dp), tint = colors.onPrimary,
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = task,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (done) colors.onSurfaceVariant else colors.onSurface,
                            )
                            if (meta.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("•") -> Row(
                    modifier = Modifier.padding(vertical = 2.dp),
                ) {
                    Box(
                        Modifier.padding(top = 9.dp, end = 10.dp).size(6.dp)
                            .background(colors.secondary, CircleShape),
                    )
                    Text(
                        text = trimmed.removePrefix("- ").removePrefix("* ").removePrefix("•").trim().replace("**", ""),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                else -> Text(
                    text = trimmed.replace("**", ""),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}

/** Splits "task (owner: X, due: Y)" annotations our minutes format emits. */
private fun splitActionMeta(text: String): Pair<String, String> {
    val match = ACTION_META_REGEX.find(text)
    return if (match != null) match.groupValues[1].trim() to match.groupValues[2].trim()
    else text to ""
}

@Composable
private fun AskTab(
    viewModel: AppViewModel,
    meetingId: Long,
    onJumpTo: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var question by rememberSaveable(meetingId) { mutableStateOf("") }
    val historyMap by viewModel.meetingAskHistory.collectAsStateWithLifecycle()
    val askingSet by viewModel.meetingAsking.collectAsStateWithLifecycle()
    val pairs = historyMap[meetingId].orEmpty()
    val asking = meetingId in askingSet

    fun submit() {
        val q = question.trim()
        if (q.isEmpty() || asking) return
        val history = pairs.takeLast(4).joinToString("\n") { (pq, pa, _) -> "Q: $pq\nA: $pa" }
            .takeIf { it.isNotBlank() }
        viewModel.askAboutMeeting(meetingId, q, history) { result ->
            if (result.isSuccess) question = ""
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (pairs.isEmpty() && !asking) {
            Text(
                "Ask anything about this meeting. Answers come from the transcript and cite [mm:ss] sources \u2014 tap a source to jump to it.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(pairs) { (q, a, sources) ->
                    Column(Modifier.padding(bottom = 16.dp)) {
                        Text(q, style = MaterialTheme.typography.titleSmall, color = colors.primary)
                        Spacer(Modifier.height(4.dp))
                        Text(a, style = MaterialTheme.typography.bodyLarge)
                        if (sources.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            sources.forEach { source ->
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(role = Role.Button) { onJumpTo(source.startMs) }
                                        .semantics(mergeDescendants = true) {}
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceVariant) {
                                        Text(
                                            Format.clock(source.startMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        source.text.take(120),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 2,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
                if (asking) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Searching the transcript\u2026", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                placeholder = { Text("Ask about this meeting\u2026") },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                maxLines = 3,
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { submit() },
                enabled = !asking && question.isNotBlank(),
            ) { Text("Ask") }
        }
    }
}

@Composable
private fun AudioTab(meeting: MeetingEntity) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val path = meeting.audioPath

    // All hooks first (unconditional): audioPath can flip null -> value while a
    // recording is being finalized, and hook order must never change.
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(path) { mutableStateOf(false) }
    var isPlaying by remember(path) { mutableStateOf(false) }
    var isDragging by remember(path) { mutableStateOf(false) }
    var positionMs by remember(path) { mutableIntStateOf(0) }
    var durationMs by remember(path) { mutableIntStateOf(0) }
    var playerError by remember(path) { mutableStateOf<String?>(null) }

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var focusRequest by remember(path) { mutableStateOf<AudioFocusRequest?>(null) }

    fun abandonFocus() {
        val req = focusRequest ?: return
        audioManager?.let { runCatching { it.abandonAudioFocusRequest(req) } }
        focusRequest = null
    }

    fun requestFocus(): Boolean {
        val mgr = audioManager ?: return true
        val existing = focusRequest
        val req = existing ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    runCatching { player?.pause() }
                    isPlaying = false
                    if (change == AudioManager.AUDIOFOCUS_LOSS) abandonFocus()
                }
            }
            .build()
            .also { focusRequest = it }
        return runCatching {
            mgr.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(true)
    }

    DisposableEffect(path) {
        var mp: MediaPlayer? = null
        prepared = false
        isPlaying = false
        isDragging = false
        positionMs = 0
        durationMs = 0
        playerError = null
        if (!path.isNullOrBlank()) {
            val file = java.io.File(path)
            if (!file.exists()) {
                playerError = "Audio file is missing"
            } else if (!Exporter.isAllowedAudioFile(context, file)) {
                playerError = "Audio file is outside app storage"
            } else {
                mp = runCatching {
                    MediaPlayer().apply {
                        setDataSource(path)
                        setOnPreparedListener {
                            durationMs = it.duration.coerceAtLeast(0)
                            prepared = true
                        }
                        setOnErrorListener { _, _, _ ->
                            playerError = "Could not play this audio file"
                            prepared = false
                            isPlaying = false
                            abandonFocus()
                            true
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            positionMs = durationMs
                            abandonFocus()
                        }
                        prepareAsync()
                    }
                }.getOrElse {
                    playerError = "Could not open this audio file"
                    null
                }
            }
        }
        player = mp
        onDispose {
            abandonFocus()
            runCatching { mp?.release() }
            player = null
        }
    }

    LaunchedEffect(isPlaying, isDragging) {
        while (isPlaying && !isDragging) {
            positionMs = player?.currentPosition ?: positionMs
            delay(250)
        }
    }

    if (path.isNullOrBlank()) {
        EmptyState(
            icon = Icons.Filled.Mic,
            title = "No audio stored",
            body = "Audio is saved when recording with the offline Sherpa model. " +
                "Android-recognizer and imported meetings are text-only.",
        )
        return
    }

    val canControl = prepared && playerError == null
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .alpha(if (canControl) 1f else 0.45f)
                        .background(colors.primary)
                        .clickable(
                            enabled = canControl,
                            role = Role.Button,
                        ) {
                            val mp = player ?: return@clickable
                            if (isPlaying) {
                                runCatching { mp.pause() }
                                isPlaying = false
                                abandonFocus()
                            } else {
                                if (requestFocus()) {
                                    if (positionMs >= durationMs && durationMs > 0) {
                                        runCatching { mp.seekTo(0) }
                                        positionMs = 0
                                    }
                                    runCatching {
                                        mp.start()
                                        isPlaying = true
                                    }.onFailure {
                                        playerError = "Could not start playback"
                                        abandonFocus()
                                    }
                                }
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = if (isPlaying) "Pause audio" else "Play audio"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Recording audio", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (!prepared && playerError == null) "Loading audio\u2026"
                        else "${Format.clock(positionMs.toLong())} / ${Format.clock(durationMs.toLong())}",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (playerError != null) {
                Spacer(Modifier.height(6.dp))
                Text(playerError ?: "", style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
            Spacer(Modifier.height(8.dp))
            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1f)),
                onValueChange = { value ->
                    isDragging = true
                    positionMs = value.toInt()
                },
                onValueChangeFinished = {
                    if (canControl) {
                        runCatching { player?.seekTo(positionMs) }
                    }
                    isDragging = false
                },
                enabled = canControl,
                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                colors = SliderDefaults.colors(
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.surfaceVariant,
                    activeTickColor = androidx.compose.ui.graphics.Color.Transparent,
                    inactiveTickColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { Exporter.shareAudio(context, path) },
                enabled = playerError == null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Share audio file")
            }
        }
    }
}
