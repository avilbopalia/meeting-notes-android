package com.meetingnotes.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.SegmentSearchHit

@Composable
fun LibraryContent(
    viewModel: AppViewModel,
    onOpenMeeting: (Long, Long) -> Unit,
    horizontalPadding: Dp = 20.dp,
) {
    val meetings by viewModel.meetings.collectAsStateWithLifecycle()
    val meetingsLoaded by viewModel.meetingsLoaded.collectAsStateWithLifecycle()
    val searchHits by viewModel.searchHits.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(query) { viewModel.onSearchQuery(query) }
    val colors = MaterialTheme.colorScheme

    val filtered = remember(meetings, query) {
        if (query.isBlank()) meetings else meetings.filter { m ->
            (m.title ?: "").contains(query, ignoreCase = true) ||
                (m.aiTitle ?: "").contains(query, ignoreCase = true) ||
                Format.dateTime(m.createdAt).contains(query, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = horizontalPadding)) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search meetings") },
            leadingIcon = {
                Icon(
                    Icons.Filled.Search, contentDescription = "search",
                    tint = colors.onSurfaceVariant,
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = colors.surface,
                focusedContainerColor = colors.surface,
                unfocusedBorderColor = colors.outlineVariant,
                focusedBorderColor = colors.primary,
            ),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            when {
                !meetingsLoaded -> "Loading meetings…"
                filtered.isEmpty() && meetings.isEmpty() -> "Your meetings will appear here"
                query.isNotBlank() && searchHits.isNotEmpty() ->
                    "${filtered.size} meeting${if (filtered.size == 1) "" else "s"} · ${searchHits.size} transcript hit${if (searchHits.size == 1) "" else "s"}"
                query.isNotBlank() -> "${filtered.size} result${if (filtered.size == 1) "" else "s"}"
                else -> "${filtered.size} meeting${if (filtered.size == 1) "" else "s"}"
            },
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))

        if (!meetingsLoaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (filtered.isEmpty() && searchHits.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Description,
                title = if (meetings.isEmpty()) "No meetings yet" else "Nothing matches “$query”",
                body = if (meetings.isEmpty())
                    "Record a meeting and its transcript, minutes and audio land here automatically."
                else "Try a different search.",
                actionLabel = null,
                onAction = null,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { "meeting-${it.id}" }) { meeting ->
                    MeetingCard(meeting) { onOpenMeeting(meeting.id, -1L) }
                }
                if (query.isNotBlank() && searchHits.isNotEmpty()) {
                    item(key = "transcript-hits-header") {
                        Text(
                            "In transcripts",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(searchHits, key = { "hit-${it.segmentId}" }) { hit ->
                        SearchHitCard(hit) { onOpenMeeting(hit.meetingId, hit.startMs) }
                    }
                }
                item(key = "library-bottom-spacer") { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun MeetingCard(meeting: MeetingEntity, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hasMinutes = meeting.status == "DONE"
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            if (hasMinutes) listOf(colors.secondaryContainer, colors.surfaceVariant)
                            else listOf(colors.primaryContainer, colors.surfaceVariant)
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (hasMinutes) Icons.Filled.AutoAwesome else Icons.Filled.Description,
                    contentDescription = if (hasMinutes) "minutes written" else "transcript only",
                    tint = if (hasMinutes) colors.onSecondaryContainer else colors.onPrimaryContainer,
                    modifier = Modifier.size(23.dp),
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = meeting.title ?: meeting.aiTitle ?: Format.dateTime(meeting.createdAt),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meeting.title != null || meeting.aiTitle != null) {
                    Text(
                        Format.dateTime(meeting.createdAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (meeting.durationMs > 0) {
                        Icon(
                            Icons.Filled.Schedule, contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            Format.duration(meeting.durationMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Text(
                            " · ${Format.ago(meeting.createdAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            Format.ago(meeting.createdAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (meeting.source == "OWL_IMPORT") {
                        Text(
                            " · imported",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (meeting.status) {
                        "DONE" -> StatusPill("Minutes ready", PillKind.SUCCESS)
                        "SUMMARIZING" -> StatusPill("Writing minutes…", PillKind.INFO)
                        "FAILED" -> StatusPill("Minutes failed", PillKind.ERROR)
                        "RECORDING" -> StatusPill("Recording", PillKind.ERROR)
                    }
                    if (meeting.audioPath != null) {
                        StatusPill("Audio", PillKind.NEUTRAL)
                    }
                }
            }
            Icon(
                Icons.Filled.ChevronRight, contentDescription = null,
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchHitCard(hit: SegmentSearchHit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = hit.meetingTitle ?: hit.meetingAiTitle ?: Format.dateTime(hit.meetingCreatedAt),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Top) {
                Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceVariant) {
                    Text(
                        Format.clock(hit.startMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    hit.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
