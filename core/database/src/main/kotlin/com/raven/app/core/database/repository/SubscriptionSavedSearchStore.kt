package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal class SubscriptionSavedSearchStore(
    private val savedSearchDao: SavedSearchDao,
    private val updateInboxDao: UpdateInboxDao,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val inboxStore: SubscriptionInboxStore,
) {
    fun observeSavedSearches(): Flow<List<SavedSearch>> =
        savedSearchDao.observeAll().withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.map { it.toDomain() }.filter { search -> search.siteIds.none { policy?.allowsSite(it) == false } }
        }

    fun observeSavedSearch(id: String): Flow<SavedSearch?> =
        savedSearchDao.observeById(id).withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { search -> search.siteIds.none { policy?.allowsSite(it) == false } }
        }

    suspend fun saveSavedSearch(search: SavedSearch): SavedSearch {
        val cleanName = search.name.trim()
        require(cleanName.length in 1..SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH) {
            "SavedSearch name must be 1..${SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH} characters"
        }
        require(search.siteIds.isNotEmpty()) { "SavedSearch must target at least one site" }
        val prepared = search.copy(
            id = search.id.trim().ifBlank { UUID.randomUUID().toString() },
            name = cleanName,
            query = search.query.trim(),
            siteIds = search.siteIds.distinct(),
            createdAt = search.createdAt.takeIf { it > 0L } ?: clock(),
        )
        savedSearchDao.upsert(prepared.toEntity())
        return prepared
    }

    suspend fun renameSavedSearch(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.length in 1..SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH) {
            "SavedSearch name must be 1..${SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH} characters"
        }
        savedSearchDao.updateName(id, cleanName)
    }

    suspend fun updateLastCheckedAt(id: String, checkedAt: Long) {
        savedSearchDao.updateLastCheckedAt(id, checkedAt)
    }

    /** Commit each responding site's baseline with its inbox entries, including a successful empty page. */
    suspend fun recordSavedSearchResults(
        search: SavedSearch,
        succeeded: Set<SiteId>,
        items: List<MediaItem>,
        now: Long,
    ): Pair<Int, Boolean> = transactionRunner {
        val row = savedSearchDao.getById(search.id) ?: return@transactionRunner 0 to false
        val sites = succeeded.map { it.value }.intersect(row.siteIds.toSet())
        val kind = InboxSourceKind.SAVED_SEARCH
        val knownKeys = updateInboxDao.observeBySource(kind, row.id).first().mapTo(mutableSetOf()) {
            it.siteId + ":" + it.mediaId
        }
        knownKeys += inboxStore.dismissedInboxKeys(kind, row.id)
        // Old databases and backups can prove a site's success via observed or dismissed results.
        val previous = row.baselinedSiteIds.toMutableSet()
        if (row.lastCheckedAt != null) knownKeys.mapTo(previous) { it.substringBefore(':') }
        val entries = items.filter { it.siteId.value in sites && knownKeys.add(it.compositeKey) }.mapIndexed { index, item ->
            UpdateInboxItem(
                id = "${kind.name}:${row.id}:${item.compositeKey}", sourceKind = kind, sourceId = row.id,
                sourceLabel = row.name, item = item, discoveredAt = (now - index).coerceAtLeast(0L),
                isRead = item.siteId.value !in previous,
            )
        }
        inboxStore.upsertInboxItems(entries)
        savedSearchDao.upsert(row.copy(
            lastCheckedAt = maxOf(row.lastCheckedAt ?: 0L, now),
            baselinedSiteIds = row.siteIds.filter { it in previous || it in sites },
        ))
        entries.count { !it.isRead } to sites.any { it !in previous }
    }

    suspend fun deleteSavedSearch(id: String) {
        transactionRunner {
            savedSearchDao.deleteById(id)
            updateInboxDao.deleteBySource(InboxSourceKind.SAVED_SEARCH, id)
            inboxDismissedDao?.deleteBySource(InboxSourceKind.SAVED_SEARCH, id)
        }
    }
}
