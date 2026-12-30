package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.model.SearchScope
import kotlinx.coroutines.flow.Flow

interface TagSubscriptionDao {
    fun observeAll(): Flow<List<TagSubscriptionEntity>>

    fun observeBySite(siteId: String): Flow<List<TagSubscriptionEntity>>

    fun observeExists(siteId: String, slug: String, scope: SearchScope): Flow<Boolean>

    suspend fun getBySite(siteId: String): List<TagSubscriptionEntity>

    suspend fun getOne(siteId: String, slug: String, scope: SearchScope): TagSubscriptionEntity?

    suspend fun getMaxSortOrder(siteId: String): Int?

    suspend fun getAll(): List<TagSubscriptionEntity>

    suspend fun upsert(entity: TagSubscriptionEntity)

    suspend fun upsertAll(entities: List<TagSubscriptionEntity>)

    suspend fun updateLabel(siteId: String, slug: String, scope: SearchScope, label: String)

    suspend fun updateSortOrder(siteId: String, slug: String, scope: SearchScope, sortOrder: Int)

    suspend fun delete(siteId: String, slug: String, scope: SearchScope)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface SavedSearchDao {
    fun observeAll(): Flow<List<SavedSearchEntity>>

    fun observeById(id: String): Flow<SavedSearchEntity?>

    suspend fun getById(id: String): SavedSearchEntity?

    suspend fun getAll(): List<SavedSearchEntity>

    suspend fun upsert(entity: SavedSearchEntity)

    suspend fun upsertAll(entities: List<SavedSearchEntity>)

    suspend fun updateName(id: String, name: String)

    suspend fun updateLastCheckedAt(id: String, checkedAt: Long)

    suspend fun deleteById(id: String)

    suspend fun deleteAll()
}
