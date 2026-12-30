package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.RoomFavoriteEntity
import com.raven.app.core.database.entity.RoomLocalMediaMetadataEntity
import com.raven.app.core.database.entity.RoomMediaLikeEntity
import com.raven.app.core.database.entity.RoomShelfEntity
import com.raven.app.core.database.entity.RoomShelfItemEntity
import com.raven.app.core.database.entity.RoomSmartShelfEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.FavoriteKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomFavoriteDao : FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY added_at DESC")
    fun roomObserveAll(): Flow<List<RoomFavoriteEntity>>

    override fun observeAll(): Flow<List<FavoriteEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomFavoriteEntity::toRecord) }

    @Query("SELECT * FROM favorites WHERE site_id = :siteId ORDER BY added_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomFavoriteEntity>>

    override fun observeBySite(siteId: String): Flow<List<FavoriteEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomFavoriteEntity::toRecord) }

    @Query("SELECT * FROM favorites WHERE kind = :kind ORDER BY added_at DESC")
    fun roomObserveByKind(kind: FavoriteKind): Flow<List<RoomFavoriteEntity>>

    override fun observeByKind(kind: FavoriteKind): Flow<List<FavoriteEntity>> =
        roomObserveByKind(kind).map { rows -> rows.map(RoomFavoriteEntity::toRecord) }

    @Query("SELECT * FROM favorites WHERE site_id = :siteId AND kind = :kind ORDER BY added_at DESC")
    fun roomObserveBySiteAndKind(siteId: String, kind: FavoriteKind): Flow<List<RoomFavoriteEntity>>

    override fun observeBySiteAndKind(siteId: String, kind: FavoriteKind): Flow<List<FavoriteEntity>> =
        roomObserveBySiteAndKind(siteId, kind).map { rows -> rows.map(RoomFavoriteEntity::toRecord) }

    @Query("SELECT * FROM favorites WHERE kind IN ('VIDEO', 'COMIC', 'PHOTO', 'AUDIO') ORDER BY added_at DESC")
    fun roomObserveMediaFavorites(): Flow<List<RoomFavoriteEntity>>

    override fun observeMediaFavorites(): Flow<List<FavoriteEntity>> =
        roomObserveMediaFavorites().map { rows -> rows.map(RoomFavoriteEntity::toRecord) }

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId)")
    override fun observeExists(siteId: String, kind: FavoriteKind, targetId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId)")
    override suspend fun exists(siteId: String, kind: FavoriteKind, targetId: String): Boolean

    @Query("SELECT * FROM favorites ORDER BY added_at DESC")
    suspend fun roomGetAll(): List<RoomFavoriteEntity>

    override suspend fun getAll(): List<FavoriteEntity> =
        roomGetAll().map(RoomFavoriteEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomFavoriteEntity)

    override suspend fun upsert(entity: FavoriteEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomFavoriteEntity>)

    override suspend fun upsertAll(entities: List<FavoriteEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM favorites WHERE site_id = :siteId AND kind = :kind AND target_id = :targetId")
    override suspend fun delete(siteId: String, kind: FavoriteKind, targetId: String)

    @Query("DELETE FROM favorites WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM favorites")
    override suspend fun deleteAll()
}

@Dao
interface RoomShelfDao : ShelfDao {
    @Query("SELECT * FROM shelves ORDER BY is_pinned DESC, modified_at DESC")
    fun roomObserveAll(): Flow<List<RoomShelfEntity>>

