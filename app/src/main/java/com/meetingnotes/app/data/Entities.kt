package com.meetingnotes.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "meetings")
data class MeetingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** User-renamed title (highest priority in UI). */
    val title: String? = null,
    /** AI-generated title from final minutes (never overwrites a manual [title]). */
    val aiTitle: String? = null,
    val createdAt: Long,
    val endedAt: Long? = null,
    val durationMs: Long = 0,
    val audioPath: String? = null,
    /** RECORDING, RECORDED, SUMMARIZING, DONE, FAILED */
    val status: String = "RECORDED",
    /** NATIVE or OWL_IMPORT */
    val source: String = "NATIVE",
    val engine: String? = null,
    /** Minutes template (enum name) actually used for this meeting; null = follow Settings/auto-detect. */
    val template: String? = null,
)

@Entity(
    tableName = "segments",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    val seq: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** Diarisation label ("Speaker 1", …) assigned post-stop; null until identified. */
    val speaker: String? = null,
)

@Entity(
    tableName = "summaries",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class SummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    /** ROLLING, FINAL, IMPORTED */
    val kind: String,
    val markdown: String,
    val json: String? = null,
    val createdAt: Long,
)

/** One live contribution from the AI participant during a meeting. */
@Entity(
    tableName = "participant_events",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class ParticipantEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    val seq: Int,
    /** Offset into the recording when the contribution was made. */
    val offsetMs: Long,
    /** POINT, QUESTION, SUGGESTION, ACTION */
    val kind: String,
    val title: String? = null,
    val body: String,
    /** For QUESTION events: the AI's answer. */
    val answer: String? = null,
    /** Web query used to ground this event (shown in UI, never spoken); null when no search ran. */
    val searchQuery: String? = null,
    /** JSON array of SearchSource {title,url,snippet} backing the answer; null when none. */
    val searchSourcesJson: String? = null,
    val createdAt: Long,
)

/** One auto-generated chapter marker for a meeting. */
@Entity(
    tableName = "chapters",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    val seq: Int,
    val title: String,
    val startMs: Long,
)

/** One full-text segment hit, joined with its meeting for display/routing. */
data class SegmentSearchHit(
    val segmentId: Long,
    val meetingId: Long,
    val startMs: Long,
    val text: String,
    val meetingTitle: String?,
    val meetingAiTitle: String?,
    val meetingCreatedAt: Long,
)

/** One tracked action item parsed from a meeting's final minutes. */
@Entity(
    tableName = "action_items",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class ActionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    val seq: Int,
    val task: String,
    val owner: String? = null,
    /** Free-text due as stated in the meeting (parsed leniently only for grouping). */
    val due: String? = null,
    val done: Boolean = false,
    val createdAt: Long,
)

/** Action item joined with its meeting headline for the Action-items screen. */
data class ActionItemRow(
    val id: Long,
    val meetingId: Long,
    val seq: Int,
    val task: String,
    val owner: String?,
    val due: String?,
    val done: Boolean,
    val createdAt: Long,
    val meetingTitle: String?,
    val meetingAiTitle: String?,
    val meetingCreatedAt: Long,
)

