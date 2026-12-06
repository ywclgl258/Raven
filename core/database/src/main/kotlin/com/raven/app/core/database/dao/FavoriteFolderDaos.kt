package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.model.FavoriteKind
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteFolderDao {
    @Query("SELECT * FROM favorite_folders ORDER BY position ASC, created_at ASC")
    fun observeFolders(): Flow<List<FavoriteFolderEntity>>

    @Query("SELECT * FROM favorite_folders ORDER BY position ASC, created_at ASC")
    suspend fun getFolders(): List<FavoriteFolderEntity>

    @Query("SELECT * FROM favorite_folder_items")
    fun observeAllMemberships(): Flow<List<FavoriteFolderItemEntity>>

    @Query("SELECT * FROM favorite_folder_items WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId")
    suspend fun membershipsForItem(siteId: String, kind: FavoriteKind, targetId: String): List<FavoriteFolderItemEntity>

    @Query("SELECT * FROM favorite_folder_items WHERE folder_id = :folderId")
    fun observeMemberships(folderId: String): Flow<List<FavoriteFolderItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(entity: FavoriteFolderEntity)

    @Query("UPDATE favorite_folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE favorite_folders SET position = :position, updated_at = :updatedAt WHERE id = :id")
    suspend fun updatePosition(id: String, position: Int, updatedAt: Long)

    @Query("DELETE FROM favorite_folders WHERE id = :id")
    suspend fun deleteFolder(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemberships(entities: List<FavoriteFolderItemEntity>): List<Long>

    @Query(
        "DELETE FROM favorite_folder_items WHERE folder_id = :folderId AND site_id = :siteId " +
            "AND kind = :kind AND target_id = :targetId",
    )
    suspend fun removeMembership(folderId: String, siteId: String, kind: FavoriteKind, targetId: String)

    @Query("DELETE FROM favorite_folder_items WHERE folder_id = :folderId")
    suspend fun clearFolder(folderId: String)

    @Query("DELETE FROM favorite_folder_items WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId")
    suspend fun removeFromAllFolders(siteId: String, kind: FavoriteKind, targetId: String)
}

@Dao
interface MediaAuthorOverrideDao {
    @Query("SELECT * FROM media_author_overrides")
    fun observeAll(): Flow<List<MediaAuthorOverrideEntity>>

    @Query("SELECT * FROM media_author_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun get(siteId: String, mediaId: String): MediaAuthorOverrideEntity?

    @Upsert
    suspend fun upsert(entity: MediaAuthorOverrideEntity)

    @Query("DELETE FROM media_author_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM media_author_overrides WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_author_overrides")
    suspend fun deleteAll()
}

@Dao
interface MediaTagOverrideDao {
    @Query("SELECT * FROM media_tag_overrides")
    fun observeAll(): Flow<List<MediaTagOverrideEntity>>

    @Query("SELECT * FROM media_tag_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun get(siteId: String, mediaId: String): MediaTagOverrideEntity?

    @Upsert
    suspend fun upsert(entity: MediaTagOverrideEntity)

    @Query("DELETE FROM media_tag_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM media_tag_overrides WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_tag_overrides")
    suspend fun deleteAll()
}
