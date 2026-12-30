package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.NovelPreferencesEntity
import kotlinx.coroutines.flow.Flow

/** Novel typography overrides resolved per-book -> per-site -> global. */
interface NovelPreferencesDao {
    fun observe(siteId: String, mediaId: String): Flow<NovelPreferencesEntity?>

    fun observeAll(): Flow<List<NovelPreferencesEntity>>

    suspend fun get(siteId: String, mediaId: String): NovelPreferencesEntity?

    suspend fun getEffective(siteId: String, mediaId: String): NovelPreferencesEntity? =
        get(siteId, mediaId)
            ?: get(siteId, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            ?: get(NovelPreferencesEntity.GLOBAL_SITE_ID, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    suspend fun getAll(): List<NovelPreferencesEntity>

    suspend fun upsert(entity: NovelPreferencesEntity)

    suspend fun upsertAll(entities: List<NovelPreferencesEntity>)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteAll()
}
