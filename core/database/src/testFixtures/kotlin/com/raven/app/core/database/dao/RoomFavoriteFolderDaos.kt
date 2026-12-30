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
import com.raven.app.core.database.entity.RoomFavoriteFolderEntity
import com.raven.app.core.database.entity.RoomFavoriteFolderItemEntity
import com.raven.app.core.database.entity.RoomMediaAuthorOverrideEntity
import com.raven.app.core.database.entity.RoomMediaTagOverrideEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.FavoriteKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomFavoriteFolderDao : FavoriteFolderDao {
    @Query("SELECT * FROM favorite_folders ORDER BY position ASC, created_at ASC")
    fun roomObserveFolders(): Flow<List<RoomFavoriteFolderEntity>>

    override fun observeFolders(): Flow<List<FavoriteFolderEntity>> =
        roomObserveFolders().map { rows -> rows.map(RoomFavoriteFolderEntity::toRecord) }

    @Query("SELECT * FROM favorite_folders ORDER BY position ASC, created_at ASC")
    suspend fun roomGetFolders(): List<RoomFavoriteFolderEntity>

    override suspend fun getFolders(): List<FavoriteFolderEntity> =
        roomGetFolders().map(RoomFavoriteFolderEntity::toRecord)

    @Query("SELECT * FROM favorite_folder_items")
    fun roomObserveAllMemberships(): Flow<List<RoomFavoriteFolderItemEntity>>

    override fun observeAllMemberships(): Flow<List<FavoriteFolderItemEntity>> =
        roomObserveAllMemberships().map { rows -> rows.map(RoomFavoriteFolderItemEntity::toRecord) }

    @Query("SELECT * FROM favorite_folder_items WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId")
    suspend fun roomMembershipsForItem(siteId: String, kind: FavoriteKind, targetId: String): List<RoomFavoriteFolderItemEntity>

    override suspend fun membershipsForItem(siteId: String, kind: FavoriteKind, targetId: String): List<FavoriteFolderItemEntity> =
        roomMembershipsForItem(siteId, kind, targetId).map(RoomFavoriteFolderItemEntity::toRecord)

    @Query("SELECT * FROM favorite_folder_items WHERE folder_id = :folderId")
    fun roomObserveMemberships(folderId: String): Flow<List<RoomFavoriteFolderItemEntity>>

    override fun observeMemberships(folderId: String): Flow<List<FavoriteFolderItemEntity>> =
        roomObserveMemberships(folderId).map { rows -> rows.map(RoomFavoriteFolderItemEntity::toRecord) }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun roomUpsertFolder(entity: RoomFavoriteFolderEntity)

    override suspend fun upsertFolder(entity: FavoriteFolderEntity) =
        roomUpsertFolder(entity.toRoomRow())

    @Query("UPDATE favorite_folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    override suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE favorite_folders SET position = :position, updated_at = :updatedAt WHERE id = :id")
    override suspend fun updatePosition(id: String, position: Int, updatedAt: Long)

    @Query("DELETE FROM favorite_folders WHERE id = :id")
    override suspend fun deleteFolder(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun roomInsertMemberships(entities: List<RoomFavoriteFolderItemEntity>): List<Long>

    override suspend fun insertMemberships(entities: List<FavoriteFolderItemEntity>): List<Long> =
        roomInsertMemberships(entities.map { it.toRoomRow() })

    @Query(
        "DELETE FROM favorite_folder_items WHERE folder_id = :folderId AND site_id = :siteId " +
            "AND kind = :kind AND target_id = :targetId",
    )
    override suspend fun removeMembership(folderId: String, siteId: String, kind: FavoriteKind, targetId: String)

    @Query("DELETE FROM favorite_folder_items WHERE folder_id = :folderId")
    override suspend fun clearFolder(folderId: String)

    @Query("DELETE FROM favorite_folder_items WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId")
    override suspend fun removeFromAllFolders(siteId: String, kind: FavoriteKind, targetId: String)
}

@Dao
interface RoomMediaAuthorOverrideDao : MediaAuthorOverrideDao {
    @Query("SELECT * FROM media_author_overrides")
    fun roomObserveAll(): Flow<List<RoomMediaAuthorOverrideEntity>>

    override fun observeAll(): Flow<List<MediaAuthorOverrideEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomMediaAuthorOverrideEntity::toRecord) }

    @Query("SELECT * FROM media_author_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGet(siteId: String, mediaId: String): RoomMediaAuthorOverrideEntity?

    override suspend fun get(siteId: String, mediaId: String): MediaAuthorOverrideEntity? =
        roomGet(siteId, mediaId)?.toRecord()

    @Upsert
    suspend fun roomUpsert(entity: RoomMediaAuthorOverrideEntity)

    override suspend fun upsert(entity: MediaAuthorOverrideEntity) =
        roomUpsert(entity.toRoomRow())

    @Query("DELETE FROM media_author_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM media_author_overrides WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_author_overrides")
    override suspend fun deleteAll()
}

@Dao
interface RoomMediaTagOverrideDao : MediaTagOverrideDao {
    @Query("SELECT * FROM media_tag_overrides")
    fun roomObserveAll(): Flow<List<RoomMediaTagOverrideEntity>>

    override fun observeAll(): Flow<List<MediaTagOverrideEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomMediaTagOverrideEntity::toRecord) }

    @Query("SELECT * FROM media_tag_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGet(siteId: String, mediaId: String): RoomMediaTagOverrideEntity?

    override suspend fun get(siteId: String, mediaId: String): MediaTagOverrideEntity? =
        roomGet(siteId, mediaId)?.toRecord()

    @Upsert
    suspend fun roomUpsert(entity: RoomMediaTagOverrideEntity)

    override suspend fun upsert(entity: MediaTagOverrideEntity) =
        roomUpsert(entity.toRoomRow())

    @Query("DELETE FROM media_tag_overrides WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM media_tag_overrides WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_tag_overrides")
    override suspend fun deleteAll()
}
