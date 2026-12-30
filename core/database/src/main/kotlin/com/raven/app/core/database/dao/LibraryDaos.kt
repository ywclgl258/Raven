package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.model.FavoriteKind
import kotlinx.coroutines.flow.Flow

interface FavoriteDao {
    fun observeAll(): Flow<List<FavoriteEntity>>

    fun observeBySite(siteId: String): Flow<List<FavoriteEntity>>

    fun observeByKind(kind: FavoriteKind): Flow<List<FavoriteEntity>>

    fun observeBySiteAndKind(siteId: String, kind: FavoriteKind): Flow<List<FavoriteEntity>>

    fun observeMediaFavorites(): Flow<List<FavoriteEntity>>

    fun observeExists(siteId: String, kind: FavoriteKind, targetId: String): Flow<Boolean>

    suspend fun exists(siteId: String, kind: FavoriteKind, targetId: String): Boolean

    suspend fun getAll(): List<FavoriteEntity>

    suspend fun upsert(entity: FavoriteEntity)

    suspend fun upsertAll(entities: List<FavoriteEntity>)

    suspend fun delete(siteId: String, kind: FavoriteKind, targetId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface ShelfDao {
    fun observeAll(): Flow<List<ShelfEntity>>

    fun observeById(id: String): Flow<ShelfEntity?>

    suspend fun getById(id: String): ShelfEntity?

    suspend fun getAll(): List<ShelfEntity>

    suspend fun insertIgnore(entity: ShelfEntity): Long

    /** Update the existing shelf in place so cascading deletes cannot remove its items. */
    suspend fun upsert(entity: ShelfEntity)

    suspend fun upsertAll(entities: List<ShelfEntity>)

    suspend fun updateModifiedAt(id: String, modifiedAt: Long)

    suspend fun clearCoverIfMatching(id: String, compositeKey: String, modifiedAt: Long)

    suspend fun deleteById(id: String)

    suspend fun deleteAll()
}

interface ShelfItemDao {
    fun observeAll(): Flow<List<ShelfItemEntity>>

    fun observeByShelf(shelfId: String): Flow<List<ShelfItemEntity>>

    fun observeContainingShelfIds(siteId: String, mediaId: String): Flow<List<String>>

    suspend fun getByShelf(shelfId: String): List<ShelfItemEntity>

    suspend fun getAll(): List<ShelfItemEntity>

    suspend fun getOne(shelfId: String, siteId: String, mediaId: String): ShelfItemEntity?

    suspend fun getMaxPosition(shelfId: String): Int?

    suspend fun upsert(entity: ShelfItemEntity)

    suspend fun upsertAll(entities: List<ShelfItemEntity>)

    suspend fun updateCompleted(shelfId: String, siteId: String, mediaId: String, completed: Boolean, changedAt: Long)

    suspend fun updatePosition(shelfId: String, siteId: String, mediaId: String, position: Int)

    suspend fun delete(shelfId: String, siteId: String, mediaId: String)

    suspend fun deleteByShelf(shelfId: String)

    suspend fun deleteAll()
}

interface SmartShelfDao {
    fun observeAll(): Flow<List<SmartShelfEntity>>

    fun observeById(id: String): Flow<SmartShelfEntity?>

    suspend fun getById(id: String): SmartShelfEntity?

    suspend fun getAll(): List<SmartShelfEntity>

    suspend fun upsert(entity: SmartShelfEntity)

    suspend fun upsertAll(entities: List<SmartShelfEntity>)

    suspend fun deleteById(id: String)

    suspend fun deleteAll()
}

interface LocalMediaMetadataDao {
    fun observeById(localId: String): Flow<LocalMediaMetadataEntity?>

    suspend fun getById(localId: String): LocalMediaMetadataEntity?

    suspend fun getAll(): List<LocalMediaMetadataEntity>

    suspend fun upsert(entity: LocalMediaMetadataEntity)

    suspend fun deleteById(localId: String)
}

interface MediaLikeDao {
    fun observeAll(): Flow<List<MediaLikeEntity>>

    fun observeBySite(siteId: String): Flow<List<MediaLikeEntity>>

    fun observeExists(siteId: String, mediaId: String): Flow<Boolean>

    suspend fun exists(siteId: String, mediaId: String): Boolean

    suspend fun getAll(): List<MediaLikeEntity>

    suspend fun upsert(entity: MediaLikeEntity)

    suspend fun upsertAll(entities: List<MediaLikeEntity>)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}
