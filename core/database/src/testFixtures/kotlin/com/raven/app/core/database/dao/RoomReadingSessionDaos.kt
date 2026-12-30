package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.entity.RoomNovelAnnotationEntity
import com.raven.app.core.database.entity.RoomReadingSessionEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomNovelAnnotationDao : NovelAnnotationDao {
    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY chapter_index ASC, block_index ASC, start_offset ASC, created_at ASC")
    fun roomObserveForBook(siteId: String, mediaId: String): Flow<List<RoomNovelAnnotationEntity>>

    override fun observeForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>> =
        roomObserveForBook(siteId, mediaId).map { rows -> rows.map(RoomNovelAnnotationEntity::toRecord) }

    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY chapter_index ASC, block_index ASC, start_offset ASC, created_at ASC")
    suspend fun roomGetForBook(siteId: String, mediaId: String): List<RoomNovelAnnotationEntity>

    override suspend fun getForBook(siteId: String, mediaId: String): List<NovelAnnotationEntity> =
        roomGetForBook(siteId, mediaId).map(RoomNovelAnnotationEntity::toRecord)

    @Query("SELECT * FROM novel_annotations WHERE site_id = :siteId AND media_id = :mediaId ORDER BY created_at DESC")
    fun roomObserveRecentForBook(siteId: String, mediaId: String): Flow<List<RoomNovelAnnotationEntity>>

    override fun observeRecentForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>> =
        roomObserveRecentForBook(siteId, mediaId).map { rows -> rows.map(RoomNovelAnnotationEntity::toRecord) }

    @Query("SELECT * FROM novel_annotations ORDER BY created_at DESC")
    suspend fun roomGetAll(): List<RoomNovelAnnotationEntity>

    override suspend fun getAll(): List<NovelAnnotationEntity> =
        roomGetAll().map(RoomNovelAnnotationEntity::toRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun roomUpsert(entity: RoomNovelAnnotationEntity): Long

    override suspend fun upsert(entity: NovelAnnotationEntity): Long =
        roomUpsert(entity.toRoomRow())

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun roomUpsertAll(entities: List<RoomNovelAnnotationEntity>)

    override suspend fun upsertAll(entities: List<NovelAnnotationEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM novel_annotations WHERE id = :id")
    override suspend fun deleteById(id: Long)

    @Query("DELETE FROM novel_annotations")
    override suspend fun deleteAll()
}

@Dao
interface RoomReadingSessionDao : ReadingSessionDao {
    @Insert
    suspend fun roomInsert(entity: RoomReadingSessionEntity): Long

    override suspend fun insert(entity: ReadingSessionEntity): Long =
        roomInsert(entity.toRoomRow())

    @Query("SELECT COALESCE(SUM(duration_ms), 0) FROM reading_sessions WHERE :kind IS NULL OR media_kind = :kind")
    override fun observeTotalDurationMs(kind: String?): Flow<Long>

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
    override fun observeTopBooks(kind: String?, limit: Int, since: Long): Flow<List<ReadingSessionAggregateRow>>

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
    override fun observeDailyReading(since: Long, dayMillis: Long): Flow<List<ReadingSessionDailyRow>>

    @Query("SELECT * FROM reading_sessions ORDER BY started_at DESC")
    suspend fun roomGetAll(): List<RoomReadingSessionEntity>

    override suspend fun getAll(): List<ReadingSessionEntity> =
        roomGetAll().map(RoomReadingSessionEntity::toRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun roomUpsertAll(entities: List<RoomReadingSessionEntity>)

    override suspend fun upsertAll(entities: List<ReadingSessionEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM reading_sessions")
    override suspend fun deleteAll()
}
