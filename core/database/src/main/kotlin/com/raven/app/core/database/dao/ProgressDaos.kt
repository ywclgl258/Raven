package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import kotlinx.coroutines.flow.Flow

interface WatchProgressDao {
    fun observeRecent(limit: Int = MAX_PER_SITE): Flow<List<WatchProgressEntity>>

    fun observeAll(): Flow<List<WatchProgressEntity>>

    fun observeBySite(siteId: String): Flow<List<WatchProgressEntity>>

    fun observeOne(siteId: String, mediaId: String): Flow<WatchProgressEntity?>

    suspend fun getOne(siteId: String, mediaId: String): WatchProgressEntity?

    suspend fun getAll(): List<WatchProgressEntity>

    suspend fun upsert(entity: WatchProgressEntity)

    suspend fun upsertAll(entities: List<WatchProgressEntity>)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()

    suspend fun pruneSite(siteId: String, limit: Int = MAX_PER_SITE)

    companion object {
        const val MAX_PER_SITE: Int = 500
    }
}

interface ReadingProgressDao {
    fun observeRecent(limit: Int = MAX_PER_SITE): Flow<List<ReadingProgressEntity>>

    fun observeAll(): Flow<List<ReadingProgressEntity>>

    fun observeBySite(siteId: String): Flow<List<ReadingProgressEntity>>

    fun observeOne(siteId: String, mediaId: String): Flow<ReadingProgressEntity?>

    suspend fun getOne(siteId: String, mediaId: String): ReadingProgressEntity?

    suspend fun getAll(): List<ReadingProgressEntity>

    suspend fun upsert(entity: ReadingProgressEntity)

    suspend fun upsertAll(entities: List<ReadingProgressEntity>)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()

    suspend fun pruneSite(siteId: String, limit: Int = MAX_PER_SITE)

    suspend fun deleteWork(siteId: String, workId: String)

    suspend fun linkChapters(
        siteId: String,
        seriesId: String,
        seriesTitle: String?,
        seriesUrl: String?,
        chapterIds: List<String>,
    )

    companion object {
        const val MAX_PER_SITE: Int = 500
    }
}