/** One pre-meeting talking point and whether/when the conversation covered it. */
@Entity(
    tableName = "meeting_points",
    foreignKeys = [ForeignKey(
        entity = MeetingEntity::class, parentColumns = ["id"],
        childColumns = ["meetingId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("meetingId")],
)
data class MeetingPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meetingId: Long,
    val seq: Int,
    val text: String,
    /** Offset (ms) when coverage was first detected; null = not covered yet. */
    val coveredOffsetMs: Long? = null,
)

@Dao
interface MeetingDao {
    @Query("SELECT * FROM meetings ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<MeetingEntity>>

    @Query("SELECT * FROM meetings WHERE id = :id")
    fun observeById(id: Long): Flow<MeetingEntity?>

    @Query("SELECT * FROM meetings WHERE id = :id")
    suspend fun getById(id: Long): MeetingEntity?

    @Insert
    suspend fun insert(meeting: MeetingEntity): Long

    /** At process start no recording can be live yet: any RECORDING row is stale (service was killed). */
    @Query("UPDATE meetings SET status = 'RECORDED', endedAt = COALESCE(endedAt, createdAt) WHERE status = 'RECORDING'")
    suspend fun healStaleRecordings()

    @Update
    suspend fun update(meeting: MeetingEntity)

    @Query("DELETE FROM meetings WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM meetings WHERE audioPath IS NULL")
    suspend fun getMeetingsWithoutAudio(): List<MeetingEntity>

    @Query("SELECT * FROM meetings ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestMeeting(): MeetingEntity?

    @Query("SELECT COUNT(*) FROM meetings WHERE createdAt = :createdAt AND source = :source")
    suspend fun countByCreatedAt(createdAt: Long, source: String): Int

    @Query("SELECT * FROM segments WHERE meetingId = :meetingId ORDER BY seq ASC")
    fun observeSegments(meetingId: Long): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE meetingId = :meetingId ORDER BY seq ASC")
    suspend fun getSegments(meetingId: Long): List<SegmentEntity>

    @Insert
    suspend fun insertSegments(segments: List<SegmentEntity>)

    @Query("UPDATE segments SET speaker = :speaker WHERE id = :segmentId")
    suspend fun updateSegmentSpeaker(segmentId: Long, speaker: String)

    @Transaction
    suspend fun updateSegmentSpeakers(updates: Map<Long, String>) {
        for ((segmentId, speaker) in updates) {
            updateSegmentSpeaker(segmentId, speaker)
        }
    }

    @Query("SELECT * FROM summaries WHERE meetingId = :meetingId ORDER BY createdAt DESC")
    fun observeSummaries(meetingId: Long): Flow<List<SummaryEntity>>

    @Query("SELECT * FROM summaries WHERE meetingId = :meetingId AND kind = 'FINAL' ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestFinal(meetingId: Long): SummaryEntity?

    @Query("SELECT * FROM summaries WHERE meetingId = :meetingId AND kind IN ('ROLLING','FINAL') ORDER BY createdAt ASC")
    suspend fun getRollingAndFinal(meetingId: Long): List<SummaryEntity>

    @Insert
    suspend fun insertSummary(summary: SummaryEntity): Long

    @Query("SELECT * FROM participant_events WHERE meetingId = :meetingId ORDER BY seq ASC")
    fun observeParticipantEvents(meetingId: Long): Flow<List<ParticipantEventEntity>>

    @Query("SELECT * FROM participant_events WHERE meetingId = :meetingId ORDER BY seq ASC")
    suspend fun getParticipantEvents(meetingId: Long): List<ParticipantEventEntity>

    @Insert
    suspend fun insertParticipantEvents(events: List<ParticipantEventEntity>)

    @Query("SELECT * FROM chapters WHERE meetingId = :meetingId ORDER BY seq ASC")
    fun observeChapters(meetingId: Long): Flow<List<ChapterEntity>>

    @Query("DELETE FROM chapters WHERE meetingId = :meetingId")
    suspend fun deleteChapters(meetingId: Long)

    @Insert
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Transaction
    suspend fun replaceChapters(meetingId: Long, chapters: List<ChapterEntity>) {
        deleteChapters(meetingId)
        if (chapters.isNotEmpty()) insertChapters(chapters)
    }

    /** Full-text segment search (LIKE; caller escapes %, _ and ! and we ESCAPE '!'). */
    @Query(
        "SELECT s.id AS segmentId, s.meetingId AS meetingId, s.startMs AS startMs, s.text AS text, " +
            "m.title AS meetingTitle, m.aiTitle AS meetingAiTitle, m.createdAt AS meetingCreatedAt " +
            "FROM segments s JOIN meetings m ON m.id = s.meetingId " +
            "WHERE s.text LIKE '%' || :query || '%' ESCAPE '!' " +
            "ORDER BY m.createdAt DESC, s.seq ASC LIMIT 50"
    )
    suspend fun searchSegments(query: String): List<SegmentSearchHit>

    @Query("SELECT * FROM meetings WHERE status = 'DONE'")
    suspend fun getDoneMeetings(): List<MeetingEntity>

    @Query("SELECT COUNT(*) FROM action_items WHERE meetingId = :meetingId")
    suspend fun countActionItems(meetingId: Long): Int

    @Query("DELETE FROM action_items WHERE meetingId = :meetingId")
    suspend fun deleteActionItems(meetingId: Long)

    @Insert
    suspend fun insertActionItems(items: List<ActionItemEntity>)

    @Transaction
    suspend fun replaceActionItems(meetingId: Long, items: List<ActionItemEntity>) {
        deleteActionItems(meetingId)
        if (items.isNotEmpty()) insertActionItems(items)
    }

    @Update
    suspend fun updateActionItem(item: ActionItemEntity)

    @Query(
        "SELECT a.id AS id, a.meetingId AS meetingId, a.seq AS seq, a.task AS task, a.owner AS owner, " +
            "a.due AS due, a.done AS done, a.createdAt AS createdAt, " +
            "m.title AS meetingTitle, m.aiTitle AS meetingAiTitle, m.createdAt AS meetingCreatedAt " +
            "FROM action_items a JOIN meetings m ON m.id = a.meetingId " +
            "ORDER BY a.done ASC, m.createdAt DESC, a.seq ASC"
    )
    fun observeActionItemsWithMeeting(): Flow<List<ActionItemRow>>

    @Query("SELECT * FROM meeting_points WHERE meetingId = :meetingId ORDER BY seq ASC")
    fun observePoints(meetingId: Long): Flow<List<MeetingPointEntity>>

    @Query("SELECT * FROM meeting_points WHERE meetingId = :meetingId ORDER BY seq ASC")
    suspend fun getPoints(meetingId: Long): List<MeetingPointEntity>

    @Insert
    suspend fun insertPoints(points: List<MeetingPointEntity>)

    @Query("UPDATE meeting_points SET coveredOffsetMs = :offsetMs WHERE id = :pointId AND coveredOffsetMs IS NULL")
    suspend fun markPointCovered(pointId: Long, offsetMs: Long)
}

@Database(
    entities = [
        MeetingEntity::class,
        SegmentEntity::class,
        SummaryEntity::class,
        ParticipantEventEntity::class,
        ChapterEntity::class,
        ActionItemEntity::class,
        MeetingPointEntity::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class MeetingDatabase : RoomDatabase() {
    abstract fun meetingDao(): MeetingDao

    companion object {
        /** v1 → v2: add participant_events. Keeps existing meetings/audio intact. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `participant_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`meetingId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, `offsetMs` INTEGER NOT NULL, " +
                        "`kind` TEXT NOT NULL, `title` TEXT, `body` TEXT NOT NULL, `answer` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, FOREIGN KEY(`meetingId`) REFERENCES `meetings`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_participant_events_meetingId` " +
                        "ON `participant_events` (`meetingId`)"
                )
            }
        }

        /** v2 → v3: AI title column + chapters table. Keeps existing meetings/audio intact. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE meetings ADD COLUMN aiTitle TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chapters` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`meetingId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, `title` TEXT NOT NULL, " +
                        "`startMs` INTEGER NOT NULL, FOREIGN KEY(`meetingId`) REFERENCES `meetings`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chapters_meetingId` ON `chapters` (`meetingId`)"
                )
            }
        }

        /** v3 → v4: tracked action items. Existing meetings preserved (backfilled at startup). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `action_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`meetingId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, `task` TEXT NOT NULL, `owner` TEXT, " +
                        "`due` TEXT, `done` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`meetingId`) REFERENCES `meetings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_action_items_meetingId` ON `action_items` (`meetingId`)"
                )
            }
        }

        /** v4 → v5: pre-meeting talking points with coverage tracking. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `meeting_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`meetingId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, `text` TEXT NOT NULL, " +
                        "`coveredOffsetMs` INTEGER, FOREIGN KEY(`meetingId`) REFERENCES `meetings`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_meeting_points_meetingId` ON `meeting_points` (`meetingId`)"
                )
            }
        }

        /** v5 → v6: per-segment speaker label from post-stop diarisation. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN speaker TEXT")
            }
        }

        /** v6 → v7: per-meeting minutes template + Galadriel web-search query display. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE meetings ADD COLUMN template TEXT")
                db.execSQL("ALTER TABLE participant_events ADD COLUMN searchQuery TEXT")
            }
        }

        /** v7 → v8: persist numbered, clickable web sources under Galadriel answers. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE participant_events ADD COLUMN searchSourcesJson TEXT")
            }
        }
    }
}
