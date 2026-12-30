package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.entity.RoomBlockedTermEntity
import com.raven.app.core.database.entity.RoomInboxDismissedEntity
import com.raven.app.core.database.entity.RoomSearchHistoryEntity
import com.raven.app.core.database.entity.RoomUpdateInboxEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomInboxDismissedDao : InboxDismissedDao {
    @Upsert
    suspend fun roomUpsert(entity: RoomInboxDismissedEntity)

    override suspend fun upsert(entity: InboxDismissedEntity) =
        roomUpsert(entity.toRoomRow())

    @Query("SELECT item_key FROM inbox_dismissed WHERE source_kind = :sourceKind AND source_id = :sourceId")
    override suspend fun itemKeysForSource(sourceKind: InboxSourceKind, sourceId: String): List<String>

    @Query("DELETE FROM inbox_dismissed WHERE source_kind = :sourceKind AND source_id = :sourceId")
    override suspend fun deleteBySource(sourceKind: InboxSourceKind, sourceId: String)

    @Query(
        "DELETE FROM inbox_dismissed WHERE entry_key NOT IN " +
            "(SELECT entry_key FROM inbox_dismissed ORDER BY dismissed_at DESC LIMIT :limit)",
    )
    override suspend fun prune(limit: Int)
}

@Dao
interface RoomUpdateInboxDao : UpdateInboxDao {
    @Query("SELECT * FROM update_inbox ORDER BY discovered_at DESC")
    fun roomObserveAll(): Flow<List<RoomUpdateInboxEntity>>

    override fun observeAll(): Flow<List<UpdateInboxEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomUpdateInboxEntity::toRecord) }

    @Query("SELECT * FROM update_inbox WHERE is_read = 0 ORDER BY discovered_at DESC")
    fun roomObserveUnread(): Flow<List<RoomUpdateInboxEntity>>

    override fun observeUnread(): Flow<List<UpdateInboxEntity>> =
        roomObserveUnread().map { rows -> rows.map(RoomUpdateInboxEntity::toRecord) }

    @Query("SELECT COUNT(*) FROM update_inbox WHERE is_read = 0")
    override fun observeUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM update_inbox WHERE is_read = 0 AND source_kind = :sourceKind")
    override fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int>

    @Query("SELECT * FROM update_inbox WHERE source_kind = :sourceKind AND source_id = :sourceId ORDER BY discovered_at DESC")
    fun roomObserveBySource(sourceKind: InboxSourceKind, sourceId: String): Flow<List<RoomUpdateInboxEntity>>

    override fun observeBySource(sourceKind: InboxSourceKind, sourceId: String): Flow<List<UpdateInboxEntity>> =
        roomObserveBySource(sourceKind, sourceId).map { rows -> rows.map(RoomUpdateInboxEntity::toRecord) }

    @Query("SELECT * FROM update_inbox WHERE site_id = :siteId ORDER BY discovered_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomUpdateInboxEntity>>

    override fun observeBySite(siteId: String): Flow<List<UpdateInboxEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomUpdateInboxEntity::toRecord) }

    @Query("SELECT * FROM update_inbox WHERE id IN (:ids)")
    suspend fun roomGetByIds(ids: List<String>): List<RoomUpdateInboxEntity>

    override suspend fun getByIds(ids: List<String>): List<UpdateInboxEntity> =
        roomGetByIds(ids).map(RoomUpdateInboxEntity::toRecord)

    @Query("SELECT * FROM update_inbox ORDER BY discovered_at DESC")
    suspend fun roomGetAll(): List<RoomUpdateInboxEntity>

    override suspend fun getAll(): List<UpdateInboxEntity> =
        roomGetAll().map(RoomUpdateInboxEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomUpdateInboxEntity)

    override suspend fun upsert(entity: UpdateInboxEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomUpdateInboxEntity>)

    override suspend fun upsertAll(entities: List<UpdateInboxEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("UPDATE update_inbox SET is_read = :isRead WHERE id = :id")
    override suspend fun setRead(id: String, isRead: Boolean)

    @Query("UPDATE update_inbox SET is_read = 1 WHERE id IN (:ids)")
    override suspend fun markReadByIds(ids: List<String>)

    @Query("UPDATE update_inbox SET is_read = 1 WHERE is_read = 0")
    override suspend fun markAllRead()

    @Query("UPDATE update_inbox SET is_read = 1 WHERE is_read = 0 AND source_kind = :sourceKind")
    override suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind)

    @Query("UPDATE update_inbox SET is_read = 1 WHERE is_read = 0 AND source_kind = :sourceKind AND source_id = :sourceId")
    override suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String)

    @Query("DELETE FROM update_inbox WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM update_inbox WHERE source_kind = :sourceKind AND source_id = :sourceId")
    override suspend fun deleteBySource(sourceKind: InboxSourceKind, sourceId: String)

    @Query("DELETE FROM update_inbox")
    override suspend fun deleteAll()

    @Query(
        """
        DELETE FROM update_inbox
        WHERE id NOT IN (
            SELECT id FROM update_inbox
            ORDER BY discovered_at DESC
            LIMIT :limit
        )
        """,
    )
    override suspend fun prune(limit: Int)
}

