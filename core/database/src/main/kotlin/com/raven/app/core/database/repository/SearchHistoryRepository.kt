package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

// The encrypted backup format rejects longer search queries.
internal const val BACKUP_SEARCH_QUERY_MAX_LENGTH = 2_048

/**
 * Manages per-site recent search history, automatically capped at 30 entries per site.
 */
class SearchHistoryRepository(
    private val searchHistoryDao: SearchHistoryDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxEntriesPerSite: Int = SearchHistoryDao.MAX_PER_SITE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    fun observeBySite(
        siteId: SiteId,
        limit: Int = maxEntriesPerSite,
    ): Flow<List<SearchHistoryEntry>> =
        searchHistoryDao.observeBySite(siteId.value, limit)
            .map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SearchHistoryEntry::siteId, { "" })

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAll(limit: Int = maxEntriesPerSite): Flow<List<SearchHistoryEntry>> {
        if (privateLibrary != null && libraryQueryDao != null) {
            return privateLibrary.observe().flatMapLatest { policy ->
                if (policy.restoring) {
                    flowOf(emptyList())
                } else {
                    val hidden = policy.hiddenSiteIds.map { it.value }
                    libraryQueryDao.observeVisibleSearchHistory(
                        limit = limit,
                        hiddenSites = hidden.ifEmpty { listOf("") },
                        noHiddenSites = hidden.isEmpty(),
                        revealPrivate = policy.revealPrivate,
                    ).map { rows -> rows.map { it.toDomain() } }
                }
            }
        }
        val queryLimit = if (privateLibrary == null) limit else Int.MAX_VALUE
        return searchHistoryDao.observeAll(queryLimit)
            .map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SearchHistoryEntry::siteId, { "" })
            .map { rows -> if (rows.size > limit) rows.take(limit) else rows }
    }

    suspend fun recordSearch(
        siteId: SiteId,
        query: String,
        scope: SearchScope = SearchScope.ALL,
        bypassIncognito: Boolean = false,
    ): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > BACKUP_SEARCH_QUERY_MAX_LENGTH) return false
        if (!bypassIncognito && isIncognito(siteId)) return false
        transactionRunner {
            searchHistoryDao.upsert(
                SearchHistoryEntity(
                    siteId = siteId.value,
                    query = trimmed,
                    scope = scope,
                    searchedAt = clock(),
                ),
            )
            searchHistoryDao.pruneSite(siteId.value, maxEntriesPerSite)
        }
        return true
    }

    suspend fun removeEntry(siteId: SiteId, query: String, scope: SearchScope) {
        searchHistoryDao.delete(siteId.value, query.trim(), scope)
    }

    suspend fun removeByQueryAndScope(query: String, scope: SearchScope) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        if (libraryQueryDao != null) {
            libraryQueryDao.deleteSearchHistoryByQueryAndScope(trimmed, scope)
        } else {
            transactionRunner {
                searchHistoryDao.removeByQueryAndScope(trimmed, scope)
            }
        }
    }

    suspend fun clearSite(siteId: SiteId) {
        searchHistoryDao.deleteBySite(siteId.value)
    }

    suspend fun clearAll() {
        searchHistoryDao.clearAll()
    }
}
