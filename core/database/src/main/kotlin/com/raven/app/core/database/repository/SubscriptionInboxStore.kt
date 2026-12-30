package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.rustRunner
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class SubscriptionInboxStore(
    private val updateInboxDao: UpdateInboxDao? = null,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val libraryQueryDao: LibraryQueryDao?,
) {
    fun observeInbox(): Flow<List<UpdateInboxItem>> =
        transactionRunner.read(Select.Inbox, native = { inbox(it) }) {
            checkNotNull(updateInboxDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeUnreadInbox(includeUnlocked: Boolean = true): Flow<List<UpdateInboxItem>> =
        transactionRunner.read(Select.Unread, native = { inbox(it) }) {
            checkNotNull(updateInboxDao).observeUnread()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = includeUnlocked)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCount(includeUnlocked: Boolean = true): Flow<Int> = when {
        privateLibrary == null -> transactionRunner.read(Select.UnreadCount, native = { unread(it) }) {
            checkNotNull(updateInboxDao).observeUnreadCount()
        }
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                transactionRunner.read(
                    Select.VisibleUnread, policy.revealPrivate, *hidden.toTypedArray(),
                    native = { visibleUnread(it) },
                ) {
                    libraryQueryDao.observeVisibleUnreadInboxCount(
                        hiddenSites = hidden.ifEmpty { listOf("") },
                        noHiddenSites = hidden.isEmpty(),
                        revealPrivate = policy.revealPrivate,
                    )
                }
            }
        }
        else -> observeUnreadInbox(includeUnlocked).map { rows -> rows.size }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int> = when {
        privateLibrary == null -> transactionRunner.read(Select.UnreadKind, sourceKind.name, native = { unread(it) }) {
            checkNotNull(updateInboxDao).observeUnreadCountBySourceKind(sourceKind)
        }
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked = true).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                transactionRunner.read(
                    Select.VisibleUnreadKind, sourceKind.name, policy.revealPrivate, *hidden.toTypedArray(),
                    native = { visibleUnread(it) },
                ) {
                    libraryQueryDao.observeVisibleUnreadInboxCountBySourceKind(
                        sourceKind = sourceKind,
                        hiddenSites = hidden.ifEmpty { listOf("") },
                        noHiddenSites = hidden.isEmpty(),
                        revealPrivate = policy.revealPrivate,
                    )
                }
            }
        }
        else -> observeUnreadInbox().map { rows -> rows.count { it.sourceKind == sourceKind } }
    }

    fun observeInboxBySource(
        sourceKind: InboxSourceKind,
        sourceId: String,
    ): Flow<List<UpdateInboxItem>> =
        transactionRunner.read(Select.InboxBySource, sourceKind.name, sourceId, native = { inbox(it) }) {
            checkNotNull(updateInboxDao).observeBySource(sourceKind, sourceId)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeInboxBySite(siteId: SiteId): Flow<List<UpdateInboxItem>> =
        transactionRunner.read(Select.InboxBySite, siteId.value, native = { inbox(it) }) {
            checkNotNull(updateInboxDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    private fun Flow<List<UpdateInboxItem>>.filterInboxVisibility(includeUnlocked: Boolean): Flow<List<UpdateInboxItem>> =
        withLibraryVisibility(privateLibrary, includeUnlocked) { items, policy ->
            if (policy == null) items
            else items.filter { entry ->
                if (!policy.allowsMedia(entry.item.siteId, entry.item.id)) return@filter false
                if (entry.sourceKind == InboxSourceKind.SERIES_FOLLOW) {
                    val prefix = "${entry.item.siteId.value}:"
                    val seriesId = entry.sourceId.removePrefix(prefix).takeIf { it.isNotBlank() && it != entry.sourceId }
                    if (seriesId != null && !policy.allowsMedia(entry.item.siteId, seriesId)) return@filter false
                }
                true
            }
        }

    /**
     * Upserts newly discovered inbox entries while preserving `isRead = true` for any item
     * already marked read locally.
     */
    suspend fun upsertInboxItems(items: List<UpdateInboxItem>) {
        if (items.isEmpty()) return
        transactionRunner {
            val normalized = items.map { entry ->
                if (entry.id.isNotBlank()) entry
                else entry.copy(
                    id = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}",
                )
            }
            // Resolve duplicate IDs against the same pre-sync snapshot. The last
            // payload wins while the database retains already-read flags and newer timestamps.
            if (transactionRunner.rustRunner != null && writeDistinctInTransaction(normalized.associateBy { it.id }.values)) {
                return@transactionRunner
            }
            val existingById = normalized
                .map { it.id }
                .distinct()
                .chunked(SubscriptionRepository.SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> checkNotNull(updateInboxDao).getByIds(chunk) }
                .associateBy { it.id }

            val merged = normalized.map { entry ->
                val existing = existingById[entry.id]
                val effective = if (existing != null) {
                    entry.copy(
                        isRead = existing.isRead || entry.isRead,
                        discoveredAt = maxOf(existing.discoveredAt, entry.discoveredAt),
                    )
                } else {
                    entry
                }
                effective.toEntity()
            }
            checkNotNull(updateInboxDao).upsertAll(merged)
            checkNotNull(updateInboxDao).prune(UpdateInboxDao.MAX_INBOX_ITEMS)
        }
    }

    /** Saved searches have already removed duplicate results against the same snapshot. */
    internal suspend fun writeDistinctInTransaction(entries: Collection<UpdateInboxItem>): Boolean {
        if (entries.isEmpty()) return true
        val runner = transactionRunner.rustRunner ?: return false
        checkNotNull(runner.writeBatch(Change.MergeInbox, entries.map { it.toEntity().arguments() }))
        checkNotNull(runner.write(Change.PruneInbox, UpdateInboxDao.MAX_INBOX_ITEMS))
        return true
    }

    suspend fun markRead(id: String) {
        transactionRunner.write(Change.SetRead, id, true)
            ?: checkNotNull(updateInboxDao).setRead(id, isRead = true)
    }

    suspend fun markRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val written = transactionRunner.rustRunner?.writeBatch(Change.SetRead, ids.distinct().map { arrayOf<Any?>(it, true) })
        if (written == null) transactionRunner {
            ids.distinct().chunked(SubscriptionRepository.SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                checkNotNull(updateInboxDao).markReadByIds(chunk)
            }
        }
    }

    suspend fun markUnread(id: String) {
        transactionRunner.write(Change.SetRead, id, false)
            ?: checkNotNull(updateInboxDao).setRead(id, isRead = false)
    }

    suspend fun markAllRead() {
        transactionRunner.write(Change.ReadAll)
            ?: checkNotNull(updateInboxDao).markAllRead()
    }

    suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind) {
        transactionRunner.write(Change.ReadKind, sourceKind.name)
            ?: checkNotNull(updateInboxDao).markAllReadBySourceKind(sourceKind)
    }

    suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String) {
        transactionRunner.write(Change.ReadSource, sourceKind.name, sourceId)
            ?: checkNotNull(updateInboxDao).markAllReadBySource(sourceKind, sourceId)
    }

    suspend fun deleteInboxItem(id: String) {
        transactionRunner.write(Change.DeleteInbox, id)
            ?: checkNotNull(updateInboxDao).deleteById(id)
    }

    /**
     * Removes an inbox entry and remembers it as dismissed, so the next sync does not re-add the
     * same item as "newly discovered".
     */
    suspend fun dismissInboxItem(entry: UpdateInboxItem) {
        if (transactionRunner !is RustConnectionTransactionRunner && inboxDismissedDao == null) {
            deleteInboxItem(entry.id)
            return
        }
        transactionRunner {
            deleteInboxItem(entry.id)
            val row = InboxDismissedEntity(
                entryKey = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}",
                sourceKind = entry.sourceKind,
                sourceId = entry.sourceId,
                itemKey = entry.item.compositeKey,
                dismissedAt = clock(),
            )
            val limit = SubscriptionRepository.MAX_DISMISSED_INBOX_KEYS
            val written = transactionRunner.write(
                Change.DismissInbox, row.entryKey, row.sourceKind.name, row.sourceId, row.itemKey, row.dismissedAt, limit,
            )
            if (written == null) {
                val dao = checkNotNull(inboxDismissedDao)
                dao.upsert(row)
                dao.prune(limit)
            }
        }
    }

    suspend fun dismissedInboxKeys(sourceKind: InboxSourceKind, sourceId: String): Set<String> =
        transactionRunner.read(Select.DismissedKeys, sourceKind.name, sourceId, native = { entryKeys(it) }) {
            inboxDismissedDao?.itemKeysForSource(sourceKind, sourceId).orEmpty()
        }.toSet()

    suspend fun clearInboxBySource(sourceKind: InboxSourceKind, sourceId: String) {
        transactionRunner.write(Change.DeleteSource, sourceKind.name, sourceId)
            ?: checkNotNull(updateInboxDao).deleteBySource(sourceKind, sourceId)
    }
}

internal suspend fun DatabaseTransactionRunner.removeSubscriptionInbox(
    dao: UpdateInboxDao?,
    dismissed: InboxDismissedDao?,
    kind: InboxSourceKind,
    source: String,
) {
    write(Change.DeleteSource, kind.name, source) ?: checkNotNull(dao).deleteBySource(kind, source)
    write(Change.ClearDismissals, kind.name, source) ?: dismissed?.deleteBySource(kind, source)
}
