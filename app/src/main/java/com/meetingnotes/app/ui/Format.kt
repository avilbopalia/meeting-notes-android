package com.meetingnotes.app.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Format {
    private val DAY_PATTERN: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE d MMM · HH:mm")
    private val DATE_YEAR_PATTERN: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy")

    fun dateTime(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(DAY_PATTERN.withLocale(Locale.getDefault()))

    fun formatDay(epochMs: Long): String = dateTime(epochMs)

    fun duration(ms: Long): String {
        if (ms <= 0) return "—"
        val totalSeconds = ms / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun clock(ms: Long): String {
        val totalSeconds = ms / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun ago(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = (nowMs - epochMs).coerceAtLeast(0)
        val seconds = diff / 1000
        return when {
            seconds < 60 -> "just now"
            seconds < 3600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> "${seconds / 3600} hr ago"
            seconds < 7 * 86_400 -> "${seconds / 86_400} days ago"
            else -> Instant.ofEpochMilli(epochMs)
                .atZone(ZoneId.systemDefault())
                .format(DATE_YEAR_PATTERN.withLocale(Locale.getDefault()))
        }
    }
}
