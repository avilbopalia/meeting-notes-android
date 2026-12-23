package com.meetingnotes.app.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Next-upcoming calendar event lookup (READ_CALENDAR, user-granted).
 * Used to prefill talking points / one-tap record from Home; no data leaves
 * the device (purely a local ContentResolver query).
 */
object CalendarHelper {
    data class CalEvent(val title: String, val startMs: Long, val endMs: Long)

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    /** The next event starting within [horizonMs] (default 24 h), or null. */
    suspend fun nextEvent(context: Context, horizonMs: Long = 24 * 60 * 60 * 1000L): CalEvent? =
        withContext(Dispatchers.IO) {
            if (!hasPermission(context)) return@withContext null
            runCatching {
                val now = System.currentTimeMillis()
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .appendPath(now.toString())
                    .appendPath((now + horizonMs).toString())
                    .build()
                val projection = arrayOf(
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END,
                )
                context.contentResolver.query(uri, projection, null, null, "begin ASC")?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val title = cursor.getString(0)?.trim().orEmpty()
                        val begin = cursor.getLong(1)
                        val end = cursor.getLong(2)
                        if (title.isNotEmpty() && begin > 0) CalEvent(title, begin, end) else null
                    } else null
                }
            }.getOrNull()
        }
}
