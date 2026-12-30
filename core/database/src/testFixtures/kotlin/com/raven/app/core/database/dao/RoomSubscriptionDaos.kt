package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.RoomSavedSearchEntity
import com.raven.app.core.database.entity.RoomTagSubscriptionEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.SearchScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomTagSubscriptionDao : TagSubscriptionDao {
    @Query("SELECT * FROM tag_subscriptions ORDER BY site_id ASC, sort_order ASC, created_at ASC")
    fun roomObserveAll(): Flow<List<RoomTagSubscriptionEntity>>

    override fun observeAll(): Flow<List<TagSubscriptionEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomTagSubscriptionEntity::toRecord) }

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId ORDER BY sort_order ASC, created_at ASC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomTagSubscriptionEntity>>

    override fun observeBySite(siteId: String): Flow<List<TagSubscriptionEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomTagSubscriptionEntity::toRecord) }

    @Query("SELECT EXISTS(SELECT 1 FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope)")
    override fun observeExists(siteId: String, slug: String, scope: SearchScope): Flow<Boolean>

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId ORDER BY sort_order ASC, created_at ASC")
    suspend fun roomGetBySite(siteId: String): List<RoomTagSubscriptionEntity>

    override suspend fun getBySite(siteId: String): List<TagSubscriptionEntity> =
        roomGetBySite(siteId).map(RoomTagSubscriptionEntity::toRecord)

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    suspend fun roomGetOne(siteId: String, slug: String, scope: SearchScope): RoomTagSubscriptionEntity?

    override suspend fun getOne(siteId: String, slug: String, scope: SearchScope): TagSubscriptionEntity? =
        roomGetOne(siteId, slug, scope)?.toRecord()

    @Query("SELECT MAX(sort_order) FROM tag_subscriptions WHERE site_id = :siteId")
    override suspend fun getMaxSortOrder(siteId: String): Int?

    @Query("SELECT * FROM tag_subscriptions ORDER BY site_id ASC, sort_order ASC, created_at ASC")
    suspend fun roomGetAll(): List<RoomTagSubscriptionEntity>

    override suspend fun getAll(): List<TagSubscriptionEntity> =
        roomGetAll().map(RoomTagSubscriptionEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomTagSubscriptionEntity)

    override suspend fun upsert(entity: TagSubscriptionEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomTagSubscriptionEntity>)

    override suspend fun upsertAll(entities: List<TagSubscriptionEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("UPDATE tag_subscriptions SET label = :label WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    override suspend fun updateLabel(siteId: String, slug: String, scope: SearchScope, label: String)

    @Query("UPDATE tag_subscriptions SET sort_order = :sortOrder WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    override suspend fun updateSortOrder(siteId: String, slug: String, scope: SearchScope, sortOrder: Int)

    @Query("DELETE FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    override suspend fun delete(siteId: String, slug: String, scope: SearchScope)

    @Query("DELETE FROM tag_subscriptions WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM tag_subscriptions")
    override suspend fun deleteAll()
}

@Dao
interface RoomSavedSearchDao : SavedSearchDao {
    @Query("SELECT * FROM saved_searches ORDER BY created_at DESC")
    fun roomObserveAll(): Flow<List<RoomSavedSearchEntity>>

    override fun observeAll(): Flow<List<SavedSearchEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomSavedSearchEntity::toRecord) }

    @Query("SELECT * FROM saved_searches WHERE id = :id")
    fun roomObserveById(id: String): Flow<RoomSavedSearchEntity?>

    override fun observeById(id: String): Flow<SavedSearchEntity?> =
        roomObserveById(id).map { it?.toRecord() }

    @Query("SELECT * FROM saved_searches WHERE id = :id")
    suspend fun roomGetById(id: String): RoomSavedSearchEntity?

    override suspend fun getById(id: String): SavedSearchEntity? =
        roomGetById(id)?.toRecord()

    @Query("SELECT * FROM saved_searches ORDER BY created_at DESC")
    suspend fun roomGetAll(): List<RoomSavedSearchEntity>

    override suspend fun getAll(): List<SavedSearchEntity> =
        roomGetAll().map(RoomSavedSearchEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomSavedSearchEntity)

    override suspend fun upsert(entity: SavedSearchEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomSavedSearchEntity>)

    override suspend fun upsertAll(entities: List<SavedSearchEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("UPDATE saved_searches SET name = :name WHERE id = :id")
    override suspend fun updateName(id: String, name: String)

    @Query("UPDATE saved_searches SET last_checked_at = :checkedAt WHERE id = :id")
    override suspend fun updateLastCheckedAt(id: String, checkedAt: Long)

    @Query("DELETE FROM saved_searches WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM saved_searches")
    override suspend fun deleteAll()
}
