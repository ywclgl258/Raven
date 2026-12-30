package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.RoomReadingProgressEntity
import com.raven.app.core.database.entity.RoomWatchProgressEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomWatchProgressDao : WatchProgressDao {
    @Query("SELECT * FROM watch_progress ORDER BY updated_at DESC LIMIT :limit")
    fun roomObserveRecent(limit: Int): Flow<List<RoomWatchProgressEntity>>

    override fun observeRecent(limit: Int): Flow<List<WatchProgressEntity>> =
        roomObserveRecent(limit).map { rows -> rows.map(RoomWatchProgressEntity::toRecord) }

    @Query("SELECT * FROM watch_progress ORDER BY updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomWatchProgressEntity>>

    override fun observeAll(): Flow<List<WatchProgressEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomWatchProgressEntity::toRecord) }

    @Query("SELECT * FROM watch_progress WHERE site_id = :siteId ORDER BY updated_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomWatchProgressEntity>>

    override fun observeBySite(siteId: String): Flow<List<WatchProgressEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomWatchProgressEntity::toRecord) }

    @Query("SELECT * FROM watch_progress WHERE site_id = :siteId AND media_id = :mediaId")
    fun roomObserveOne(siteId: String, mediaId: String): Flow<RoomWatchProgressEntity?>

    override fun observeOne(siteId: String, mediaId: String): Flow<WatchProgressEntity?> =
        roomObserveOne(siteId, mediaId).map { it?.toRecord() }

    @Query("SELECT * FROM watch_progress WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGetOne(siteId: String, mediaId: String): RoomWatchProgressEntity?

    override suspend fun getOne(siteId: String, mediaId: String): WatchProgressEntity? =
        roomGetOne(siteId, mediaId)?.toRecord()

    @Query("SELECT * FROM watch_progress ORDER BY updated_at DESC")
    suspend fun roomGetAll(): List<RoomWatchProgressEntity>

    override suspend fun getAll(): List<WatchProgressEntity> =
        roomGetAll().map(RoomWatchProgressEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomWatchProgressEntity)

    override suspend fun upsert(entity: WatchProgressEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomWatchProgressEntity>)

    override suspend fun upsertAll(entities: List<WatchProgressEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM watch_progress WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM watch_progress WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM watch_progress")
    override suspend fun deleteAll()

    @Query(
        """
        DELETE FROM watch_progress
        WHERE site_id = :siteId
          AND media_id NOT IN (
            SELECT media_id FROM watch_progress
            WHERE site_id = :siteId
            ORDER BY updated_at DESC
            LIMIT :limit
          )
        """,
    )
    override suspend fun pruneSite(siteId: String, limit: Int)
}

@Dao
interface RoomReadingProgressDao : ReadingProgressDao {
    @Query("SELECT * FROM reading_progress ORDER BY updated_at DESC LIMIT :limit")
    fun roomObserveRecent(limit: Int): Flow<List<RoomReadingProgressEntity>>

    override fun observeRecent(limit: Int): Flow<List<ReadingProgressEntity>> =
        roomObserveRecent(limit).map { rows -> rows.map(RoomReadingProgressEntity::toRecord) }

    @Query("SELECT * FROM reading_progress ORDER BY updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomReadingProgressEntity>>

    override fun observeAll(): Flow<List<ReadingProgressEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomReadingProgressEntity::toRecord) }

    @Query("SELECT * FROM reading_progress WHERE site_id = :siteId ORDER BY updated_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomReadingProgressEntity>>

    override fun observeBySite(siteId: String): Flow<List<ReadingProgressEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomReadingProgressEntity::toRecord) }

    @Query("SELECT * FROM reading_progress WHERE site_id = :siteId AND media_id = :mediaId")
    fun roomObserveOne(siteId: String, mediaId: String): Flow<RoomReadingProgressEntity?>

    override fun observeOne(siteId: String, mediaId: String): Flow<ReadingProgressEntity?> =
        roomObserveOne(siteId, mediaId).map { it?.toRecord() }

    @Query("SELECT * FROM reading_progress WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGetOne(siteId: String, mediaId: String): RoomReadingProgressEntity?

    override suspend fun getOne(siteId: String, mediaId: String): ReadingProgressEntity? =
        roomGetOne(siteId, mediaId)?.toRecord()

    @Query("SELECT * FROM reading_progress ORDER BY updated_at DESC")
    suspend fun roomGetAll(): List<RoomReadingProgressEntity>

    override suspend fun getAll(): List<ReadingProgressEntity> =
        roomGetAll().map(RoomReadingProgressEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomReadingProgressEntity)

    override suspend fun upsert(entity: ReadingProgressEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomReadingProgressEntity>)

    override suspend fun upsertAll(entities: List<ReadingProgressEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM reading_progress WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM reading_progress WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM reading_progress")
    override suspend fun deleteAll()

    @Query(
        """
        DELETE FROM reading_progress
        WHERE site_id = :siteId
          AND COALESCE(series_id, media_id) NOT IN (
            SELECT COALESCE(series_id, media_id) AS work_id
            FROM reading_progress
            WHERE site_id = :siteId
            GROUP BY work_id
            ORDER BY MAX(updated_at) DESC, work_id ASC
            LIMIT :limit
          )
        """,
    )
    override suspend fun pruneSite(siteId: String, limit: Int)

    @Query(
        """
        DELETE FROM reading_progress
        WHERE site_id = :siteId
          AND (
            series_id = :workId
            OR (
              series_id IS NULL
              AND (media_id = :workId OR substr(media_id, 1, length(:workId) + 1) = :workId || ':')
            )
          )
        """,
    )
    override suspend fun deleteWork(siteId: String, workId: String)

    @Query(
        """
        UPDATE reading_progress
        SET series_id = :seriesId,
            series_title = COALESCE(series_title, :seriesTitle),
            series_url = COALESCE(series_url, :seriesUrl)
        WHERE site_id = :siteId
          AND media_id IN (:chapterIds)
          AND (series_id IS NULL OR series_id = :seriesId)
          AND (series_id IS NULL OR series_id <> :seriesId
               OR (series_title IS NULL AND :seriesTitle IS NOT NULL)
               OR (series_url IS NULL AND :seriesUrl IS NOT NULL))
        """,
    )
    override suspend fun linkChapters(
        siteId: String,
        seriesId: String,
        seriesTitle: String?,
        seriesUrl: String?,
        chapterIds: List<String>,
    )
}
