package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.model.TagTranslationSource
import kotlinx.coroutines.flow.Flow

interface TagTranslationDao {
    fun observeBySource(source: TagTranslationSource): Flow<List<TagTranslationEntity>>

    fun observeCountBySource(source: TagTranslationSource): Flow<Int>

    fun observeAll(): Flow<List<TagTranslationEntity>>

    suspend fun getBySource(source: TagTranslationSource): List<TagTranslationEntity>

    suspend fun getAll(): List<TagTranslationEntity>

    suspend fun search(query: String, limit: Int = 50): List<TagTranslationEntity>

    suspend fun upsert(entity: TagTranslationEntity)

    suspend fun upsertAll(entities: List<TagTranslationEntity>)

    suspend fun delete(source: TagTranslationSource, namespace: String, rawSlug: String)

    suspend fun deleteBySource(source: TagTranslationSource)

    suspend fun deleteAll()
}

interface MediaTagCacheDao {
    fun observeAll(): Flow<List<MediaTagCacheEntity>>

    fun observeBySite(siteId: String): Flow<List<MediaTagCacheEntity>>

    suspend fun getOne(siteId: String, mediaId: String): MediaTagCacheEntity?

    suspend fun getBySite(siteId: String): List<MediaTagCacheEntity>

    suspend fun upsert(entity: MediaTagCacheEntity)

    suspend fun upsertAll(entities: List<MediaTagCacheEntity>)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()

    suspend fun prune(limit: Int = MAX_CACHED_MEDIA)

    companion object {
        const val MAX_CACHED_MEDIA: Int = 5_000
    }
}
