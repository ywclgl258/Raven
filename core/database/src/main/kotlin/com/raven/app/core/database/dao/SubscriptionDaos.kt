package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.model.SearchScope
import kotlinx.coroutines.flow.Flow

@Dao
interface TagSubscriptionDao {
    @Query("SELECT * FROM tag_subscriptions ORDER BY site_id ASC, sort_order ASC, created_at ASC")
    fun observeAll(): Flow<List<TagSubscriptionEntity>>

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId ORDER BY sort_order ASC, created_at ASC")
    fun observeBySite(siteId: String): Flow<List<TagSubscriptionEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope)")
    fun observeExists(siteId: String, slug: String, scope: SearchScope): Flow<Boolean>

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId ORDER BY sort_order ASC, created_at ASC")
    suspend fun getBySite(siteId: String): List<TagSubscriptionEntity>

    @Query("SELECT * FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    suspend fun getOne(siteId: String, slug: String, scope: SearchScope): TagSubscriptionEntity?

    @Query("SELECT MAX(sort_order) FROM tag_subscriptions WHERE site_id = :siteId")
    suspend fun getMaxSortOrder(siteId: String): Int?

    @Query("SELECT * FROM tag_subscriptions ORDER BY site_id ASC, sort_order ASC, created_at ASC")
    suspend fun getAll(): List<TagSubscriptionEntity>

    @Upsert
    suspend fun upsert(entity: TagSubscriptionEntity)

    @Upsert
    suspend fun upsertAll(entities: List<TagSubscriptionEntity>)

    @Query("UPDATE tag_subscriptions SET label = :label WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    suspend fun updateLabel(siteId: String, slug: String, scope: SearchScope, label: String)

    @Query("UPDATE tag_subscriptions SET sort_order = :sortOrder WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    suspend fun updateSortOrder(siteId: String, slug: String, scope: SearchScope, sortOrder: Int)

    @Query("DELETE FROM tag_subscriptions WHERE site_id = :siteId AND slug = :slug AND scope = :scope")
    suspend fun delete(siteId: String, slug: String, scope: SearchScope)

    @Query("DELETE FROM tag_subscriptions WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM tag_subscriptions")
    suspend fun deleteAll()
}

@Dao
interface SavedSearchDao {
    @Query("SELECT * FROM saved_searches ORDER BY created_at DESC")
    fun observeAll(): Flow<List<SavedSearchEntity>>

    @Query("SELECT * FROM saved_searches WHERE id = :id")
    fun observeById(id: String): Flow<SavedSearchEntity?>

    @Query("SELECT * FROM saved_searches WHERE id = :id")
    suspend fun getById(id: String): SavedSearchEntity?

    @Query("SELECT * FROM saved_searches ORDER BY created_at DESC")
    suspend fun getAll(): List<SavedSearchEntity>

    @Upsert
    suspend fun upsert(entity: SavedSearchEntity)

    @Upsert
    suspend fun upsertAll(entities: List<SavedSearchEntity>)

    @Query("UPDATE saved_searches SET name = :name WHERE id = :id")
    suspend fun updateName(id: String, name: String)

    @Query("UPDATE saved_searches SET last_checked_at = :checkedAt WHERE id = :id")
    suspend fun updateLastCheckedAt(id: String, checkedAt: Long)

    @Query("DELETE FROM saved_searches WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM saved_searches")
    suspend fun deleteAll()
}
