package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import kotlinx.coroutines.flow.Flow

interface PlaybackPreferencesDao {
    fun observeBySite(siteId: String): Flow<PlaybackPreferencesEntity?>

    fun observeAll(): Flow<List<PlaybackPreferencesEntity>>

    suspend fun getBySite(siteId: String): PlaybackPreferencesEntity?

    suspend fun getAll(): List<PlaybackPreferencesEntity>

    suspend fun upsert(entity: PlaybackPreferencesEntity)

    suspend fun upsertAll(entities: List<PlaybackPreferencesEntity>)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface ReaderPreferencesDao {
    fun observe(siteId: String, mediaId: String): Flow<ReaderPreferencesEntity?>

    fun observeBySite(siteId: String): Flow<List<ReaderPreferencesEntity>>

    fun observeAll(): Flow<List<ReaderPreferencesEntity>>

    suspend fun get(siteId: String, mediaId: String): ReaderPreferencesEntity?

    suspend fun getEffective(siteId: String, mediaId: String): ReaderPreferencesEntity? =
        get(siteId, mediaId)
            ?: get(siteId, ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            ?: get(ReaderPreferencesEntity.GLOBAL_SITE_ID, ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    suspend fun getAll(): List<ReaderPreferencesEntity>

    suspend fun upsert(entity: ReaderPreferencesEntity)

    suspend fun upsertAll(entities: List<ReaderPreferencesEntity>)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface BrowsePositionDao {
    fun observeByKey(positionKey: String): Flow<BrowsePositionEntity?>

    fun observeAll(): Flow<List<BrowsePositionEntity>>

    suspend fun getByKey(positionKey: String): BrowsePositionEntity?

    suspend fun getAll(): List<BrowsePositionEntity>

    suspend fun upsert(entity: BrowsePositionEntity)

    suspend fun deleteByKey(positionKey: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()

    suspend fun pruneBySite(siteId: String, limit: Int = MAX_BROWSE_POSITIONS)

    companion object {
        const val MAX_BROWSE_POSITIONS: Int = 32
    }
}
