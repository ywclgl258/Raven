package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.InboxDismissedEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class SubscriptionInboxStore(
    private val updateInboxDao: UpdateInboxDao,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val libraryQueryDao: LibraryQueryDao?,
) {
    fun observeInbox(): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeUnreadInbox(includeUnlocked: Boolean = true): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeUnread().map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = includeUnlocked)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCount(includeUnlocked: Boolean = true): Flow<Int> = when {
        privateLibrary == null -> updateInboxDao.observeUnreadCount()
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                libraryQueryDao.observeVisibleUnreadInboxCount(
                    hiddenSites = hidden.ifEmpty { listOf("") },
                    noHiddenSites = hidden.isEmpty(),
                    revealPrivate = policy.revealPrivate,
                )
            }
        }
        else -> observeUnreadInbox(includeUnlocked).map { rows -> rows.size }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCountBySourceKind(sourceKind: InboxSourceKind): Flow<Int> = when {
        privateLibrary == null -> updateInboxDao.observeUnreadCountBySourceKind(sourceKind)
        libraryQueryDao != null -> privateLibrary.observe(includeUnlocked = true).flatMapLatest { policy ->
            if (policy.restoring) {
                flowOf(0)
            } else {
                val hidden = policy.hiddenSiteIds.map { it.value }
                libraryQueryDao.observeVisibleUnreadInboxCountBySourceKind(
                    sourceKind = sourceKind,
                    hiddenSites = hidden.ifEmpty { listOf("") },
                    noHiddenSites = hidden.isEmpty(),
                    revealPrivate = policy.revealPrivate,
                )
            }
        }
        else -> observeUnreadInbox().map { rows -> rows.count { it.sourceKind == sourceKind } }
    }

    fun observeInboxBySource(
        sourceKind: InboxSourceKind,
        sourceId: String,
    ): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeBySource(sourceKind, sourceId).map { rows -> rows.map { it.toDomain() } }
            .filterInboxVisibility(includeUnlocked = true)

    fun observeInboxBySite(siteId: SiteId): Flow<List<UpdateInboxItem>> =
        updateInboxDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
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
            val existingById = normalized
                .map { it.id }
                .distinct()
                .chunked(SubscriptionRepository.SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> updateInboxDao.getByIds(chunk) }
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
            updateInboxDao.upsertAll(merged)
            updateInboxDao.prune(UpdateInboxDao.MAX_INBOX_ITEMS)
        }
    }

    suspend fun markRead(id: String) {
        updateInboxDao.setRead(id, isRead = true)
    }

    suspend fun markRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        transactionRunner {
            ids.distinct().chunked(SubscriptionRepository.SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                updateInboxDao.markReadByIds(chunk)
            }
        }
    }

    suspend fun markUnread(id: String) {
        updateInboxDao.setRead(id, isRead = false)
    }

    suspend fun markAllRead() {
        updateInboxDao.markAllRead()
    }

    suspend fun markAllReadBySourceKind(sourceKind: InboxSourceKind) {
        updateInboxDao.markAllReadBySourceKind(sourceKind)
    }

    suspend fun markAllReadBySource(sourceKind: InboxSourceKind, sourceId: String) {
        updateInboxDao.markAllReadBySource(sourceKind, sourceId)
    }

    suspend fun deleteInboxItem(id: String) {
        updateInboxDao.deleteById(id)
    }

    /**
     * Removes an inbox entry and remembers it as dismissed, so the next sync does not re-add the
     * same item as "newly discovered".
     */
    suspend fun dismissInboxItem(entry: UpdateInboxItem) {
        val dao = inboxDismissedDao ?: run {
            updateInboxDao.deleteById(entry.id)
            return
        }
        transactionRunner {
            updateInboxDao.deleteById(entry.id)
            dao.upsert(
                InboxDismissedEntity(
                    entryKey = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}",
                    sourceKind = entry.sourceKind,
                    sourceId = entry.sourceId,
                    itemKey = entry.item.compositeKey,
                    dismissedAt = clock(),
                ),
            )
            dao.prune(SubscriptionRepository.MAX_DISMISSED_INBOX_KEYS)
        }
    }

    suspend fun dismissedInboxKeys(sourceKind: InboxSourceKind, sourceId: String): Set<String> =
        inboxDismissedDao?.itemKeysForSource(sourceKind, sourceId)?.toSet() ?: emptySet()

    suspend fun clearInboxBySource(sourceKind: InboxSourceKind, sourceId: String) {
        updateInboxDao.deleteBySource(sourceKind, sourceId)
    }
}
