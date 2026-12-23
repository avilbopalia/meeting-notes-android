package com.meetingnotes.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meetingnotes.app.data.ActionItemRow
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

private val DUE_DATE_FORMATTERS: List<DateTimeFormatter> = listOf(
    "yyyy-MM-dd",
    "yyyy/MM/dd",
    "dd-MM-yyyy",
    "dd/MM/yyyy",
    "d MMM yyyy",
    "d MMMM yyyy",
    "MMM d, yyyy",
    "MMMM d, yyyy",
).map { pattern ->
    DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern(pattern)
        .toFormatter(Locale.US)
}

private val DUE_MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatterBuilder()
    .parseCaseInsensitive()
    .appendPattern("d MMM")
    .toFormatter(Locale.US)

/** Lenient due-date parsing for grouping only (due text itself is shown verbatim). */
private fun parseDueDate(due: String?, today: LocalDate): LocalDate? {
    if (due.isNullOrBlank()) return null
    val trimmed = due.trim()
    val lower = trimmed.lowercase(Locale.US)
    if ("today" in lower) return today
    if ("tomorrow" in lower) return today.plusDays(1)
    for (formatter in DUE_DATE_FORMATTERS) {
        val parsed = runCatching { LocalDate.parse(trimmed, formatter) }.getOrNull()
        if (parsed != null) return parsed
    }
    return runCatching { MonthDay.parse(trimmed, DUE_MONTH_DAY_FORMATTER).atYear(today.year) }.getOrNull()
}

private data class ActionItemBuckets(
    val openCount: Int,
    val doneCount: Int,
    val overdue: List<ActionItemRow>,
    val upcoming: List<ActionItemRow>,
    val noDate: List<ActionItemRow>,
    val done: List<ActionItemRow>,
)

/** Global tracked action items from all meetings' final minutes. */
@Composable
fun ActionItemsScreen(
    viewModel: AppViewModel,
    onOpenMeeting: (Long) -> Unit,
) {
    val rows by viewModel.actionItems.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var today by remember { mutableStateOf(LocalDate.now()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = LocalDate.now()
                if (now != today) today = now
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val buckets = remember(rows, today) {
        val overdue = mutableListOf<ActionItemRow>()
        val upcoming = mutableListOf<ActionItemRow>()
        val noDate = mutableListOf<ActionItemRow>()
        val done = mutableListOf<ActionItemRow>()
        var openCount = 0
        for (row in rows) {
            if (row.done) {
                done.add(row)
            } else {
                openCount += 1
                val dueDate = parseDueDate(row.due, today)
                when {
                    dueDate == null -> noDate.add(row)
                    dueDate.isBefore(today) -> overdue.add(row)
                    else -> upcoming.add(row)
                }
            }
        }
        ActionItemBuckets(
            openCount = openCount,
            doneCount = done.size,
            overdue = overdue,
            upcoming = upcoming,
            noDate = noDate,
            done = done,
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Text(
            "${buckets.openCount} open · ${buckets.doneCount} done",
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        if (rows.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.CheckCircle,
                title = "No action items yet",
                body = "When minutes are written, their action items land here — check them off as you complete them.",
                actionLabel = null,
                onAction = null,
            )
            return@Column
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            fun section(title: String, items: List<ActionItemRow>, overdueFlag: Boolean) {
                if (items.isEmpty()) return
                item(key = "h-$title") {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (overdueFlag) colors.error else colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                    )
                }
                items(items, key = { it.id }) { row ->
                    ActionItemRowCard(
                        row = row,
                        isOverdue = overdueFlag,
                        onToggle = { checked -> viewModel.setActionItemDone(row, checked) },
                        onOpen = { onOpenMeeting(row.meetingId) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            section("Overdue", buckets.overdue, overdueFlag = true)
            section("Upcoming", buckets.upcoming, overdueFlag = false)
            section("Open · no date", buckets.noDate, overdueFlag = false)
            section("Done", buckets.done, overdueFlag = false)
            item { Spacer(Modifier.height(14.dp)) }
        }
    }
}

@Composable
private fun ActionItemRowCard(
    row: ActionItemRow,
    isOverdue: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = row.done,
                onCheckedChange = onToggle,
                modifier = Modifier.semantics {
                    contentDescription = if (row.done) {
                        "Done: ${row.task}. Tap to mark not done"
                    } else {
                        "Not done: ${row.task}. Tap to mark done"
                    }
                },
            )
            Column(Modifier.weight(1f).padding(end = 10.dp, top = 6.dp)) {
                Text(
                    row.task,
                    style = if (row.done) {
                        MaterialTheme.typography.bodyLarge.copy(
                            textDecoration = TextDecoration.LineThrough,
                            color = colors.onSurfaceVariant,
                        )
                    } else MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(3.dp))
                val meta = listOfNotNull(
                    row.owner?.takeIf { it.isNotBlank() }?.let { "Owner: $it" },
                    row.due?.takeIf { it.isNotBlank() }?.let { if (isOverdue) "Due: $it (overdue)" else "Due: $it" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isOverdue) colors.error else colors.onSurfaceVariant,
                    )
                }
                Text(
                    row.meetingTitle ?: row.meetingAiTitle ?: Format.dateTime(row.meetingCreatedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
