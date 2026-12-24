package com.meetingnotes.app

import android.app.Application
import androidx.room.Room
import com.meetingnotes.app.audio.WavUtil
import com.meetingnotes.app.data.ActionItemEntity
import com.meetingnotes.app.data.ApiKeyStore
import com.meetingnotes.app.data.MeetingDatabase
import com.meetingnotes.app.data.SettingsRepository
import com.meetingnotes.app.llm.MinutesData
import com.meetingnotes.app.stt.DiarisationModels
import com.meetingnotes.app.stt.LanguageIdModels
import com.meetingnotes.app.stt.ModelManager
import com.meetingnotes.app.widget.LastMeetingWidget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class MeetingNotesApp : Application() {
    lateinit var database: MeetingDatabase
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var apiKeyStore: ApiKeyStore
        private set
    lateinit var modelManager: ModelManager
        private set
    val diarisationModels: DiarisationModels by lazy { DiarisationModels(this) }
    val languageIdModels: LanguageIdModels by lazy { LanguageIdModels(this) }

    private val startupRecovery = CompletableDeferred<Unit>()

    /** Process-lifetime scope for work that must outlive an activity or service instance. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun awaitStartupRecovery() {
        startupRecovery.await()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        database = Room.databaseBuilder(this, MeetingDatabase::class.java, "meetings.db")
            .addMigrations(
                MeetingDatabase.MIGRATION_1_2,
                MeetingDatabase.MIGRATION_2_3,
                MeetingDatabase.MIGRATION_3_4,
                MeetingDatabase.MIGRATION_4_5,
                MeetingDatabase.MIGRATION_5_6,
                MeetingDatabase.MIGRATION_6_7,
                MeetingDatabase.MIGRATION_7_8,
            )
            .build()
        settings = SettingsRepository(this)
        apiKeyStore = ApiKeyStore(this)
        modelManager = ModelManager(this)
        // Heal meetings left in RECORDING by a killed service (new process => nothing is recording yet),
        // purge stale export/share caches, and re-attach orphaned audio files whose DB row lost its path.
        applicationScope.launch {
            try {
                runCatching {
                    purgeCacheDir("shared")
                    purgeCacheDir("clips")

                    val dao = database.meetingDao()
                    dao.healStaleRecordings()
                    val dir = File(filesDir, "meetings")
                    if (dir.isDirectory) {
                        dao.getMeetingsWithoutAudio().forEach { meeting ->
                            val m4a = File(dir, "meeting-${meeting.id}.m4a")
                            val wav = File(dir, "meeting-${meeting.id}.wav")
                            val chosen = when {
                                m4a.exists() && m4a.length() > 1_000 -> m4a
                                wav.exists() && wav.length() > WavUtil.HEADER_BYTES -> wav
                                else -> null
                            }
                            if (chosen != null) {
                                val estDuration = if (meeting.durationMs > 0) {
                                    meeting.durationMs
                                } else if (chosen == wav) {
                                    WavUtil.wavDurationMs((chosen.length() - WavUtil.HEADER_BYTES).coerceAtLeast(0L))
                                } else {
                                    meeting.durationMs
                                }
                                dao.update(meeting.copy(audioPath = chosen.absolutePath, durationMs = estDuration))
                            }
                        }
                    }
                    // Action-items backfill (idempotent): DONE meetings from before 1.6.0
                    // get their stored final-minutes JSON parsed into tracked rows once.
                    dao.getDoneMeetings().forEach { meeting ->
                        if (dao.countActionItems(meeting.id) == 0) {
                            val json = dao.latestFinal(meeting.id)?.json ?: return@forEach
                            val parsed = runCatching { MinutesData.fromModelText(json) }.getOrNull() ?: return@forEach
                            if (parsed.actionItems.isNotEmpty()) {
                                dao.replaceActionItems(
                                    meeting.id,
                                    parsed.actionItems.mapIndexed { idx, item ->
                                        ActionItemEntity(
                                            meetingId = meeting.id, seq = idx, task = item.task,
                                            owner = item.owner, due = item.due,
                                            createdAt = System.currentTimeMillis(),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    LastMeetingWidget.updateAll(this@MeetingNotesApp)
                }
            } finally {
                startupRecovery.complete(Unit)
            }
        }
    }

    private fun purgeCacheDir(name: String) {
        runCatching {
            val dir = File(cacheDir, name)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    if (child.isDirectory) child.deleteRecursively() else child.delete()
                }
            }
        }
    }

    companion object {
        lateinit var instance: MeetingNotesApp
            private set
    }
}
