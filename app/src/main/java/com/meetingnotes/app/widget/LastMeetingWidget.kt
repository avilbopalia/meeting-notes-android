package com.meetingnotes.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.meetingnotes.app.MainActivity
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.R
import com.meetingnotes.app.ui.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Home-screen glance widget: latest meeting title + meta + status.
 * Tap anywhere opens the app. Refreshed on widget update cycle, on placement,
 * and after every recording stops (see RecordingService).
 */
class LastMeetingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val views = buildViews(context)
                appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun updateAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, LastMeetingWidget::class.java))
                if (ids.isNotEmpty()) {
                    val intent = Intent(context, LastMeetingWidget::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    context.sendBroadcast(intent)
                }
            }
        }

        private suspend fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_last_meeting)
            val openIntent = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)

            val latest = runCatching {
                MeetingNotesApp.instance.database.meetingDao().getLatestMeeting()
            }.getOrNull()
            if (latest == null) {
                views.setTextViewText(R.id.widget_title, "No meetings yet")
                views.setTextViewText(R.id.widget_meta, "Tap to record your first meeting")
                views.setTextViewText(R.id.widget_status, "READY")
            } else {
                views.setTextViewText(
                    R.id.widget_title,
                    latest.title ?: latest.aiTitle ?: Format.dateTime(latest.createdAt),
                )
                val parts = mutableListOf<String>()
                if (latest.durationMs > 0) parts += Format.duration(latest.durationMs)
                parts += Format.ago(latest.createdAt)
                views.setTextViewText(R.id.widget_meta, parts.joinToString(" · "))
                views.setTextViewText(
                    R.id.widget_status,
                    when (latest.status) {
                        "DONE" -> "MINUTES READY"
                        "SUMMARIZING" -> "WRITING MINUTES…"
                        "RECORDING" -> "RECORDING"
                        "FAILED" -> "MINUTES FAILED"
                        else -> "SAVED"
                    },
                )
            }
            return views
        }
    }
}
