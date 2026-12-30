package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.RoomImageFavoriteEntity
import com.raven.app.core.database.entity.RoomPageBookmarkEntity
import com.raven.app.core.database.entity.RoomTimeBookmarkEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomPageBookmarkDao : PageBookmarkDao {
    @Query("SELECT * FROM page_bookmarks ORDER BY created_at DESC")
    fun roomObserveAll(): Flow<List<RoomPageBookmarkEntity>>

    override fun observeAll(): Flow<List<PageBookmarkEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomPageBookmarkEntity::toRecord) }

    @Query("SELECT * FROM page_bookmarks WHERE site_id = :siteId AND media_id = :mediaId ORDER BY page ASC")
    fun roomObserveByMedia(siteId: String, mediaId: String): Flow<List<RoomPageBookmarkEntity>>

    override fun observeByMedia(siteId: String, mediaId: String): Flow<List<PageBookmarkEntity>> =
        roomObserveByMedia(siteId, mediaId).map { rows -> rows.map(RoomPageBookmarkEntity::toRecord) }

    @Query("SELECT * FROM page_bookmarks WHERE site_id = :siteId AND media_id = :mediaId AND page = :page LIMIT 1")
    suspend fun roomGetByMediaAndPage(siteId: String, mediaId: String, page: Int): RoomPageBookmarkEntity?

    override suspend fun getByMediaAndPage(siteId: String, mediaId: String, page: Int): PageBookmarkEntity? =
        roomGetByMediaAndPage(siteId, mediaId, page)?.toRecord()

    @Query("SELECT * FROM page_bookmarks ORDER BY created_at DESC")
    suspend fun roomGetAll(): List<RoomPageBookmarkEntity>

    override suspend fun getAll(): List<PageBookmarkEntity> =
        roomGetAll().map(RoomPageBookmarkEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomPageBookmarkEntity)

    override suspend fun upsert(entity: PageBookmarkEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomPageBookmarkEntity>)

    override suspend fun upsertAll(entities: List<PageBookmarkEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM page_bookmarks WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM page_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteByMedia(siteId: String, mediaId: String)

    @Query("DELETE FROM page_bookmarks")
    override suspend fun deleteAll()
}

@Dao
interface RoomTimeBookmarkDao : TimeBookmarkDao {
    @Query("SELECT * FROM time_bookmarks ORDER BY created_at DESC")
    fun roomObserveAll(): Flow<List<RoomTimeBookmarkEntity>>

    override fun observeAll(): Flow<List<TimeBookmarkEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomTimeBookmarkEntity::toRecord) }

    @Query("SELECT * FROM time_bookmarks WHERE site_id = :siteId AND media_id = :mediaId ORDER BY position_ms ASC")
    fun roomObserveByMedia(siteId: String, mediaId: String): Flow<List<RoomTimeBookmarkEntity>>

    override fun observeByMedia(siteId: String, mediaId: String): Flow<List<TimeBookmarkEntity>> =
        roomObserveByMedia(siteId, mediaId).map { rows -> rows.map(RoomTimeBookmarkEntity::toRecord) }

    @Query("SELECT * FROM time_bookmarks ORDER BY created_at DESC")
    suspend fun roomGetAll(): List<RoomTimeBookmarkEntity>

    override suspend fun getAll(): List<TimeBookmarkEntity> =
        roomGetAll().map(RoomTimeBookmarkEntity::toRecord)

    @Query("SELECT * FROM time_bookmarks WHERE id = :id LIMIT 1")
    suspend fun roomGetById(id: String): RoomTimeBookmarkEntity?

    override suspend fun getById(id: String): TimeBookmarkEntity? =
        roomGetById(id)?.toRecord()

    @Upsert
    suspend fun roomUpsert(entity: RoomTimeBookmarkEntity)

    override suspend fun upsert(entity: TimeBookmarkEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomTimeBookmarkEntity>)

    override suspend fun upsertAll(entities: List<TimeBookmarkEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM time_bookmarks WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM time_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteByMedia(siteId: String, mediaId: String)

    @Query("DELETE FROM time_bookmarks")
    override suspend fun deleteAll()
}

@Dao
interface RoomImageFavoriteDao : ImageFavoriteDao {
    @Query("SELECT * FROM image_favorites ORDER BY added_at DESC")
    fun roomObserveAll(): Flow<List<RoomImageFavoriteEntity>>

    override fun observeAll(): Flow<List<ImageFavoriteEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomImageFavoriteEntity::toRecord) }

    @Query("SELECT * FROM image_favorites WHERE site_id = :siteId ORDER BY added_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomImageFavoriteEntity>>

    override fun observeBySite(siteId: String): Flow<List<ImageFavoriteEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomImageFavoriteEntity::toRecord) }

    @Query("SELECT * FROM image_favorites WHERE site_id = :siteId AND media_id = :mediaId ORDER BY page_index ASC")
    fun roomObserveByMedia(siteId: String, mediaId: String): Flow<List<RoomImageFavoriteEntity>>

    override fun observeByMedia(siteId: String, mediaId: String): Flow<List<ImageFavoriteEntity>> =
        roomObserveByMedia(siteId, mediaId).map { rows -> rows.map(RoomImageFavoriteEntity::toRecord) }

    @Query("SELECT EXISTS(SELECT 1 FROM image_favorites WHERE site_id = :siteId AND media_id = :mediaId AND page_index = :pageIndex)")
    override fun observeExists(siteId: String, mediaId: String, pageIndex: Int): Flow<Boolean>

    @Query("SELECT * FROM image_favorites WHERE site_id = :siteId AND media_id = :mediaId AND page_index = :pageIndex LIMIT 1")
    suspend fun roomGetByMediaAndPage(siteId: String, mediaId: String, pageIndex: Int): RoomImageFavoriteEntity?

    override suspend fun getByMediaAndPage(siteId: String, mediaId: String, pageIndex: Int): ImageFavoriteEntity? =
        roomGetByMediaAndPage(siteId, mediaId, pageIndex)?.toRecord()

    @Query("SELECT * FROM image_favorites ORDER BY added_at DESC")
    suspend fun roomGetAll(): List<RoomImageFavoriteEntity>

    override suspend fun getAll(): List<ImageFavoriteEntity> =
        roomGetAll().map(RoomImageFavoriteEntity::toRecord)

    @Query("SELECT COUNT(*) FROM image_favorites")
    override suspend fun count(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM image_favorites WHERE id = :id)")
    override suspend fun existsById(id: String): Boolean

    @Upsert
    suspend fun roomUpsert(entity: RoomImageFavoriteEntity)

    override suspend fun upsert(entity: ImageFavoriteEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomImageFavoriteEntity>)

    override suspend fun upsertAll(entities: List<ImageFavoriteEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM image_favorites WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM image_favorites")
    override suspend fun deleteAll()
}