    override fun observeAll(): Flow<List<ShelfEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomShelfEntity::toRecord) }

    @Query("SELECT * FROM shelves WHERE id = :id")
    fun roomObserveById(id: String): Flow<RoomShelfEntity?>

    override fun observeById(id: String): Flow<ShelfEntity?> =
        roomObserveById(id).map { it?.toRecord() }

    @Query("SELECT * FROM shelves WHERE id = :id")
    suspend fun roomGetById(id: String): RoomShelfEntity?

    override suspend fun getById(id: String): ShelfEntity? =
        roomGetById(id)?.toRecord()

    @Query("SELECT * FROM shelves ORDER BY is_pinned DESC, modified_at DESC")
    suspend fun roomGetAll(): List<RoomShelfEntity>

    override suspend fun getAll(): List<ShelfEntity> =
        roomGetAll().map(RoomShelfEntity::toRecord)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun roomInsertIgnore(entity: RoomShelfEntity): Long

    override suspend fun insertIgnore(entity: ShelfEntity): Long =
        roomInsertIgnore(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsert(entity: RoomShelfEntity)

    override suspend fun upsert(entity: ShelfEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomShelfEntity>)

    override suspend fun upsertAll(entities: List<ShelfEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("UPDATE shelves SET modified_at = :modifiedAt WHERE id = :id")
    override suspend fun updateModifiedAt(id: String, modifiedAt: Long)

    @Query(
        """
        UPDATE shelves
        SET cover_composite_key = NULL, modified_at = :modifiedAt
        WHERE id = :id AND cover_composite_key = :compositeKey
        """,
    )
    override suspend fun clearCoverIfMatching(id: String, compositeKey: String, modifiedAt: Long)

    @Query("DELETE FROM shelves WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM shelves")
    override suspend fun deleteAll()
}

@Dao
interface RoomShelfItemDao : ShelfItemDao {
    @Query("SELECT * FROM shelf_items ORDER BY shelf_id ASC, position ASC, added_at ASC")
    fun roomObserveAll(): Flow<List<RoomShelfItemEntity>>

    override fun observeAll(): Flow<List<ShelfItemEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomShelfItemEntity::toRecord) }

    @Query("SELECT * FROM shelf_items WHERE shelf_id = :shelfId ORDER BY position ASC, added_at ASC")
    fun roomObserveByShelf(shelfId: String): Flow<List<RoomShelfItemEntity>>

    override fun observeByShelf(shelfId: String): Flow<List<ShelfItemEntity>> =
        roomObserveByShelf(shelfId).map { rows -> rows.map(RoomShelfItemEntity::toRecord) }

    @Query("SELECT shelf_id FROM shelf_items WHERE site_id = :siteId AND media_id = :mediaId")
    override fun observeContainingShelfIds(siteId: String, mediaId: String): Flow<List<String>>

    @Query("SELECT * FROM shelf_items WHERE shelf_id = :shelfId ORDER BY position ASC, added_at ASC")
    suspend fun roomGetByShelf(shelfId: String): List<RoomShelfItemEntity>

    override suspend fun getByShelf(shelfId: String): List<ShelfItemEntity> =
        roomGetByShelf(shelfId).map(RoomShelfItemEntity::toRecord)

    @Query("SELECT * FROM shelf_items ORDER BY shelf_id ASC, position ASC, added_at ASC")
    suspend fun roomGetAll(): List<RoomShelfItemEntity>

    override suspend fun getAll(): List<ShelfItemEntity> =
        roomGetAll().map(RoomShelfItemEntity::toRecord)

    @Query("SELECT * FROM shelf_items WHERE shelf_id = :shelfId AND site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGetOne(shelfId: String, siteId: String, mediaId: String): RoomShelfItemEntity?

    override suspend fun getOne(shelfId: String, siteId: String, mediaId: String): ShelfItemEntity? =
        roomGetOne(shelfId, siteId, mediaId)?.toRecord()

    @Query("SELECT MAX(position) FROM shelf_items WHERE shelf_id = :shelfId")
    override suspend fun getMaxPosition(shelfId: String): Int?

    @Upsert
    suspend fun roomUpsert(entity: RoomShelfItemEntity)

    override suspend fun upsert(entity: ShelfItemEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomShelfItemEntity>)

    override suspend fun upsertAll(entities: List<ShelfItemEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query(
        """
        UPDATE shelf_items
        SET completed = :completed, completion_changed_at = :changedAt
        WHERE shelf_id = :shelfId AND site_id = :siteId AND media_id = :mediaId
        """,
    )
    override suspend fun updateCompleted(shelfId: String, siteId: String, mediaId: String, completed: Boolean, changedAt: Long)

    @Query(
        """
        UPDATE shelf_items
        SET position = :position
        WHERE shelf_id = :shelfId AND site_id = :siteId AND media_id = :mediaId
        """,
    )
    override suspend fun updatePosition(shelfId: String, siteId: String, mediaId: String, position: Int)

    @Query("DELETE FROM shelf_items WHERE shelf_id = :shelfId AND site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(shelfId: String, siteId: String, mediaId: String)

    @Query("DELETE FROM shelf_items WHERE shelf_id = :shelfId")
    override suspend fun deleteByShelf(shelfId: String)

    @Query("DELETE FROM shelf_items")
    override suspend fun deleteAll()
}

@Dao
interface RoomSmartShelfDao : SmartShelfDao {
    @Query("SELECT * FROM smart_shelves ORDER BY is_pinned DESC, created_at DESC")
    fun roomObserveAll(): Flow<List<RoomSmartShelfEntity>>

    override fun observeAll(): Flow<List<SmartShelfEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomSmartShelfEntity::toRecord) }

    @Query("SELECT * FROM smart_shelves WHERE id = :id")
    fun roomObserveById(id: String): Flow<RoomSmartShelfEntity?>

    override fun observeById(id: String): Flow<SmartShelfEntity?> =
        roomObserveById(id).map { it?.toRecord() }

    @Query("SELECT * FROM smart_shelves WHERE id = :id")
    suspend fun roomGetById(id: String): RoomSmartShelfEntity?

    override suspend fun getById(id: String): SmartShelfEntity? =
        roomGetById(id)?.toRecord()

    @Query("SELECT * FROM smart_shelves ORDER BY is_pinned DESC, created_at DESC")
    suspend fun roomGetAll(): List<RoomSmartShelfEntity>

    override suspend fun getAll(): List<SmartShelfEntity> =
        roomGetAll().map(RoomSmartShelfEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomSmartShelfEntity)

    override suspend fun upsert(entity: SmartShelfEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomSmartShelfEntity>)

    override suspend fun upsertAll(entities: List<SmartShelfEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM smart_shelves WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM smart_shelves")
    override suspend fun deleteAll()
}

@Dao
interface RoomLocalMediaMetadataDao : LocalMediaMetadataDao {
    @Query("SELECT * FROM local_media_metadata WHERE local_id = :localId")
    fun roomObserveById(localId: String): Flow<RoomLocalMediaMetadataEntity?>

    override fun observeById(localId: String): Flow<LocalMediaMetadataEntity?> =
        roomObserveById(localId).map { it?.toRecord() }

    @Query("SELECT * FROM local_media_metadata WHERE local_id = :localId")
    suspend fun roomGetById(localId: String): RoomLocalMediaMetadataEntity?

    override suspend fun getById(localId: String): LocalMediaMetadataEntity? =
        roomGetById(localId)?.toRecord()

    @Query("SELECT * FROM local_media_metadata ORDER BY local_id")
    suspend fun roomGetAll(): List<RoomLocalMediaMetadataEntity>

    override suspend fun getAll(): List<LocalMediaMetadataEntity> =
        roomGetAll().map(RoomLocalMediaMetadataEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomLocalMediaMetadataEntity)

    override suspend fun upsert(entity: LocalMediaMetadataEntity) =
        roomUpsert(entity.toRoomRow())

    @Query("DELETE FROM local_media_metadata WHERE local_id = :localId")
    override suspend fun deleteById(localId: String)
}

@Dao
interface RoomMediaLikeDao : MediaLikeDao {
    @Query("SELECT * FROM media_likes ORDER BY liked_at DESC")
    fun roomObserveAll(): Flow<List<RoomMediaLikeEntity>>

    override fun observeAll(): Flow<List<MediaLikeEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomMediaLikeEntity::toRecord) }

    @Query("SELECT * FROM media_likes WHERE site_id = :siteId ORDER BY liked_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomMediaLikeEntity>>

    override fun observeBySite(siteId: String): Flow<List<MediaLikeEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomMediaLikeEntity::toRecord) }

    @Query("SELECT EXISTS(SELECT 1 FROM media_likes WHERE site_id = :siteId AND media_id = :mediaId)")
    override fun observeExists(siteId: String, mediaId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM media_likes WHERE site_id = :siteId AND media_id = :mediaId)")
    override suspend fun exists(siteId: String, mediaId: String): Boolean

    @Query("SELECT * FROM media_likes ORDER BY liked_at DESC")
    suspend fun roomGetAll(): List<RoomMediaLikeEntity>

    override suspend fun getAll(): List<MediaLikeEntity> =
        roomGetAll().map(RoomMediaLikeEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomMediaLikeEntity)

    override suspend fun upsert(entity: MediaLikeEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomMediaLikeEntity>)

    override suspend fun upsertAll(entities: List<MediaLikeEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM media_likes WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM media_likes WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_likes")
    override suspend fun deleteAll()
}
