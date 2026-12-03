package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaybackPreferencesDao {
    @Query("SELECT * FROM playback_preferences WHERE site_id = :siteId")
    fun observeBySite(siteId: String): Flow<PlaybackPreferencesEntity?>

    @Query("SELECT * FROM playback_preferences")
    fun observeAll(): Flow<List<PlaybackPreferencesEntity>>

    @Query("SELECT * FROM playback_preferences WHERE site_id = :siteId")
    suspend fun getBySite(siteId: String): PlaybackPreferencesEntity?

    @Query("SELECT * FROM playback_preferences")
    suspend fun getAll(): List<PlaybackPreferencesEntity>

    @Upsert
    suspend fun upsert(entity: PlaybackPreferencesEntity)

    @Upsert
    suspend fun upsertAll(entities: List<PlaybackPreferencesEntity>)

    @Query("DELETE FROM playback_preferences WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM playback_preferences")
    suspend fun deleteAll()
}

@Dao
interface ReaderPreferencesDao {
    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    fun observe(siteId: String, mediaId: String): Flow<ReaderPreferencesEntity?>

    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId")
    fun observeBySite(siteId: String): Flow<List<ReaderPreferencesEntity>>

    @Query("SELECT * FROM reader_preferences")
    fun observeAll(): Flow<List<ReaderPreferencesEntity>>

    @Query("SELECT * FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun get(siteId: String, mediaId: String): ReaderPreferencesEntity?

    @Transaction
    suspend fun getEffective(siteId: String, mediaId: String): ReaderPreferencesEntity? =
        get(siteId, mediaId)
            ?: get(siteId, ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            ?: get(ReaderPreferencesEntity.GLOBAL_SITE_ID, ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    @Query("SELECT * FROM reader_preferences")
    suspend fun getAll(): List<ReaderPreferencesEntity>

    @Upsert
    suspend fun upsert(entity: ReaderPreferencesEntity)

    @Upsert
    suspend fun upsertAll(entities: List<ReaderPreferencesEntity>)

    @Query("DELETE FROM reader_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM reader_preferences WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM reader_preferences")
    suspend fun deleteAll()
}

@Dao
interface BrowsePositionDao {
    @Query("SELECT * FROM browse_positions WHERE position_key = :positionKey")
    fun observeByKey(positionKey: String): Flow<BrowsePositionEntity?>

    @Query("SELECT * FROM browse_positions ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<BrowsePositionEntity>>

    @Query("SELECT * FROM browse_positions WHERE position_key = :positionKey")
    suspend fun getByKey(positionKey: String): BrowsePositionEntity?

    @Query("SELECT * FROM browse_positions ORDER BY updated_at DESC")
    suspend fun getAll(): List<BrowsePositionEntity>

    @Upsert
    suspend fun upsert(entity: BrowsePositionEntity)

    @Query("DELETE FROM browse_positions WHERE position_key = :positionKey")
    suspend fun deleteByKey(positionKey: String)

    @Query("DELETE FROM browse_positions WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM browse_positions")
    suspend fun deleteAll()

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
    suspend fun pruneBySite(siteId: String, limit: Int = MAX_BROWSE_POSITIONS)

    companion object {
        const val MAX_BROWSE_POSITIONS: Int = 32
    }
}
