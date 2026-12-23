package com.meetingnotes.app.widget

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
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
 * Quick Settings tile: one tap toggles recording (start/stop/resume).
 * Tile state tracks the live recording state while the panel is open.
 * If RECORD_AUDIO permission is missing or the platform refuses a foreground-service
 * start from the tile, we open the app so the user can grant permission / tap record.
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
            val hasMic = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) {
                openApp()
                return
            }
        }
        try {
            when {
                !state.isRecording -> RecordingService.start(this)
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
            !state.isRecording -> "Tap to record"
            state.isPaused -> "Paused — tap to resume"
            else -> "Recording — tap to stop"
        }
        tile.state = if (state.isRecording && !state.isPaused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_mic_notification)
        tile.contentDescription = tile.subtitle?.toString() ?: tile.label
        tile.updateTile()
    }
}
