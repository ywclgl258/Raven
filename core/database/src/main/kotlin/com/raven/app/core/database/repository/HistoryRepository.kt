package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Manages video watch progress and comic/photo reading progress with automatic completion
 * threshold resolution and 500-entry per-site cap pruning.
 */
class HistoryRepository(
    private val watchProgressDao: WatchProgressDao,
    private val readingProgressDao: ReadingProgressDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxHistoryPerSite: Int = WatchProgressDao.MAX_PER_SITE,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    // ---- Watch progress ----

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeWatchProgress(limit: Int = maxHistoryPerSite, includeUnlocked: Boolean = true): Flow<List<WatchProgress>> =
        when {
            privateLibrary == null ->
                watchProgressDao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }
            libraryQueryDao != null && limit >= 0 ->
                privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
                    if (policy.restoring) {
                        flowOf(emptyList())
                    } else {
                        val hidden = policy.hiddenSiteIds.map { it.value }
                        libraryQueryDao.observeVisibleRecentWatchProgress(
                            limit = limit,
                            hiddenSites = hidden.ifEmpty { listOf("") },
                            noHiddenSites = hidden.isEmpty(),
                            revealPrivate = policy.revealPrivate,
                        ).map { rows -> rows.map { it.toDomain() } }
                    }
                }
            else ->
                observeAllWatchProgress(includeUnlocked).map { if (limit < 0) it else it.take(limit) }
        }

    fun observeAllWatchProgress(includeUnlocked: Boolean = true): Flow<List<WatchProgress>> =
        watchProgressDao.observeAll().withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(it.siteId, it.mediaId) != false } }
        }

    fun observeWatchProgressBySite(siteId: SiteId): Flow<List<WatchProgress>> =
        watchProgressDao.observeBySite(siteId.value).withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(siteId, it.mediaId) != false } }
        }

    fun observeWatchProgress(siteId: SiteId, mediaId: String): Flow<WatchProgress?> =
        watchProgressDao.observeOne(siteId.value, mediaId).withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { policy?.allowsMedia(siteId, mediaId) != false }
        }

    suspend fun getWatchProgress(siteId: SiteId, mediaId: String): WatchProgress? {
        if (privateLibrary?.current()?.allowsMedia(siteId, mediaId) == false) return null
        return watchProgressDao.getOne(siteId.value, mediaId)?.toDomain()
    }

    suspend fun saveWatchProgress(
        progress: WatchProgress,
        bypassIncognito: Boolean = false,
    ): WatchProgress {
        require(progress.mediaId.isNotBlank()) { "WatchProgress.mediaId must not be blank" }
        val resolved = CompletionPolicy.resolveWatchProgress(progress)
        if (!bypassIncognito && isIncognito(resolved.siteId)) {
            return resolved
        }
        transactionRunner {
            watchProgressDao.upsert(resolved.toEntity())
            watchProgressDao.pruneSite(resolved.siteId.value, maxHistoryPerSite)
        }
        return resolved
    }

    suspend fun removeWatchProgress(siteId: SiteId, mediaId: String) {
        watchProgressDao.delete(siteId.value, mediaId)
    }

    suspend fun clearWatchProgress(siteId: SiteId) {
        watchProgressDao.deleteBySite(siteId.value)
    }

    suspend fun clearAllWatchProgress() {
        watchProgressDao.deleteAll()
    }

    // ---- Reading progress ----

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeReadingProgress(limit: Int = maxHistoryPerSite, includeUnlocked: Boolean = true): Flow<List<ReadingProgress>> =
        when {
            privateLibrary == null ->
                readingProgressDao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }
            libraryQueryDao != null && limit >= 0 ->
                privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
                    if (policy.restoring) {
                        flowOf(emptyList())
                    } else {
                        val hidden = policy.hiddenSiteIds.map { it.value }
                        libraryQueryDao.observeVisibleRecentReadingProgress(
                            limit = limit,
                            hiddenSites = hidden.ifEmpty { listOf("") },
                            noHiddenSites = hidden.isEmpty(),
                            revealPrivate = policy.revealPrivate,
                        ).map { rows -> rows.map { it.toDomain() } }
                    }
                }
            else ->
                observeAllReadingProgress(includeUnlocked).map { if (limit < 0) it else it.take(limit) }
        }

    fun observeAllReadingProgress(includeUnlocked: Boolean = true): Flow<List<ReadingProgress>> =
        readingProgressDao.observeAll().withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(it.siteId, it.workId) != false } }
        }

    fun observeReadingProgressBySite(siteId: SiteId): Flow<List<ReadingProgress>> =
        readingProgressDao.observeBySite(siteId.value).withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(siteId, it.workId) != false } }
        }

    fun observeReadingHistory(): Flow<List<ReadingProgress>> =
        observeAllReadingProgress().map { it.latestReadingByWork() }

    fun observeReadingHistoryBySite(siteId: SiteId): Flow<List<ReadingProgress>> =
        observeReadingProgressBySite(siteId).map { it.latestReadingByWork() }

    fun observeReadingProgress(siteId: SiteId, mediaId: String): Flow<ReadingProgress?> =
        readingProgressDao.observeOne(siteId.value, mediaId).withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { policy?.allowsMedia(siteId, it.workId) != false }
        }

    suspend fun getReadingProgress(siteId: SiteId, mediaId: String): ReadingProgress? =
        readingProgressDao.getOne(siteId.value, mediaId)?.toDomain()?.takeIf {
            privateLibrary?.current()?.allowsMedia(siteId, it.workId) != false
        }

    suspend fun saveReadingProgress(
        progress: ReadingProgress,
        bypassIncognito: Boolean = false,
    ): ReadingProgress {
        require(progress.mediaId.isNotBlank()) { "ReadingProgress.mediaId must not be blank" }
        val resolved = CompletionPolicy.resolveReadingProgress(progress)
        if (!bypassIncognito && isIncognito(resolved.siteId)) {
            return resolved
        }
        return transactionRunner {
            val previous = readingProgressDao.getOne(progress.siteId.value, progress.mediaId)
            if (previous != null && previous.updatedAt > resolved.updatedAt) return@transactionRunner previous.toDomain()
            val entity = resolved.toEntity()
            val saved = if (previous?.seriesId != null && (entity.seriesId == null || entity.seriesId == previous.seriesId)) {
                entity.copy(
                    seriesId = previous.seriesId,
                    seriesTitle = entity.seriesTitle ?: previous.seriesTitle,
                    seriesUrl = entity.seriesUrl ?: previous.seriesUrl,
                )
            } else entity
            readingProgressDao.upsert(saved)
            readingProgressDao.pruneSite(resolved.siteId.value, maxHistoryPerSite)
            saved.toDomain()
        }
    }

    suspend fun removeReadingProgress(siteId: SiteId, mediaId: String) {
        readingProgressDao.delete(siteId.value, mediaId)
    }

    suspend fun removeReadingHistory(siteId: SiteId, workId: String) {
        readingProgressDao.deleteWork(siteId.value, workId)
    }

    /** Older opaque chapter IDs can only be associated once the site's catalogue identifies their parent. */
    suspend fun linkReadingChapters(
        siteId: SiteId,
        seriesId: String,
        seriesTitle: String?,
        seriesUrl: String?,
        chapterIds: List<String>,
    ) {
        transactionRunner {
            // Leave room for the other bound parameters on older Android SQLite versions.
            chapterIds.chunked(900).forEach { ids ->
                readingProgressDao.linkChapters(siteId.value, seriesId, seriesTitle, seriesUrl, ids)
            }
        }
    }

    suspend fun clearReadingProgress(siteId: SiteId) {
        readingProgressDao.deleteBySite(siteId.value)
    }

    suspend fun clearAllReadingProgress() {
        readingProgressDao.deleteAll()
    }

    /** Clears the library UI's scope, with watch and reading progress committed together. */
    suspend fun clearVisibleHistory(siteId: SiteId?): Unit = transactionRunner {
        val policy = privateLibrary?.policyForBulkMutation()
        if (siteId != null && policy?.allowsSite(siteId) == false) return@transactionRunner
        if (policy == null || policy.revealPrivate || !policy.hasPrivateData) {
            if (siteId == null) {
                clearAllWatchProgress()
                clearAllReadingProgress()
            } else {
                clearWatchProgress(siteId)
                clearReadingProgress(siteId)
            }
            return@transactionRunner
        }
        watchProgressDao.getAll().forEach { row ->
            val site = SiteId.of(row.siteId)
            if ((siteId == null || site == siteId) && policy.allowsMedia(site, row.mediaId)) {
                watchProgressDao.delete(row.siteId, row.mediaId)
            }
        }
        readingProgressDao.getAll().forEach { row ->
            val site = SiteId.of(row.siteId)
            if ((siteId == null || site == siteId) && policy.allowsMedia(site, row.mediaId) &&
                (row.seriesId.isNullOrBlank() || policy.allowsMedia(site, row.seriesId))
            ) {
                readingProgressDao.delete(row.siteId, row.mediaId)
            }
        }
    }
}
