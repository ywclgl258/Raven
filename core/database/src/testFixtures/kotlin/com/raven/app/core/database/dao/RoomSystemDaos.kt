package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.RoomBrowsePositionEntity
import com.raven.app.core.database.entity.RoomPlaybackPreferencesEntity
import com.raven.app.core.database.entity.RoomReaderPreferencesEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomPlaybackPreferencesDao : PlaybackPreferencesDao {
    @Query("SELECT * FROM playback_preferences WHERE site_id = :siteId")
    fun roomObserveBySite(siteId: String): Flow<RoomPlaybackPreferencesEntity?>

    override fun observeBySite(siteId: String): Flow<PlaybackPreferencesEntity?> =
        roomObserveBySite(siteId).map { it?.toRecord() }

    @Query("SELECT * FROM playback_preferences")
    fun roomObserveAll(): Flow<List<RoomPlaybackPreferencesEntity>>

    override fun observeAll(): Flow<List<PlaybackPreferencesEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomPlaybackPreferencesEntity::toRecord) }

    @Query("SELECT * FROM playback_preferences WHERE site_id = :siteId")
    suspend fun roomGetBySite(siteId: String): RoomPlaybackPreferencesEntity?

    override suspend fun getBySite(siteId: String): PlaybackPreferencesEntity? =
        roomGetBySite(siteId)?.toRecord()

    @Query("SELECT * FROM playback_preferences")
    suspend fun roomGetAll(): List<RoomPlaybackPreferencesEntity>

    override suspend fun getAll(): List<PlaybackPreferencesEntity> =
        roomGetAll().map(RoomPlaybackPreferencesEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomPlaybackPreferencesEntity)

    override suspend fun upsert(entity: PlaybackPreferencesEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomPlaybackPreferencesEntity>)

    override suspend fun upsertAll(entities: List<PlaybackPreferencesEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM playback_preferences WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM playback_preferences")
    override suspend fun deleteAll()
}

@Dao
interface RoomReaderPreferencesDao : ReaderPreferencesDao {
    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    fun roomObserve(siteId: String, mediaId: String): Flow<RoomReaderPreferencesEntity?>

    override fun observe(siteId: String, mediaId: String): Flow<ReaderPreferencesEntity?> =
        roomObserve(siteId, mediaId).map { it?.toRecord() }

    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId")
    fun roomObserveBySite(siteId: String): Flow<List<RoomReaderPreferencesEntity>>

    override fun observeBySite(siteId: String): Flow<List<ReaderPreferencesEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomReaderPreferencesEntity::toRecord) }

    @Query("SELECT * FROM reader_preferences")
    fun roomObserveAll(): Flow<List<RoomReaderPreferencesEntity>>

    override fun observeAll(): Flow<List<ReaderPreferencesEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomReaderPreferencesEntity::toRecord) }

    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGet(siteId: String, mediaId: String): RoomReaderPreferencesEntity?

    override suspend fun get(siteId: String, mediaId: String): ReaderPreferencesEntity? =
        roomGet(siteId, mediaId)?.toRecord()

    @Transaction
    override suspend fun getEffective(siteId: String, mediaId: String): ReaderPreferencesEntity? =
        super<ReaderPreferencesDao>.getEffective(siteId, mediaId)

    @Query("SELECT * FROM reader_preferences")
    suspend fun roomGetAll(): List<RoomReaderPreferencesEntity>

    override suspend fun getAll(): List<ReaderPreferencesEntity> =
        roomGetAll().map(RoomReaderPreferencesEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomReaderPreferencesEntity)

    override suspend fun upsert(entity: ReaderPreferencesEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomReaderPreferencesEntity>)

    override suspend fun upsertAll(entities: List<ReaderPreferencesEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM reader_preferences WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM reader_preferences")
    override suspend fun deleteAll()
}

@Dao
interface RoomBrowsePositionDao : BrowsePositionDao {
    @Query("SELECT * FROM browse_positions WHERE position_key = :positionKey")
    fun roomObserveByKey(positionKey: String): Flow<RoomBrowsePositionEntity?>

    override fun observeByKey(positionKey: String): Flow<BrowsePositionEntity?> =
        roomObserveByKey(positionKey).map { it?.toRecord() }

    @Query("SELECT * FROM browse_positions ORDER BY updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomBrowsePositionEntity>>

    override fun observeAll(): Flow<List<BrowsePositionEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomBrowsePositionEntity::toRecord) }

    @Query("SELECT * FROM browse_positions WHERE position_key = :positionKey")
    suspend fun roomGetByKey(positionKey: String): RoomBrowsePositionEntity?

    override suspend fun getByKey(positionKey: String): BrowsePositionEntity? =
        roomGetByKey(positionKey)?.toRecord()

    @Query("SELECT * FROM browse_positions ORDER BY updated_at DESC")
    suspend fun roomGetAll(): List<RoomBrowsePositionEntity>

    override suspend fun getAll(): List<BrowsePositionEntity> =
        roomGetAll().map(RoomBrowsePositionEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomBrowsePositionEntity)

    override suspend fun upsert(entity: BrowsePositionEntity) =
        roomUpsert(entity.toRoomRow())

    @Query("DELETE FROM browse_positions WHERE position_key = :positionKey")
    override suspend fun deleteByKey(positionKey: String)

    @Query("DELETE FROM browse_positions WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM browse_positions")
    override suspend fun deleteAll()

    @Query(
        """
        DELETE FROM browse_positions
        WHERE position_key IN (
            SELECT position_key FROM browse_positions
            WHERE site_id = :siteId
            ORDER BY updated_at DESC, position_key ASC
            LIMIT -1 OFFSET :limit
        )
        """,
    )
    override suspend fun pruneBySite(siteId: String, limit: Int)
}
