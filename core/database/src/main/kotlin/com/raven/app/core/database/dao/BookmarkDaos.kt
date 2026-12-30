package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import kotlinx.coroutines.flow.Flow

interface PageBookmarkDao {
    fun observeAll(): Flow<List<PageBookmarkEntity>>

    fun observeByMedia(siteId: String, mediaId: String): Flow<List<PageBookmarkEntity>>

    suspend fun getByMediaAndPage(siteId: String, mediaId: String, page: Int): PageBookmarkEntity?

    suspend fun getAll(): List<PageBookmarkEntity>

    suspend fun upsert(entity: PageBookmarkEntity)

    suspend fun upsertAll(entities: List<PageBookmarkEntity>)

    suspend fun deleteById(id: String)

    suspend fun deleteByMedia(siteId: String, mediaId: String)

    suspend fun deleteAll()
}

interface TimeBookmarkDao {
    fun observeAll(): Flow<List<TimeBookmarkEntity>>

    fun observeByMedia(siteId: String, mediaId: String): Flow<List<TimeBookmarkEntity>>

    suspend fun getAll(): List<TimeBookmarkEntity>

    suspend fun getById(id: String): TimeBookmarkEntity?

    suspend fun upsert(entity: TimeBookmarkEntity)

    suspend fun upsertAll(entities: List<TimeBookmarkEntity>)

    suspend fun deleteById(id: String)

    suspend fun deleteByMedia(siteId: String, mediaId: String)

    suspend fun deleteAll()
}

interface ImageFavoriteDao {
    fun observeAll(): Flow<List<ImageFavoriteEntity>>

    fun observeBySite(siteId: String): Flow<List<ImageFavoriteEntity>>

    fun observeByMedia(siteId: String, mediaId: String): Flow<List<ImageFavoriteEntity>>

    fun observeExists(siteId: String, mediaId: String, pageIndex: Int): Flow<Boolean>

    suspend fun getByMediaAndPage(siteId: String, mediaId: String, pageIndex: Int): ImageFavoriteEntity?

    suspend fun getAll(): List<ImageFavoriteEntity>

    suspend fun count(): Int

    suspend fun existsById(id: String): Boolean

    suspend fun upsert(entity: ImageFavoriteEntity)

    suspend fun upsertAll(entities: List<ImageFavoriteEntity>)

    suspend fun deleteById(id: String)

    suspend fun deleteAll()
}
