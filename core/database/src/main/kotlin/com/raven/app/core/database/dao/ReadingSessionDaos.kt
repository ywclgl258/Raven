package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import kotlinx.coroutines.flow.Flow

/** Novel bookmarks / highlights / notes. */
@Dao
interface NovelAnnotationDao {
    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY chapter_index ASC, block_index ASC, start_offset ASC, created_at ASC")
    fun observeForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>>

    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY chapter_index ASC, block_index ASC, start_offset ASC, created_at ASC")
    suspend fun getForBook(siteId: String, mediaId: String): List<NovelAnnotationEntity>

    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY created_at DESC")
    fun observeRecentForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>>

    @Query("SELECT * FROM novel_annotations ORDER BY created_at DESC")
    suspend fun getAll(): List<NovelAnnotationEntity>

    /**
     * `@Upsert` with an auto-generated id cannot return the new row id: without an input id it
     * falls back to `INSERT OR IGNORE` and resolves to `-1`. `@Insert` uses ABORT for new rows
     * and REPLACE for existing ids, which both returns ids and lets annotation edits overwrite.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: NovelAnnotationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<NovelAnnotationEntity>)

    @Query("DELETE FROM novel_annotations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM novel_annotations")
    suspend fun deleteAll()
}

/** Raw per-work reading-time aggregate before the repository resolves titles. */
data class ReadingSessionAggregateRow(
    val siteId: String,
    val mediaId: String,
    val totalDurationMs: Long,
    val mediaTitle: String,
)

data class ReadingSessionDailyRow(
    val siteId: String,
    val mediaId: String,
    val mediaKind: String,
    val dayStartMs: Long,
    val durationMs: Long,
    val pagesRead: Int,
)

/** Room-backed aggregate queries. The inherited static queries are the compatibility path. */
@Dao
interface RoomReadingSessionDao : ReadingSessionDao {
    @RawQuery(observedEntities = [ReadingSessionEntity::class])
    fun observeTotal(query: SupportSQLiteQuery): Flow<Long>

    @RawQuery(observedEntities = [ReadingSessionEntity::class])
    fun observeTop(query: SupportSQLiteQuery): Flow<List<ReadingSessionAggregateRow>>

    @RawQuery(observedEntities = [ReadingSessionEntity::class])
    fun observeDaily(query: SupportSQLiteQuery): Flow<List<ReadingSessionDailyRow>>
}

/** Reading-time sessions. */
@Dao
interface ReadingSessionDao {
    @Insert
    suspend fun insert(entity: ReadingSessionEntity): Long

    @Query("SELECT COALESCE(SUM(duration_ms), 0) FROM reading_sessions WHERE :kind IS NULL OR media_kind = :kind")
    fun observeTotalDurationMs(kind: String?): Flow<Long>

    @Query(
        """
        SELECT site_id AS siteId, media_id AS mediaId, SUM(duration_ms) AS totalDurationMs,
               COALESCE(
                   (SELECT latest.media_title FROM reading_sessions AS latest
                    WHERE latest.site_id = reading_sessions.site_id
                      AND latest.media_id = reading_sessions.media_id
                      AND (:kind IS NULL OR latest.media_kind = :kind)
                      AND latest.started_at >= :since
                      AND latest.media_title <> ''
                    ORDER BY latest.started_at DESC, latest.id DESC
                    LIMIT 1),
                   ''
               ) AS mediaTitle
        FROM reading_sessions
        WHERE (:kind IS NULL OR media_kind = :kind) AND started_at >= :since
        GROUP BY site_id, media_id
        ORDER BY totalDurationMs DESC
        LIMIT :limit
        """,
    )
    fun observeTopBooks(kind: String?, limit: Int, since: Long = 0L): Flow<List<ReadingSessionAggregateRow>>

    @Query(
        """
        SELECT site_id AS siteId, media_id AS mediaId, media_kind AS mediaKind,
               ((started_at / :dayMillis) * :dayMillis) AS dayStartMs,
               COALESCE(SUM(duration_ms), 0) AS durationMs,
               COALESCE(SUM(pages_read), 0) AS pagesRead
        FROM reading_sessions
        WHERE media_kind IN ('COMIC', 'NOVEL') AND started_at >= :since
        GROUP BY site_id, media_id, media_kind, dayStartMs
        ORDER BY dayStartMs ASC, site_id ASC, media_id ASC
        """,
    )
    fun observeDailyReading(since: Long, dayMillis: Long): Flow<List<ReadingSessionDailyRow>>

    @Query("SELECT * FROM reading_sessions ORDER BY started_at DESC")
    suspend fun getAll(): List<ReadingSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ReadingSessionEntity>)

    @Query("DELETE FROM reading_sessions")
    suspend fun deleteAll()
}
