package com.meetingnotes.app.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.meetingnotes.app.MainActivity
import com.meetingnotes.app.R
import com.meetingnotes.app.service.RecordingService
import com.meetingnotes.app.service.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Quick Settings tile: tap opens the app when idle, and stops/resumes an active
 * recording. Starting a microphone foreground service from the Quick Settings
 * shade is blocked by background-start restrictions on newer Android versions,
 * so recording is started from the foreground app instead.
 */
class RecordTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main).apply {
            launch {
                RecordingState.flow
                    .map { it.isRecording to it.isPaused }
                    .distinctUntilChanged()
                    .collect { updateTile() }
            }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val state = RecordingState.flow.value
        if (!state.isRecording) {
            openApp()
            return
        }
        try {
            when {
                state.isPaused -> RecordingService.resume(this)
                else -> RecordingService.stop(this)
            }
        } catch (_: Throwable) {
            openApp()
        }
        updateTile()
    }

    private fun openApp() {
        runCatching {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pending)
            } else {
                startActivityAndCollapseLegacy(intent)
            }
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startActivityAndCollapseLegacy(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val state = RecordingState.flow.value
        tile.label = getString(R.string.app_name)
        tile.subtitle = when {
            !state.isRecording -> "Tap to open"
            state.isPaused -> "Paused — tap to resume"
            else -> "Recording — tap to stop"
        }
        tile.state = if (state.isRecording && !state.isPaused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_notes)
        tile.contentDescription = tile.subtitle?.toString() ?: tile.label
        tile.updateTile()
    }
}
