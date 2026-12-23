package com.meetingnotes.app.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Cross-meeting Ask AI: answers from keyword-retrieved transcript excerpts
 * across all meetings, citing [Meeting · mm:ss]. Tap a source to open that
 * meeting at the segment.
 */
@Composable
fun AskScreen(
    viewModel: AppViewModel,
    onOpenMeeting: (Long, Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var question by rememberSaveable { mutableStateOf("") }
    val asking by viewModel.globalAsking.collectAsStateWithLifecycle()
    val pairs by viewModel.globalAskHistory.collectAsStateWithLifecycle()

    fun submit() {
        val q = question.trim()
        if (q.isEmpty() || asking) return
        val history = pairs.takeLast(4).joinToString("\n") { (pq, pa, _) -> "Q: $pq\nA: $pa" }
            .takeIf { it.isNotBlank() }
        viewModel.askAcrossMeetings(q, history) { result ->
            if (result.isSuccess) question = ""
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(8.dp))
        if (pairs.isEmpty() && !asking) {
            Text(
                "Ask anything across all your meetings. Answers come from your transcripts and cite their sources — tap one to jump there.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            listOf(
                "What action items are still open?",
                "What did we decide about pricing?",
                "Which meetings mentioned the launch date?",
            ).forEach { suggestion ->
                TextButton(onClick = { question = suggestion }) {
                    Text(suggestion, color = colors.primary)
                }
            }
            Spacer(Modifier.height(6.dp))
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(pairs) { (q, a, sources) ->
                    Column(Modifier.padding(bottom = 18.dp)) {
                        Text(q, style = MaterialTheme.typography.titleSmall, color = colors.primary)
                        Spacer(Modifier.height(4.dp))
                        Text(a, style = MaterialTheme.typography.bodyLarge)
                        if (sources.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            sources.forEach { source ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            onOpenMeeting(source.meetingId, source.startMs)
                                        }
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
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            source.meetingTitle ?: source.meetingAiTitle
                                                ?: Format.dateTime(source.meetingCreatedAt),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            source.text.take(120),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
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
                            Text(
                                "Searching all transcripts\u2026",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                placeholder = { Text("Ask across your meetings\u2026") },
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
