package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import kotlinx.coroutines.flow.Flow

interface InboxDismissedDao {
    suspend fun upsert(entity: InboxDismissedEntity)

    suspend fun itemKeysForSource(sourceKind: InboxSourceKind, sourceId: String): List<String>

    suspend fun deleteBySource(sourceKind: InboxSourceKind, sourceId: String)

    /** Keeps the tombstone table bounded; oldest dismissals are dropped first. */
    suspend fun prune(limit: Int)
}

interface UpdateInboxDao {
    fun observeAll(): Flow<List<UpdateInboxEntity>>

    fun observeUnread(): Flow<List<UpdateInboxEntity>>

    fun observeUnreadCount(): Flow<Int>

    fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int>

    fun observeBySource(sourceKind: InboxSourceKind, sourceId: String): Flow<List<UpdateInboxEntity>>

    fun observeBySite(siteId: String): Flow<List<UpdateInboxEntity>>

    suspend fun getByIds(ids: List<String>): List<UpdateInboxEntity>

    suspend fun getAll(): List<UpdateInboxEntity>

    suspend fun upsert(entity: UpdateInboxEntity)

    suspend fun upsertAll(entities: List<UpdateInboxEntity>)

    suspend fun setRead(id: String, isRead: Boolean)

    suspend fun markReadByIds(ids: List<String>)

    suspend fun markAllRead()

    suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind)

    suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String)

    suspend fun deleteById(id: String)

    suspend fun deleteBySource(sourceKind: InboxSourceKind, sourceId: String)

    suspend fun deleteAll()

    suspend fun prune(limit: Int = MAX_INBOX_ITEMS)

    companion object {
        const val MAX_INBOX_ITEMS: Int = 10_000
    }
}

interface BlockedTermDao {
    fun observeAll(): Flow<List<BlockedTermEntity>>

    fun observeBySite(siteId: String): Flow<List<BlockedTermEntity>>

    suspend fun exists(siteId: String, term: String): Boolean

    suspend fun getAll(): List<BlockedTermEntity>

    suspend fun upsert(entity: BlockedTermEntity)

    suspend fun upsertAll(entities: List<BlockedTermEntity>)

    suspend fun delete(siteId: String, term: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}

interface SearchHistoryDao {
    fun observeBySite(siteId: String, limit: Int = MAX_PER_SITE): Flow<List<SearchHistoryEntity>>

    fun observeAll(limit: Int = MAX_PER_SITE): Flow<List<SearchHistoryEntity>>

    suspend fun getAll(): List<SearchHistoryEntity>

    suspend fun upsert(entity: SearchHistoryEntity)

    suspend fun upsertAll(entities: List<SearchHistoryEntity>)

    suspend fun delete(siteId: String, query: String, scope: SearchScope)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()

    suspend fun clearAll() {
        deleteAll()
    }

    suspend fun removeByQueryAndScope(query: String, scope: SearchScope) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        getAll()
            .filter { it.query == trimmed && it.scope == scope }
            .forEach { delete(it.siteId, it.query, it.scope) }
    }

    suspend fun pruneSite(siteId: String, limit: Int = MAX_PER_SITE)

    companion object {
        const val MAX_PER_SITE: Int = 30
    }
}
