package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.model.FavoriteKind
import kotlinx.coroutines.flow.Flow

interface FavoriteFolderDao {
    fun observeFolders(): Flow<List<FavoriteFolderEntity>>

    suspend fun getFolders(): List<FavoriteFolderEntity>

    fun observeAllMemberships(): Flow<List<FavoriteFolderItemEntity>>

    suspend fun membershipsForItem(siteId: String, kind: FavoriteKind, targetId: String): List<FavoriteFolderItemEntity>

    fun observeMemberships(folderId: String): Flow<List<FavoriteFolderItemEntity>>

    suspend fun upsertFolder(entity: FavoriteFolderEntity)

    suspend fun rename(id: String, name: String, updatedAt: Long)

    suspend fun updatePosition(id: String, position: Int, updatedAt: Long)

    suspend fun deleteFolder(id: String)

    suspend fun insertMemberships(entities: List<FavoriteFolderItemEntity>): List<Long>

    suspend fun removeMembership(folderId: String, siteId: String, kind: FavoriteKind, targetId: String)

    suspend fun clearFolder(folderId: String)

    suspend fun removeFromAllFolders(siteId: String, kind: FavoriteKind, targetId: String)
}

interface MediaAuthorOverrideDao {
    fun observeAll(): Flow<List<MediaAuthorOverrideEntity>>

    suspend fun get(siteId: String, mediaId: String): MediaAuthorOverrideEntity?

    suspend fun upsert(entity: MediaAuthorOverrideEntity)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface MediaTagOverrideDao {
    fun observeAll(): Flow<List<MediaTagOverrideEntity>>

    suspend fun get(siteId: String, mediaId: String): MediaTagOverrideEntity?

    suspend fun upsert(entity: MediaTagOverrideEntity)

    suspend fun delete(siteId: String, mediaId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}
