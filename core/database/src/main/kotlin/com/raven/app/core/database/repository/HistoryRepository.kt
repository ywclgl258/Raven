package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.ProgressIdentity
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.domain.readingHistoryByWork
import com.raven.app.core.database.domain.uniqueChapterIds
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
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
    private val watchProgressDao: WatchProgressDao? = null,
    private val readingProgressDao: ReadingProgressDao? = null,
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
                transactionRunner.read(Select.RecentWatch, limit, native = { watches(it) }) {
                    checkNotNull(watchProgressDao).observeRecent(limit)
                }.map { rows -> rows.map { it.toDomain() } }
            libraryQueryDao != null && limit >= 0 ->
                privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
                    if (policy.restoring) {
                        flowOf(emptyList())
                    } else {
                        val hidden = policy.hiddenSiteIds.map { it.value }
                        transactionRunner.read(
                            Select.VisibleWatch, policy.revealPrivate, *hidden.toTypedArray(), limit,
                            native = { visibleWatches(it) },
                        ) {
                            libraryQueryDao.observeVisibleRecentWatchProgress(
                                limit = limit,
                                hiddenSites = hidden.ifEmpty { listOf("") },
                                noHiddenSites = hidden.isEmpty(),
                                revealPrivate = policy.revealPrivate,
                            )
                        }.map { rows -> rows.map { it.toDomain() } }
                    }
                }
            else ->
                observeAllWatchProgress(includeUnlocked).map { if (limit < 0) it else it.take(limit) }
        }

    fun observeAllWatchProgress(includeUnlocked: Boolean = true): Flow<List<WatchProgress>> =
        transactionRunner.read(Select.Watches, native = { watches(it) }) {
            checkNotNull(watchProgressDao).observeAll()
        }.withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(it.siteId, it.mediaId) != false } }
        }

    fun observeWatchProgressBySite(siteId: SiteId): Flow<List<WatchProgress>> =
        transactionRunner.read(Select.WatchesBySite, siteId.value, native = { watches(it) }) {
            checkNotNull(watchProgressDao).observeBySite(siteId.value)
        }.withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(siteId, it.mediaId) != false } }
        }

    fun observeWatchProgress(siteId: SiteId, mediaId: String): Flow<WatchProgress?> =
        transactionRunner.read(Select.Watch, siteId.value, mediaId, native = { observeWatch(it) }) {
            checkNotNull(watchProgressDao).observeOne(siteId.value, mediaId)
        }.withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { policy?.allowsMedia(siteId, mediaId) != false }
        }

    suspend fun getWatchProgress(siteId: SiteId, mediaId: String): WatchProgress? {
        if (privateLibrary?.current()?.allowsMedia(siteId, mediaId) == false) return null
        return transactionRunner.read(Select.Watch, siteId.value, mediaId, native = { watch(it) }) {
            checkNotNull(watchProgressDao).getOne(siteId.value, mediaId)
        }?.toDomain()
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
        val row = resolved.toEntity()
        val written = transactionRunner.write(
            Change.SaveWatch, row.siteId, row.mediaId, row.url, row.title, row.coverUrl,
            row.positionMs, row.durationMs, row.updatedAt, row.completed, row.quality, maxHistoryPerSite,
        )
        if (written == null) transactionRunner {
            checkNotNull(watchProgressDao).upsert(row)
            checkNotNull(watchProgressDao).pruneSite(resolved.siteId.value, maxHistoryPerSite)
        }
        return resolved
    }

    suspend fun removeWatchProgress(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteWatch, siteId.value, mediaId) ?: checkNotNull(watchProgressDao).delete(siteId.value, mediaId)
    }

    suspend fun clearWatchProgress(siteId: SiteId) {
        transactionRunner.write(Change.DeleteWatchSite, siteId.value) ?: checkNotNull(watchProgressDao).deleteBySite(siteId.value)
    }

    suspend fun clearAllWatchProgress() {
        transactionRunner.write(Change.DeleteAllWatch) ?: checkNotNull(watchProgressDao).deleteAll()
    }

    // ---- Reading progress ----

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeReadingProgress(limit: Int = maxHistoryPerSite, includeUnlocked: Boolean = true): Flow<List<ReadingProgress>> =
        when {
            privateLibrary == null ->
                transactionRunner.read(Select.RecentReading, limit, native = { readings(it) }) {
                    checkNotNull(readingProgressDao).observeRecent(limit)
                }.map { rows -> rows.map { it.toDomain() } }
            libraryQueryDao != null && limit >= 0 ->
                privateLibrary.observe(includeUnlocked).flatMapLatest { policy ->
                    if (policy.restoring) {
                        flowOf(emptyList())
                    } else {
                        val hidden = policy.hiddenSiteIds.map { it.value }
                        transactionRunner.read(
                            Select.VisibleReading, policy.revealPrivate, *hidden.toTypedArray(), limit,
                            native = { visibleReadings(it) },
                        ) {
                            libraryQueryDao.observeVisibleRecentReadingProgress(
                                limit = limit,
                                hiddenSites = hidden.ifEmpty { listOf("") },
                                noHiddenSites = hidden.isEmpty(),
                                revealPrivate = policy.revealPrivate,
                            )
                        }.map { rows -> rows.map { it.toDomain() } }
                    }
                }
            else ->
                observeAllReadingProgress(includeUnlocked).map { if (limit < 0) it else it.take(limit) }
        }

    fun observeAllReadingProgress(includeUnlocked: Boolean = true): Flow<List<ReadingProgress>> =
        transactionRunner.read(Select.Readings, native = { readings(it) }) {
            checkNotNull(readingProgressDao).observeAll()
        }.withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(it.siteId, it.workId) != false } }
        }

    fun observeReadingProgressBySite(siteId: SiteId): Flow<List<ReadingProgress>> =
        transactionRunner.read(Select.ReadingsBySite, siteId.value, native = { readings(it) }) {
            checkNotNull(readingProgressDao).observeBySite(siteId.value)
        }.withLibraryVisibility(privateLibrary) { rows, policy ->
            rows.mapNotNull { row -> row.toDomain().takeIf { policy?.allowsMedia(siteId, it.workId) != false } }
        }

    fun observeReadingHistory(): Flow<List<ReadingProgress>> =
        observeAllReadingProgress().map { it.readingHistoryByWork() }

    fun observeReadingHistoryBySite(siteId: SiteId): Flow<List<ReadingProgress>> =
        observeReadingProgressBySite(siteId).map { it.readingHistoryByWork() }

    fun observeReadingProgress(siteId: SiteId, mediaId: String): Flow<ReadingProgress?> =
        transactionRunner.read(Select.Reading, siteId.value, mediaId, native = { observeReading(it) }) {
            checkNotNull(readingProgressDao).observeOne(siteId.value, mediaId)
        }.withLibraryVisibility(privateLibrary) { row, policy ->
            row?.toDomain()?.takeIf { policy?.allowsMedia(siteId, it.workId) != false }
        }

    suspend fun getReadingProgress(siteId: SiteId, mediaId: String): ReadingProgress? =
        transactionRunner.read(Select.Reading, siteId.value, mediaId, native = { reading(it) }) {
            checkNotNull(readingProgressDao).getOne(siteId.value, mediaId)
        }?.toDomain()?.takeIf {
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
            val entity = resolved.toEntity()
            val changed = transactionRunner.write(
                Change.SaveReading, entity.siteId, entity.mediaId, entity.url, entity.title, entity.coverUrl,
                entity.kind.name, entity.currentPage, entity.totalPages, entity.scrollOffsetPx, entity.updatedAt,
                entity.completed, entity.seriesId, entity.seriesTitle, entity.seriesUrl,
            )
            if (changed != null) {
                // A stale write returns the current record. Capture before pruning, even for a zero limit.
                val current = transactionRunner.read(Select.Reading, entity.siteId, entity.mediaId, native = { reading(it) }) {
                    checkNotNull(readingProgressDao).getOne(entity.siteId, entity.mediaId)
                }
                if (changed > 0) checkNotNull(transactionRunner.write(Change.PruneReading, entity.siteId, maxHistoryPerSite))
                return@transactionRunner checkNotNull(current).toDomain()
            }
            val previous = checkNotNull(readingProgressDao).getOne(progress.siteId.value, progress.mediaId)
            if (previous != null && previous.updatedAt > resolved.updatedAt) return@transactionRunner previous.toDomain()
            val saved = if (previous?.seriesId != null && (entity.seriesId == null || entity.seriesId == previous.seriesId)) {
                entity.copy(
                    seriesId = previous.seriesId,
                    seriesTitle = entity.seriesTitle ?: previous.seriesTitle,
                    seriesUrl = entity.seriesUrl ?: previous.seriesUrl,
                )
            } else entity
            checkNotNull(readingProgressDao).upsert(saved)
            checkNotNull(readingProgressDao).pruneSite(resolved.siteId.value, maxHistoryPerSite)
            saved.toDomain()
        }
    }

    suspend fun removeReadingProgress(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteReading, siteId.value, mediaId) ?: checkNotNull(readingProgressDao).delete(siteId.value, mediaId)
    }

    suspend fun removeReadingHistory(siteId: SiteId, workId: String) {
        transactionRunner.write(Change.DeleteWork, siteId.value, workId) ?: checkNotNull(readingProgressDao).deleteWork(siteId.value, workId)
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
            uniqueChapterIds(chapterIds).chunked(900).forEach { ids ->
                transactionRunner.write(Change.LinkChapters, siteId.value, seriesId, seriesTitle, seriesUrl, *ids.toTypedArray())
                    ?: checkNotNull(readingProgressDao).linkChapters(siteId.value, seriesId, seriesTitle, seriesUrl, ids)
            }
        }
    }

    suspend fun clearReadingProgress(siteId: SiteId) {
        transactionRunner.write(Change.DeleteReadingSite, siteId.value) ?: checkNotNull(readingProgressDao).deleteBySite(siteId.value)
    }

    suspend fun clearAllReadingProgress() {
        transactionRunner.write(Change.DeleteAllReading) ?: checkNotNull(readingProgressDao).deleteAll()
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
        val hidden = policy.hiddenSiteIds.map { it.value }.toTypedArray()
        val watchKeys = transactionRunner.read(
            Select.VisibleWatchKeys, siteId?.value, siteId?.value, *hidden, native = { progressIdentities(it) },
        ) {
            checkNotNull(watchProgressDao).getAll().map { ProgressIdentity(it.siteId, it.mediaId) }
        }.filter { row ->
            val site = SiteId.of(row.siteId)
            (siteId == null || site == siteId) && policy.allowsMedia(site, row.mediaId)
        }.map { arrayOf(it.siteId, it.mediaId) }
        transactionRunner.writeBatch(Change.DeleteWatch, watchKeys)
            ?: watchKeys.forEach { (site, media) -> checkNotNull(watchProgressDao).delete(site, media) }
        val readingKeys = transactionRunner.read(
            Select.VisibleReadingKeys, siteId?.value, siteId?.value, *hidden, native = { progressIdentities(it) },
        ) {
            checkNotNull(readingProgressDao).getAll().map { ProgressIdentity(it.siteId, it.mediaId, it.seriesId) }
        }.filter { row ->
            val site = SiteId.of(row.siteId)
            (siteId == null || site == siteId) && policy.allowsMedia(site, row.mediaId) &&
                (row.seriesId.isNullOrBlank() || policy.allowsMedia(site, row.seriesId))
        }.map { arrayOf(it.siteId, it.mediaId) }
        transactionRunner.writeBatch(Change.DeleteReading, readingKeys)
            ?: readingKeys.forEach { (site, media) -> checkNotNull(readingProgressDao).delete(site, media) }
    }
}
