package com.meetingnotes.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.meetingnotes.app.MeetingNotesApp
import com.meetingnotes.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Floating AI-participant bubble shown over other apps while recording.
 * Draggable, shows the 3 latest contributions + explicit Web Search indicator,
 * close button hides it until the next recording. Rendered with plain Views
 * (no Compose-in-window lifecycle entanglement).
 */
class ParticipantOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var eventsColumn: LinearLayout? = null
    private var webBadge: TextView? = null
    @Volatile
    private var closedByUser = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (windowManager == null || !buildView()) {
            stopSelf()
            return
        }
        scope.launch {
            // Only re-render when participant content changes — the state flow updates
            // only on meaningful state transitions (level/elapsed are on separate flows).
            RecordingState.flow
                .map { it.participantEvents to it.participantThinking }
                .distinctUntilChanged()
                .collect { (events, thinking) ->
                    withContext(Dispatchers.Main) { render(events, thinking) }
                }
        }
        scope.launch {
            MeetingNotesApp.instance.settings.flow
                .map { it.webSearchEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    withContext(Dispatchers.Main) { renderWebBadge(enabled) }
                }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        root?.let { runCatching { windowManager?.removeView(it) } }
        root = null
        webBadge = null
        eventsColumn = null
        stopListener?.invoke(closedByUser)
        super.onDestroy()
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()

    private class DraggableOverlayLayout(context: Context) : LinearLayout(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private fun buildView(): Boolean {
        val container = DraggableOverlayLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20f).toFloat()
                setColor(Color.parseColor("#F2171A20"))
                setStroke(dp(1f), Color.parseColor("#3B404C"))
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = getString(R.string.overlay_title)
            textSize = 12f
            setTextColor(Color.parseColor("#E3B04B"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val badge = TextView(this).apply {
            textSize = 10f
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
        }
        webBadge = badge
        renderWebBadge(true)

        val close = TextView(this).apply {
            text = getString(R.string.overlay_close)
            contentDescription = getString(R.string.overlay_close_cd)
            textSize = 16f
            setTextColor(Color.parseColor("#A7ADB8"))
            setPadding(dp(10f), dp(2f), dp(2f), dp(6f))
            setOnClickListener {
                closedByUser = true
                stopSelf()
            }
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(badge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(6f) })
        header.addView(close, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(header)

        val events = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        eventsColumn = events
        val waiting = TextView(this).apply {
            text = getString(R.string.overlay_waiting)
            textSize = 13f
            setTextColor(Color.parseColor("#A7ADB8"))
        }
        events.addView(waiting)
        container.addView(events)

        val params = WindowManager.LayoutParams(
            dp(320f),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12f)
            y = dp(96f)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false
        container.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (!dragged && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragged = true
                    }
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    runCatching { windowManager?.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }

        root = container
        return runCatching { windowManager?.addView(container, params) }
            .onFailure {
                root = null
                eventsColumn = null
                webBadge = null
            }
            .isSuccess
    }

    private fun renderWebBadge(enabled: Boolean) {
        val badge = webBadge ?: return
        badge.text = getString(if (enabled) R.string.overlay_web_on else R.string.overlay_web_off)
        badge.setTextColor(Color.parseColor(if (enabled) "#9CE6B4" else "#A7ADB8"))
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8f).toFloat()
            setColor(Color.parseColor(if (enabled) "#264631" else "#2A2E38"))
        }
    }

    private fun render(events: List<LiveParticipantEvent>, thinking: Boolean) {
        val column = eventsColumn ?: return
        val latest = events.takeLast(3).asReversed()
        column.removeAllViews()
        if (latest.isEmpty()) {
            column.addView(TextView(this).apply {
                text = getString(if (thinking) R.string.overlay_thinking else R.string.overlay_waiting)
                textSize = 13f
                setTextColor(Color.parseColor("#A7ADB8"))
            })
            return
        }
        latest.forEach { event ->
            val label = getString(
                when (event.kind) {
                    "QUESTION" -> R.string.overlay_kind_question
                    "SUGGESTION" -> R.string.overlay_kind_suggestion
                    "ACTION" -> R.string.overlay_kind_action
                    else -> R.string.overlay_kind_point
                }
            )
            val tv = TextView(this).apply {
                val answerPart = event.answer?.let { "\n→ $it" } ?: ""
                val heading = event.title ?: event.body
                val bodyPart = if (event.title != null && event.body.isNotBlank() && event.body != event.title)
                    "\n${event.body}" else ""
                text = getString(R.string.overlay_event_format, label, heading, bodyPart, answerPart)
                textSize = 13f
                setTextColor(Color.parseColor("#EDEFF3"))
                setPadding(0, dp(4f), 0, dp(4f))
            }
            column.addView(tv)
        }
    }

    companion object {
        /**
         * Invoked from [onDestroy] with true when the user closed the bubble.
         * RecordingService clears overlayStarted and remembers a user dismissal
         * so the live-settings ticker does not immediately reopen it.
         */
        @Volatile
        private var stopListener: ((userClosed: Boolean) -> Unit)? = null

        fun setStopListener(listener: ((userClosed: Boolean) -> Unit)?) {
            stopListener = listener
        }

        /** Starts the overlay; returns false when permission is missing or startService fails. */
        fun start(context: Context): Boolean {
            if (!android.provider.Settings.canDrawOverlays(context)) return false
            return runCatching {
                context.startService(Intent(context, ParticipantOverlayService::class.java)) != null
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ParticipantOverlayService::class.java)) }
        }
    }
}
