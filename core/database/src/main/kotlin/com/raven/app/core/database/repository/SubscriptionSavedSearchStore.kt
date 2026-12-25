package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.SavedSearchDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal class SubscriptionSavedSearchStore(
    private val savedSearchDao: SavedSearchDao? = null,
    private val updateInboxDao: UpdateInboxDao? = null,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val inboxStore: SubscriptionInboxStore,
) {
    fun observeSavedSearches(): Flow<List<SavedSearch>> =
        transactionRunner.read(Select.SavedSearches, native = { savedSearches(it) }) {
            checkNotNull(savedSearchDao).observeAll()
        }.withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.map { it.toDomain() }.filter { search -> search.siteIds.none { policy?.allowsSite(it) == false } }
        }

    fun observeSavedSearch(id: String): Flow<SavedSearch?> =
        transactionRunner.read(Select.SavedSearch, id, native = { observeSearch(it) }) {
            checkNotNull(savedSearchDao).observeById(id)
        }.withLibraryVisibility(privateLibrary) { row, policy ->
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
        save(prepared.toEntity())
        return prepared
    }

    private suspend fun save(row: SavedSearchEntity) {
        transactionRunner.write(Change.SaveSavedSearch, *row.arguments()) ?: checkNotNull(savedSearchDao).upsert(row)
    }

    suspend fun renameSavedSearch(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.length in 1..SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH) {
            "SavedSearch name must be 1..${SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH} characters"
        }
        transactionRunner.write(Change.NameSearch, id, cleanName) ?: checkNotNull(savedSearchDao).updateName(id, cleanName)
    }

    suspend fun updateLastCheckedAt(id: String, checkedAt: Long) {
        transactionRunner.write(Change.CheckSearch, id, checkedAt) ?: checkNotNull(savedSearchDao).updateLastCheckedAt(id, checkedAt)
    }

    /** Commit each responding site's baseline with its inbox entries, including a successful empty page. */
    suspend fun recordSavedSearchResults(
        search: SavedSearch,
        succeeded: Set<SiteId>,
        items: List<MediaItem>,
        now: Long,
    ): Pair<Int, Boolean> = transactionRunner {
        val row =
            transactionRunner.read(Select.SavedSearch, search.id, native = { savedSearch(it) }) {
                checkNotNull(savedSearchDao).getById(search.id)
            } ?: return@transactionRunner 0 to false
        val kind = InboxSourceKind.SAVED_SEARCH
        val known = transactionRunner.read(Select.InboxKeys, kind.name, row.id, native = { entryKeys(it) }) {
            checkNotNull(updateInboxDao).observeBySource(kind, row.id).first().map { it.siteId + ":" + it.mediaId }
        }
        val dismissed = inboxStore.dismissedInboxKeys(kind, row.id)
        val merge = row.nativeSearchMerge(succeeded, known, dismissed, items, now)
            ?: row.kotlinSearchMerge(succeeded, known, dismissed, items, now)
        if (!inboxStore.writeDistinctInTransaction(merge.entries)) inboxStore.upsertInboxItems(merge.entries)
        save(merge.search)
        merge.outcome
    }

    suspend fun deleteSavedSearch(id: String) {
        transactionRunner {
            transactionRunner.write(Change.RemoveSearch, id) ?: checkNotNull(savedSearchDao).deleteById(id)
            transactionRunner.removeSubscriptionInbox(updateInboxDao, inboxDismissedDao, InboxSourceKind.SAVED_SEARCH, id)
        }
    }
}