@Dao
interface RoomBlockedTermDao : BlockedTermDao {
    @Query("SELECT * FROM blocked_terms ORDER BY site_id ASC, created_at DESC")
    fun roomObserveAll(): Flow<List<RoomBlockedTermEntity>>

    override fun observeAll(): Flow<List<BlockedTermEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomBlockedTermEntity::toRecord) }

    @Query("SELECT * FROM blocked_terms WHERE site_id = :siteId ORDER BY created_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomBlockedTermEntity>>

    override fun observeBySite(siteId: String): Flow<List<BlockedTermEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomBlockedTermEntity::toRecord) }

    @Query("SELECT EXISTS(SELECT 1 FROM blocked_terms WHERE site_id = :siteId AND term = :term)")
    override suspend fun exists(siteId: String, term: String): Boolean

    @Query("SELECT * FROM blocked_terms ORDER BY site_id ASC, created_at DESC")
    suspend fun roomGetAll(): List<RoomBlockedTermEntity>

    override suspend fun getAll(): List<BlockedTermEntity> =
        roomGetAll().map(RoomBlockedTermEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomBlockedTermEntity)

    override suspend fun upsert(entity: BlockedTermEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomBlockedTermEntity>)

    override suspend fun upsertAll(entities: List<BlockedTermEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM blocked_terms WHERE site_id = :siteId AND term = :term")
    override suspend fun delete(siteId: String, term: String)

    @Query("DELETE FROM blocked_terms WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM blocked_terms")
    override suspend fun deleteAll()
}

@Dao
interface RoomSearchHistoryDao : SearchHistoryDao {
    @Query("SELECT * FROM search_history WHERE site_id = :siteId ORDER BY searched_at DESC LIMIT :limit")
    fun roomObserveBySite(siteId: String, limit: Int): Flow<List<RoomSearchHistoryEntity>>

    override fun observeBySite(siteId: String, limit: Int): Flow<List<SearchHistoryEntity>> =
        roomObserveBySite(siteId, limit).map { rows -> rows.map(RoomSearchHistoryEntity::toRecord) }

    @Query("SELECT * FROM search_history ORDER BY searched_at DESC LIMIT :limit")
    fun roomObserveAll(limit: Int): Flow<List<RoomSearchHistoryEntity>>

    override fun observeAll(limit: Int): Flow<List<SearchHistoryEntity>> =
        roomObserveAll(limit).map { rows -> rows.map(RoomSearchHistoryEntity::toRecord) }

    @Query("SELECT * FROM search_history ORDER BY site_id ASC, searched_at DESC")
    suspend fun roomGetAll(): List<RoomSearchHistoryEntity>

    override suspend fun getAll(): List<SearchHistoryEntity> =
        roomGetAll().map(RoomSearchHistoryEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomSearchHistoryEntity)

    override suspend fun upsert(entity: SearchHistoryEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomSearchHistoryEntity>)

    override suspend fun upsertAll(entities: List<SearchHistoryEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM search_history WHERE site_id = :siteId AND query = :query AND scope = :scope")
    override suspend fun delete(siteId: String, query: String, scope: SearchScope)

    @Query("DELETE FROM search_history WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM search_history")
    override suspend fun deleteAll()

    @Transaction
    override suspend fun removeByQueryAndScope(query: String, scope: SearchScope) =
        super<SearchHistoryDao>.removeByQueryAndScope(query, scope)

    @Query(
        """
        DELETE FROM search_history
        WHERE site_id = :siteId
          AND rowid NOT IN (
            SELECT rowid FROM search_history
            WHERE site_id = :siteId
            ORDER BY searched_at DESC
            LIMIT :limit
          )
        """,
    )
    override suspend fun pruneSite(siteId: String, limit: Int)
}
