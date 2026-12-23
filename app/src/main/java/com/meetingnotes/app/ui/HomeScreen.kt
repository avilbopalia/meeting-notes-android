package com.meetingnotes.app.ui

import android.app.Activity
import android.content.Intent
import android.Manifest
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import com.meetingnotes.app.audio.PlaybackCaptureHolder
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.SettingsSnapshot
import com.meetingnotes.app.service.LiveParticipantEvent
import com.meetingnotes.app.service.RecordingUiState
import com.meetingnotes.app.util.BatteryExemption
import com.meetingnotes.app.util.CalendarHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private val WORD_SPLIT_REGEX = Regex("\\s+")

/**
 * Home = record bar + history. Idle shows the meeting history list;
 * recording shows live panels (history one tap away via the bar button).
 */
@Composable
fun HomeScreen(
    viewModel: AppViewModel,
    onOpenMeeting: (Long, Long) -> Unit,
) {
    val state by viewModel.recordingState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val modelStates by viewModel.modelStates.collectAsStateWithLifecycle()
    val apiKeyState by viewModel.apiKeyState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme

    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var calGranted by remember {
        mutableStateOf(CalendarHelper.hasPermission(context))
    }
    var nextEvent by remember { mutableStateOf<CalendarHelper.CalEvent?>(null) }
    LaunchedEffect(calGranted, state.isRecording) {
        nextEvent = if (calGranted && !state.isRecording) {
            withContext(Dispatchers.IO) { CalendarHelper.nextEvent(context) }
        } else null
    }
    val calLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> calGranted = granted }
    var ignoringBattery by remember {
        mutableStateOf(
            context.getSystemService(android.os.PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoringBattery = context.getSystemService(android.os.PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
                hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                calGranted = CalendarHelper.hasPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* recording proceeds either way */ }

    // Playback-capture consent: Android requires the user to approve capturing
    // device output audio (calls/media) before every such recording.
    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            result.data?.let { PlaybackCaptureHolder.grant(result.resultCode, it) }
        } else {
            PlaybackCaptureHolder.clear()
        }
        // Declined or granted: record either way (mic-only when declined).
        viewModel.startRecording()
    }

    fun startWithConsent() {
        // Consent is one-shot: ask for it at every recording where the user has
        // opted in AND headphones are connected. No persistent shortcut.
        PlaybackCaptureHolder.clear()
        if (settings.playbackCaptureEnabled &&
            PlaybackCaptureHolder.headsetOutputConnected(context)
        ) {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            val intent: Intent? = manager?.createScreenCaptureIntent()
            if (intent != null) {
                projectionLauncher.launch(intent)
                return
            }
        }
        viewModel.startRecording()
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMic = granted
        if (granted) {
            if (Build.VERSION.SDK_INT >= 33) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            startWithConsent()
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(state.segments.size, state.partialText) {
        val target = state.segments.lastIndex + if (state.partialText.isNotBlank()) 1 else 0
        if (target >= 0) {
            // Only follow new text when the user is already near the bottom;
            // don't yank them back while they scroll up to reread.
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val nearBottom = info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 2
            if (nearBottom) listState.scrollToItem(target)
        }
    }

    // History vs live: idle defaults to history; recording defaults to live.
    var showHistory by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(state.isRecording) {
        showHistory = !state.isRecording
    }

    var setupHintDismissed by rememberSaveable { mutableStateOf(false) }
    var lastRemovedPoint by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(lastRemovedPoint) {
        if (lastRemovedPoint != null) {
            delay(5_000)
            lastRemovedPoint = null
        }
    }
    LaunchedEffect(state.isRecording) {
        if (state.isRecording) lastRemovedPoint = null
    }

    // Live panel tabs: Transcript | AI Participant (summary is generated at stop only)
    val tabs = buildList {
        add("Transcript")
        if (settings.participantEnabled) add("AI Participant")
    }
    var recordTab by rememberSaveable { mutableIntStateOf(0) }
    val safeTab = recordTab.coerceIn(0, tabs.lastIndex)
    var seenParticipantCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.meetingId) { seenParticipantCount = 0 }
    LaunchedEffect(state.participantEvents.size, safeTab) {
        if (tabs[safeTab] == "AI Participant") seenParticipantCount = state.participantEvents.size
    }
    val participantBadge = (state.participantEvents.size - seenParticipantCount).coerceAtLeast(0)
    val badges = tabs.map { tab -> if (tab == "AI Participant") participantBadge else 0 }

    val noSttModel = modelStates.values.none { it }
    val needsApiKey = settings.provider == LlmProvider.OPENCODE_GO && apiKeyState.isBlank()
    val showSetupHint = !state.isRecording && !setupHintDismissed && (noSttModel || needsApiKey)

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))

        // ---- Slim top bar: status · timer · waveform · history/live · record/stop ----
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = colors.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = if (state.isRecording) colors.tertiary else colors.secondary,
                )
                Spacer(Modifier.width(8.dp))
                if (!state.isRecording) {
                    Text(
                        text = if (state.error != null) "Stopped" else "Ready",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                RecordingClock(elapsedFlow = viewModel.recordingElapsedMs)
                Spacer(Modifier.weight(1f))
                if (state.isRecording) {
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showHistory = !showHistory
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (showHistory) Icons.Filled.Mic else Icons.AutoMirrored.Filled.List,
                            contentDescription = if (showHistory) "Show live view" else "Show meeting history",
                            tint = if (showHistory) colors.tertiary else colors.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (state.isPaused) viewModel.resumeRecording() else viewModel.pauseRecording()
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (state.isPaused) "Resume recording" else "Pause recording",
                            tint = if (state.isPaused) colors.tertiary else colors.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.addBookmark()
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bookmark,
                            contentDescription = "Bookmark this moment",
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                if (state.isRecording) listOf(colors.tertiary, colors.tertiaryContainer)
                                else listOf(colors.primary, colors.primaryContainer)
                            )
                        )
                        .clickable(role = Role.Button) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            when {
                                state.isRecording -> viewModel.stopRecording()
                                hasMic -> startWithConsent()
                                else -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = if (state.isRecording) "Stop recording" else "Start recording"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (state.isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (state.isRecording) colors.onTertiary else colors.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Engine / hint line under the bar
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.isRecording) {
                LiveWaveform(
                    levelFlow = viewModel.recordingLevel,
                    modifier = Modifier.width(72.dp).padding(end = 10.dp),
                )
                if (state.engineLabel.isNotBlank()) {
                    Text(
                        text = if (state.isPaused) "Paused \u00b7 ${state.engineLabel}" else state.engineLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.secondary,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            } else {
                Text(
                    if (!hasMic) "Tap the button, then allow microphone access"
                    else "Tap the button to record the room",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        AnimatedVisibility(
            visible = state.error != null,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut(),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                colors = CardDefaults.cardColors(containerColor = colors.errorContainer),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.ErrorOutline, contentDescription = null,
                        tint = colors.onErrorContainer, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        state.error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { viewModel.clearRecordingError() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Dismiss error",
                            tint = colors.onErrorContainer,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.statusMessage != null && state.error == null,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut(),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Info, contentDescription = null,
                        tint = colors.onSecondaryContainer, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        state.statusMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { viewModel.clearRecordingError() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Dismiss status",
                            tint = colors.onSecondaryContainer,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showSetupHint,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut(),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant),
            ) {
                Row(
                    Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Info, contentDescription = null,
                        tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Setup tips", style = MaterialTheme.typography.titleSmall)
                        if (noSttModel) {
                            Text(
                                "Download an offline speech model in Settings to save audio and record with the screen off.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (needsApiKey) {
                            Text(
                                "Add an API key in Settings to generate AI minutes and ask Galadriel.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = { setupHintDismissed = true },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Dismiss setup tips",
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (!state.isRecording && !ignoringBattery) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.PowerSettingsNew, contentDescription = null,
                        tint = colors.onPrimaryContainer, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Battery optimisation can stop long recordings — choose Unrestricted",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { BatteryExemption.open(context) }) { Text("Exempt") }
                }
            }
        }

        val ev = nextEvent
        if (!state.isRecording && calGranted && ev != null) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.CalendarMonth, contentDescription = null,
                            tint = colors.onPrimaryContainer, modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ev.title, style = MaterialTheme.typography.titleSmall, color = colors.onPrimaryContainer, maxLines = 1)
                            Text(
                                "${Format.dateTime(ev.startMs)} \u00b7 ${Format.duration(ev.endMs - ev.startMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onPrimaryContainer,
                            )
                        }
                    }
                    Row {
                        val alreadyAdded = settings.preMeetingPoints.contains(ev.title)
                        TextButton(
                            onClick = { viewModel.addPrePoint(ev.title) },
                            enabled = !alreadyAdded,
                        ) { Text(if (alreadyAdded) "Added as point" else "Add as talking point") }
                        TextButton(onClick = {
                            if (hasMic) startWithConsent()
                            else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }) { Text("Record now") }
                    }
                }
            }
        } else if (!state.isRecording && !calGranted) {
            Row(
                modifier = Modifier.padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.CalendarMonth, contentDescription = null,
                    tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { calLauncher.launch(Manifest.permission.READ_CALENDAR) }) {
                    Text("Connect calendar to prefill talking points")
                }
            }
        }

        if (!state.isRecording) {
            var newPoint by remember { mutableStateOf("") }
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Talking points for the next meeting", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Jot them before you record — Galadriel tracks which ones get covered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    settings.preMeetingPoints.forEachIndexed { index, point ->
                        Row(
                            Modifier.padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "\u2022  $point",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    lastRemovedPoint = point to index
                                    viewModel.removePrePoint(index)
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Delete, contentDescription = "Remove point",
                                    tint = colors.error, modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = lastRemovedPoint != null) {
                        val removed = lastRemovedPoint
                        if (removed != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = colors.surfaceVariant,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "Removed “${removed.first}”",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    TextButton(
                                        onClick = {
                                            viewModel.restorePrePoint(removed.first, removed.second)
                                            lastRemovedPoint = null
                                        },
                                    ) { Text("Undo") }
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newPoint,
                            onValueChange = { newPoint = it },
                            placeholder = { Text("Add a point to cover\u2026") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                viewModel.addPrePoint(newPoint)
                                newPoint = ""
                            },
                            enabled = newPoint.isNotBlank() && settings.preMeetingPoints.size < 20,
                        ) { Text("Add") }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (state.isRecording && !showHistory) {
            if (tabs.size > 1) {
                PillTabs(
                    options = tabs,
                    selectedIndex = safeTab,
                    badges = badges,
                    onSelect = { index ->
                        recordTab = index
                        if (tabs[index] == "AI Participant") {
                            seenParticipantCount = state.participantEvents.size
                        }
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                AnimatedContent(
                    targetState = tabs[safeTab],
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    modifier = Modifier.fillMaxSize(),
                    label = "livePanel",
                ) { tab ->
                    if (tab == "AI Participant") {
                        ParticipantPanel(state, settings, viewModel)
                    } else {
                        TranscriptPanel(state, listState)
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                LibraryContent(
                    viewModel = viewModel,
                    onOpenMeeting = onOpenMeeting,
                    horizontalPadding = 0.dp,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Leaf composable isolating the 500 ms elapsed clock updates from [HomeScreen]. */
@Composable
private fun RecordingClock(elapsedFlow: StateFlow<Long>) {
    val elapsedMs by elapsedFlow.collectAsStateWithLifecycle()
    Text(
        text = Format.clock(elapsedMs),
        fontFamily = FontFamily.Monospace,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Leaf composable isolating 16 Hz level updates from [HomeScreen]. */
@Composable
private fun LiveWaveform(levelFlow: StateFlow<Float>, modifier: Modifier = Modifier) {
    val level by levelFlow.collectAsStateWithLifecycle()
    Waveform(
        level = level,
        recording = true,
        barCount = 11,
        height = 22.dp,
        modifier = modifier,
    )
}

@Composable
private fun TranscriptPanel(state: RecordingUiState, listState: LazyListState) {
    val colors = MaterialTheme.colorScheme
    val words = remember(state.segments) {
        state.segments.sumOf {
            it.text.split(WORD_SPLIT_REGEX).count { w -> w.isNotEmpty() }
        }
    }
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Description, contentDescription = null,
                    tint = colors.primary, modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Live transcript", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                Text(
                    "$words words",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            if (state.segments.isEmpty() && state.partialText.isBlank()) {
                Text(
                    "Speak — words will appear here…",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(state.segments) { segment ->
                    Row(modifier = Modifier.padding(vertical = 3.dp)) {
                        Text(
                            Format.clock(segment.startMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                            modifier = Modifier.padding(top = 4.dp, end = 10.dp),
                        )
                        Text(segment.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (state.partialText.isNotBlank()) {
                    item {
                        Text(
                            text = state.partialText,
                            fontStyle = FontStyle.Italic,
                            color = colors.primary,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParticipantPanel(
    state: RecordingUiState,
    settings: SettingsSnapshot,
    viewModel: AppViewModel,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.secondary.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AutoAwesome, contentDescription = null,
                    tint = colors.secondary, modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Galadriel", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                StatusPill("LIVE", PillKind.ERROR)
                if (settings.webSearchEnabled) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill("Web search ON", PillKind.INFO)
                }
                if (state.participantThinking) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(
                        Modifier.size(15.dp), strokeWidth = 2.dp, color = colors.secondary,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = { viewModel.setTtsEnabled(!settings.ttsEnabled) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        if (settings.ttsEnabled) Icons.AutoMirrored.Filled.VolumeUp
                        else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = if (settings.ttsEnabled) "Speaking answers aloud (on)" else "Speak answers aloud (off)",
                        tint = if (settings.ttsEnabled) colors.secondary else colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                "Say “Galadriel” + your question — she\u2019ll answer here live.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(10.dp))
            if (state.participantEvents.isEmpty()) {
                Text(
                    if (state.participantThinking) "Thinking…"
                    else "Listening — key points and answers appear here live.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    fontStyle = FontStyle.Italic,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.participantEvents.asReversed()) { event ->
                        ParticipantEventItem(event)
                    }
                }
            }
        }
    }
}

@Composable
private fun ParticipantEventItem(event: LiveParticipantEvent) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindPill(event.kind)
            Spacer(Modifier.width(8.dp))
            Text(
                Format.clock(event.offsetMs),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            event.title ?: event.body,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (event.kind == "QUESTION") FontWeight.SemiBold else FontWeight.Normal,
        )
        if (event.title != null && event.body.isNotBlank()) {
            Text(event.body, style = MaterialTheme.typography.bodyLarge)
        }
        if (!event.answer.isNullOrBlank()) {
            Row(modifier = Modifier.padding(start = 4.dp, top = 2.dp)) {
                Text(
                    "→ ",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.secondary,
                )
                ClickableAnswerText(
                    answer = event.answer,
                    sources = event.searchSources,
                    color = colors.secondary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (!event.searchQuery.isNullOrBlank()) {
            Row(
                modifier = Modifier.padding(start = 4.dp, top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Search, contentDescription = null,
                    tint = colors.onSurfaceVariant, modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "Searched: ${event.searchQuery}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (event.searchSources.isNotEmpty()) {
            SearchSourcesList(event.searchSources)
        }
    }
}
