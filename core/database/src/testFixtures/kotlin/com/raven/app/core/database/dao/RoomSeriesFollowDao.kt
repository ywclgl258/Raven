package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.RoomSeriesFollowEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomSeriesFollowDao : SeriesFollowDao {
    @Query("SELECT * FROM series_follows ORDER BY created_at DESC")
    fun roomObserveAll(): Flow<List<RoomSeriesFollowEntity>>

    override fun observeAll(): Flow<List<SeriesFollowEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomSeriesFollowEntity::toRecord) }

    @Query("SELECT * FROM series_follows WHERE site_id = :siteId ORDER BY created_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomSeriesFollowEntity>>

    override fun observeBySite(siteId: String): Flow<List<SeriesFollowEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomSeriesFollowEntity::toRecord) }

    @Query("SELECT * FROM series_follows WHERE site_id = :siteId AND series_id = :seriesId")
    suspend fun roomGetOne(siteId: String, seriesId: String): RoomSeriesFollowEntity?

    override suspend fun getOne(siteId: String, seriesId: String): SeriesFollowEntity? =
        roomGetOne(siteId, seriesId)?.toRecord()

    @Query("SELECT * FROM series_follows ORDER BY created_at DESC")
    suspend fun roomGetAll(): List<RoomSeriesFollowEntity>

    override suspend fun getAll(): List<SeriesFollowEntity> =
        roomGetAll().map(RoomSeriesFollowEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomSeriesFollowEntity)

    override suspend fun upsert(entity: SeriesFollowEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomSeriesFollowEntity>)

    override suspend fun upsertAll(entities: List<SeriesFollowEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("UPDATE series_follows SET seen_chapter_ids = :seenChapterIds WHERE site_id = :siteId AND series_id = :seriesId")
    override suspend fun updateSeen(siteId: String, seriesId: String, seenChapterIds: List<String>)

    @Query("UPDATE series_follows SET last_checked_at = :lastCheckedAt WHERE site_id = :siteId AND series_id = :seriesId")
    override suspend fun updateLastChecked(siteId: String, seriesId: String, lastCheckedAt: Long)

    @Transaction
    override suspend fun setAutoDownload(siteId: String, seriesId: String, autoDownload: Boolean) =
        super<SeriesFollowDao>.setAutoDownload(siteId, seriesId, autoDownload)

    @Query("DELETE FROM series_follows WHERE site_id = :siteId AND series_id = :seriesId")
    override suspend fun delete(siteId: String, seriesId: String)

    @Query("DELETE FROM series_follows WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM series_follows")
    override suspend fun deleteAll()
}
