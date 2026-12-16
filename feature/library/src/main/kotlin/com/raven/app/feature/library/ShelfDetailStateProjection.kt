package com.raven.app.feature.library

import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal data class ShelfSourcePayload(
    val shelf: Shelf?,
    val smartShelf: SmartShelf?,
    val customItems: List<ShelfItem>,
    val smartEntries: List<SmartShelfEntry>,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun ShelfRepository.observeShelfDetail(target: ShelfDetailTarget, clockMs: () -> Long): Flow<ShelfSourcePayload> =
    when (target) {
        is ShelfDetailTarget.Custom -> combine(observeShelf(target.shelfId), observeShelfItems(target.shelfId)) { shelf, items ->
            ShelfSourcePayload(shelf = shelf, smartShelf = null, customItems = items, smartEntries = emptyList())
        }
        is ShelfDetailTarget.Smart -> observeSmartShelf(target.smartShelfId).flatMapLatest { shelf ->
            if (shelf == null) flowOf(ShelfSourcePayload(null, null, emptyList(), emptyList()))
            else observeSmartShelfEntries(shelf, nowProvider = clockMs).map { entries ->
                ShelfSourcePayload(shelf = null, smartShelf = shelf, customItems = emptyList(), smartEntries = entries)
            }
        }
    }

internal data class ShelfAuxState(
    val watches: List<WatchProgress>,
    val rawReadings: List<ReadingProgress>,
    val workReadings: List<ReadingProgress>,
    val downloads: List<DownloadItem>,
    val batchProgress: BatchEnqueueProgress,
)

/** Pre-grouped watch, reading and download lookups shared by both projection branches. */
private class ProgressLookups(aux: ShelfAuxState) {
    val watchByKey = aux.watches.associateBy { it.compositeKey }
    val readingByChapterKey = aux.rawReadings.associateBy { it.compositeKey }
    val readingByWorkKey = aux.workReadings.associateBy { "${it.siteId.value}:${it.workId}" }
    val downloadsByKey = aux.downloads.groupBy { "${it.siteId.value}:${it.mediaId}" }

    fun readingForWork(siteId: SiteId, mediaId: String): ReadingProgress? =
        readingByWorkKey["${siteId.value}:$mediaId"]

    fun downloadsFor(key: String): List<DownloadItem> = downloadsByKey[key].orEmpty()
}

internal class ShelfDetailStateProjection(
    private val target: ShelfDetailTarget,
    private val siteRegistry: SiteRegistry,
    private val allSiteOptions: List<SiteFilterOption>,
    private val clockMs: () -> Long,
) {
    fun buildUiState(
        source: ShelfSourcePayload,
        aux: ShelfAuxState,
        filters: ShelfDetailFilterState,
        ephemeral: ShelfEphemeralState,
        policy: PrivateLibraryVisibility?,
    ): ShelfDetailUiState {
        val shelf = source.shelf?.takeIf { policy?.allowsShelf(it.id) != false && (!it.isHidden || policy?.revealPrivate != false) }
        val smartShelf = source.smartShelf?.takeIf { policy?.allowsShelf(it.id) != false }
        val rawEntries = if (shelf == null && smartShelf == null) emptyList() else {
            buildEntries(source, aux).filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
        }
        val sorted = filterAndSort(rawEntries, filters, clockMs())
        val offlinePrep = computeOfflinePrepSummary(sorted)
        val siteOptions = siteRegistry.buildSiteFilterOptions(rawEntries.map { it.siteId })
        val isNotFound = when (target) {
            is ShelfDetailTarget.Custom -> shelf == null
            is ShelfDetailTarget.Smart -> smartShelf == null
        }
        val visibleAllSites = allSiteOptions.filter { policy?.allowsSite(it.siteId) != false }
        return ShelfDetailUiState(
            isSmartShelf = target is ShelfDetailTarget.Smart,
            shelf = shelf,
            smartShelf = smartShelf,
            isNotFound = isNotFound,
            title = shelf?.name ?: smartShelf?.name.orEmpty(),
            note = shelf?.note.orEmpty(),
            totalItemCount = rawEntries.size,
            completedCount = rawEntries.count { it.completed },
            allEntries = rawEntries,
            visibleEntries = sorted,
            filterState = filters,
            siteOptions = siteOptions,
            allSiteOptions = visibleAllSites,
            offlinePrep = offlinePrep,
            batchProgress = aux.batchProgress,
            pendingLaunch = ephemeral.pendingLaunch?.takeIf { event ->
                !isNotFound && policy?.allowsMedia(event.firstItem.siteId, event.firstItem.id) != false
            },
            visibility = policy,
            deleted = ephemeral.deleted,
            message = ephemeral.message,
            selectionMode = !isNotFound && target is ShelfDetailTarget.Custom && ephemeral.selectionMode,
            selectedKeys = if (!isNotFound && target is ShelfDetailTarget.Custom && ephemeral.selectionMode) {
                val visibleKeys = sorted.mapTo(HashSet()) { it.compositeKey }
                ephemeral.selectedKeys.filterTo(LinkedHashSet()) { it in visibleKeys }
            } else {
                emptySet()
            },
        )
    }

    private fun buildEntries(source: ShelfSourcePayload, aux: ShelfAuxState): List<ShelfEntryUi> {
        val lookups = ProgressLookups(aux)
        return when (target) {
            is ShelfDetailTarget.Custom -> source.customItems.map { buildCustomEntry(it, lookups) }
            is ShelfDetailTarget.Smart -> source.smartEntries.mapIndexed { index, entry ->
                buildSmartEntry(index, entry, lookups)
            }
        }
    }

    /** Custom shelf rows: enrich each [ShelfItem] with watch, reading and download state. */
    private fun buildCustomEntry(item: ShelfItem, lookups: ProgressLookups): ShelfEntryUi {
        val key = item.compositeKey
        val watch = if (item.kind.isVideo) lookups.watchByKey[key] else null
        val chapterReading = if (item.kind.isGallery) lookups.readingByChapterKey[key] else null
        val workReading = if (item.kind.isGallery) lookups.readingForWork(item.siteId, item.mediaId) else null
        val reading = chapterReading ?: workReading
        val chapterMatch = chapterReading != null
        val bestStatus = resolveAggregateDownloadStatus(lookups.downloadsFor(key))
        return ShelfEntryUi(
            siteId = item.siteId,
            siteLabel = siteRegistry.displayNameFor(item.siteId),
            mediaId = item.mediaId,
            url = item.url,
            kind = item.kind,
            title = item.title,
            coverUrl = item.coverUrl,
            position = item.position,
            addedAt = item.addedAt,
            lastActivityAt = resolveLastActivityAt(item.addedAt, watch, reading),
            completed = resolveCustomCompleted(item, watch, reading, chapterMatch),
            progressFraction = resolveProgressFraction(watch, reading),
            resumePage = resolveResumePage(reading),
            isOfflineReady = item.siteId.isLocal || bestStatus == DownloadStatus.COMPLETED,
            downloadStatus = bestStatus,
            mediaItem = resolveCustomMediaItem(item, reading, chapterMatch),
        )
    }

    /** Smart shelf rows: entries arrive pre-evaluated; merge reading and download state only. */
    private fun buildSmartEntry(index: Int, entry: SmartShelfEntry, lookups: ProgressLookups): ShelfEntryUi {
        val key = entry.compositeKey
        val reading = if (entry.kind.isGallery) {
            lookups.readingForWork(entry.siteId, entry.mediaId) ?: lookups.readingByChapterKey[key]
        } else {
            null
        }
        val bestStatus = resolveAggregateDownloadStatus(lookups.downloadsFor(key)) ?: entry.downloadStatus
        return ShelfEntryUi(
            siteId = entry.siteId,
            siteLabel = siteRegistry.displayNameFor(entry.siteId),
            mediaId = entry.mediaId,
            url = entry.url,
            kind = entry.kind,
            title = entry.title,
            coverUrl = entry.coverUrl,
            position = index,
            addedAt = entry.addedAt.takeIf { it > 0L } ?: entry.lastActivityAt,
            lastActivityAt = entry.lastActivityAt,
            completed = entry.completed,
            progressFraction = entry.progressFraction,
            resumePage = resolveResumePage(reading),
            isOfflineReady = entry.isOffline || bestStatus == DownloadStatus.COMPLETED,
            downloadStatus = bestStatus,
            mediaItem = if (reading != null) reading.toWorkMediaItem() else entry.toMediaItem(),
        )
    }

    /** Explicit completion pin wins; otherwise derive completion from watch/reading progress. */
    private fun resolveCustomCompleted(
        item: ShelfItem,
        watch: WatchProgress?,
        reading: ReadingProgress?,
        chapterMatch: Boolean,
    ): Boolean {
        if (item.completionChangedAt != null) return item.completed
        val watchDone = watch != null && CompletionPolicy.isWatchCompleted(watch)
        val readingDone = reading != null &&
            if (chapterMatch) CompletionPolicy.isReadingCompleted(reading) else reading.isWorkCompleted()
        return item.completed || watchDone || readingDone
    }

    private fun resolveProgressFraction(watch: WatchProgress?, reading: ReadingProgress?): Float? = when {
        watch != null && watch.durationMs > 0L -> watch.progressFraction
        reading != null && reading.totalPages > 0 -> reading.progressFraction
        else -> null
    }

    private fun resolveResumePage(reading: ReadingProgress?): Int =
        reading?.currentPage?.coerceAtLeast(1) ?: 1

    private fun resolveLastActivityAt(addedAt: Long, watch: WatchProgress?, reading: ReadingProgress?): Long =
        maxOf(addedAt, watch?.updatedAt ?: 0L, reading?.updatedAt ?: 0L)

    private fun resolveCustomMediaItem(item: ShelfItem, reading: ReadingProgress?, chapterMatch: Boolean): MediaItem =
        if (reading != null && !chapterMatch) reading.toWorkMediaItem() else item.toMediaItem()
}

private fun filterAndSort(
    entries: List<ShelfEntryUi>,
    filters: ShelfDetailFilterState,
    now: Long,
): List<ShelfEntryUi> {
    val query = filters.searchQuery.trim().lowercase()
    val windowMs = filters.addedWindow.windowMs
    val filtered = entries.filter { entry ->
        val matchesQuery = query.isEmpty() ||
            entry.title.lowercase().contains(query) ||
            entry.siteLabel.lowercase().contains(query) ||
            entry.siteId.value.lowercase().contains(query) ||
            entry.mediaId.lowercase().contains(query)
        val matchesCompletion = when (filters.completionFilter) {
            ShelfCompletionFilter.ALL -> true
            ShelfCompletionFilter.UNCOMPLETED -> !entry.completed
            ShelfCompletionFilter.COMPLETED -> entry.completed
        }
        val matchesKind = filters.mediaKindFilter == null || entry.kind == filters.mediaKindFilter
        val matchesSite = filters.siteIdFilter == null || entry.siteId == filters.siteIdFilter
        val matchesWindow = windowMs == null || (entry.addedAt > 0L && (now - entry.addedAt) <= windowMs)
        matchesQuery && matchesCompletion && matchesKind && matchesSite && matchesWindow
    }
    return when (filters.viewSort) {
        ShelfViewSort.MANUAL -> filtered.sortedBy { it.position }
        ShelfViewSort.NEWEST -> filtered.sortedByDescending { it.addedAt }
        ShelfViewSort.OLDEST -> filtered.sortedBy { it.addedAt }
        ShelfViewSort.TITLE_AZ -> filtered.sortedWith { a, b -> NaturalSortComparator.compare(a.title, b.title) }
    }
}
