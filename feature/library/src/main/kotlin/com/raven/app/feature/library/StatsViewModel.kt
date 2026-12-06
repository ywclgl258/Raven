package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

private data class StatsLibrarySnapshot(
    val shelves: List<ShelfWithSummary>,
    val downloads: List<DownloadItem>,
    val cachedTags: Map<String, List<TagRef>>,
    val range: StatsTimeRange,
    val visibility: PrivateLibraryVisibility?,
)

/** Reactive personal library statistics. */
class StatsViewModel(
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository,
    shelfRepository: ShelfRepository,
    downloadGateway: LibraryDownloadGateway,
    mediaTagCacheRepository: MediaTagCacheRepository,
    private val siteRegistry: SiteRegistry,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private val selectedRange = MutableStateFlow(StatsTimeRange.ALL)
    fun selectRange(range: StatsTimeRange) {
        selectedRange.value = range
    }

    val uiState: StateFlow<StatsUiState> = combine(
        combine(
            historyRepository.observeAllWatchProgress(),
            historyRepository.observeAllReadingProgress(),
            favoriteRepository.observeAll(),
        ) { watches, rawReadings, favorites ->
            Triple(watches, Pair(rawReadings, rawReadings.latestReadingByWork()), favorites)
        },
        combine(
            shelfRepository.observeShelvesWithSummary(),
            downloadGateway.downloads,
            mediaTagCacheRepository.observeAllTags(),
            selectedRange,
            privateLibrary?.observe(includeUnlocked = true) ?: flowOf(null),
        ) { shelves, downloads, cachedTags, range, visibility ->
            StatsLibrarySnapshot(
                shelves = shelves,
                downloads = downloads,
                cachedTags = cachedTags,
                range = range,
                visibility = visibility,
            )
        },
    ) { (watches, readingPair, favorites), library ->
        val (rawReadings, workReadings) = readingPair
        val policy = library.visibility
        val visibleWatches = if (policy == null) watches else {
            watches.filter { policy.allowsMedia(it.siteId, it.mediaId) }
        }
        val visibleRawReadings = if (policy == null) rawReadings else {
            rawReadings.filter { policy.allowsMedia(it.siteId, it.seriesId ?: it.mediaId) && policy.allowsMedia(it.siteId, it.mediaId) }
        }
        val visibleWorkReadings = if (policy == null) workReadings else {
            workReadings.filter { policy.allowsMedia(it.siteId, it.seriesId ?: it.mediaId) && policy.allowsMedia(it.siteId, it.mediaId) }
        }
        val visibleFavorites = if (policy == null) favorites else {
            favorites.filter { policy.allowsMedia(it.siteId, it.targetId) }
        }
        val visibleDownloads = if (policy == null) library.downloads else {
            library.downloads.filter { item ->
                policy.allowsMedia(item.siteId, item.mediaId)
            }
        }
        val visibleShelves = if (policy == null) library.shelves else {
            library.shelves.filter { policy.allowsShelf(it.shelf.id) }
        }

        val nowMs = clock()
        val cutoff = library.range.startEpochMs(nowMs)

        fun inRange(epochMs: Long): Boolean = cutoff == null || epochMs >= cutoff

        val rangedWatches = visibleWatches.filter { inRange(it.updatedAt) }
        val rangedRawReadings = visibleRawReadings.filter { inRange(it.updatedAt) }
        val rangedWorkReadings = visibleWorkReadings.filter { inRange(it.updatedAt) }
        val rangedFavorites = visibleFavorites.filter { inRange(it.addedAt) }
        val allCompletedDownloads = visibleDownloads.filter { it.status == DownloadStatus.COMPLETED }
        val completedDownloads = allCompletedDownloads.filter { inRange(it.updatedAt) }
        val hasAnyData = visibleWatches.isNotEmpty() ||
            visibleRawReadings.isNotEmpty() ||
            visibleFavorites.isNotEmpty() ||
            allCompletedDownloads.isNotEmpty()

        val involvedKeys = buildSet {
            rangedWatches.forEach { add("${it.siteId.value}:${it.mediaId}") }
            rangedRawReadings.forEach { add("${it.siteId.value}:${it.mediaId}") }
            rangedFavorites.forEach { add("${it.siteId.value}:${it.targetId}") }
        }

        val siteIds = buildSet {
            rangedWatches.forEach { add(it.siteId) }
            rangedRawReadings.forEach { add(it.siteId) }
            rangedFavorites.forEach { add(it.siteId) }
            completedDownloads.forEach { add(it.siteId) }
        }
        val watchBySite = rangedWatches.groupBy { it.siteId }
        val readBySite = rangedRawReadings.groupBy { it.siteId }
        val workBySite = rangedWorkReadings.groupBy { it.siteId }
        val favBySite = rangedFavorites.groupBy { it.siteId }
        val dlBySite = completedDownloads.groupBy { it.siteId }

        val breakdowns = siteIds.map { siteId ->
            val siteWatches = watchBySite[siteId].orEmpty()
            val siteWorkReads = workBySite[siteId].orEmpty()
            val siteReads = readBySite[siteId].orEmpty()
            SiteActivityStat(
                siteId = siteId,
                siteName = siteRegistry.displayNameFor(siteId),
                watchedCount = siteWatches.size,
                watchDurationMs = siteWatches.sumOf { it.positionMs.coerceAtLeast(0L) },
                readCount = siteWorkReads.size,
                readPages = siteReads.sumOf { it.currentPage.coerceAtLeast(0) },
                favoriteCount = favBySite[siteId].orEmpty().size,
                completedDownloads = dlBySite[siteId].orEmpty().size,
            )
        }.sortedByDescending { it.totalInteractions }

        val tagCounts = HashMap<String, Pair<String, Int>>()
        for (key in involvedKeys) {
            if (policy != null && !isTagCacheKeyAllowed(key, policy)) continue
            val refs = library.cachedTags[key].orEmpty()
            val seenSlugs = HashSet<String>()
            for (tag in refs) {
                val slug = tag.slug.trim().lowercase()
                if (slug.isEmpty() || !seenSlugs.add(slug)) continue
                val label = tagDictionary.displayLabel(slug, tag.label.ifBlank { slug })
                val current = tagCounts[slug]
                tagCounts[slug] = (current?.first ?: label) to ((current?.second ?: 0) + 1)
            }
        }
        val topTags = tagCounts.entries
            .map { (slug, pair) -> TagFrequencyStat(slug = slug, label = pair.first, count = pair.second) }
            .sortedWith(compareByDescending<TagFrequencyStat> { it.count }.thenBy { it.label })
            .take(16)

        val kindByWork = LinkedHashMap<String, MediaKind>()
        rangedWatches.forEach { watch ->
            kindByWork["${watch.siteId.value}:${watch.mediaId}"] =
                siteRegistry.resolveWatchMediaKind(watch.siteId, watch.quality)
        }
        rangedWorkReadings.forEach { reading ->
            kindByWork["${reading.siteId.value}:${reading.seriesId ?: reading.mediaId}"] = reading.kind
        }
        rangedFavorites.forEach { fav ->
            val kind = fav.kind.toStatsMediaKind() ?: return@forEach
            kindByWork.putIfAbsent("${fav.siteId.value}:${fav.targetId}", kind)
        }
        completedDownloads.forEach { dl ->
            kindByWork.putIfAbsent("${dl.siteId.value}:${dl.mediaId}", dl.kind.toStatsMediaKind())
        }
        val kindCounts = linkedMapOf(
            MediaKind.VIDEO to 0,
            MediaKind.COMIC to 0,
            MediaKind.PHOTO to 0,
            MediaKind.AUDIO to 0,
            MediaKind.NOVEL to 0,
        )
        kindByWork.values.forEach { kind ->
            val bucket = kind.takeIf { it in kindCounts } ?: MediaKind.COMIC
            kindCounts[bucket] = (kindCounts[bucket] ?: 0) + 1
        }
        val totalKindWorks = kindCounts.values.sum()
        val mediaKindShares = if (totalKindWorks == 0) {
            emptyList()
        } else {
            kindCounts.entries
                .filter { it.value > 0 }
                .map { (kind, count) ->
                    StatsMediaKindShare(
                        kind = kind,
                        label = kind.statsLabel(),
                        count = count,
                        fraction = count.toFloat() / totalKindWorks.toFloat(),
                    )
                }
        }

        val activityTimestamps = buildList {
            rangedWatches.forEach { add(it.updatedAt) }
            rangedWorkReadings.forEach { add(it.updatedAt) }
            rangedFavorites.forEach { add(it.addedAt) }
            completedDownloads.forEach { add(it.updatedAt) }
        }
        val dailyActivity = buildDailyActivityBuckets(activityTimestamps, nowMs, library.range.bucketDays)

        StatsUiState(
            isLoading = false,
            selectedRange = library.range,
            hasAnyData = hasAnyData,
            totalWatchDurationMs = rangedWatches.sumOf { it.positionMs.coerceAtLeast(0L) },
            totalWatchedCount = rangedWatches.size,
            completedWatchCount = rangedWatches.count { CompletionPolicy.isWatchCompleted(it) },
            totalReadPages = rangedRawReadings.sumOf { it.currentPage.coerceAtLeast(0) },
            totalReadCount = rangedWorkReadings.size,
            completedReadCount = rangedWorkReadings.count { it.isWorkCompleted() },
            favoriteCount = rangedFavorites.size,
            shelfCount = visibleShelves.count {
                cutoff == null || it.shelf.modifiedAt >= cutoff
            },
            downloadCompletedCount = completedDownloads.size,
            downloadTotalBytes = completedDownloads.sumOf { (it.totalBytes ?: it.downloadedBytes).coerceAtLeast(0L) },
            siteBreakdowns = breakdowns,
            topTags = topTags,
            mediaKindShares = mediaKindShares,
            dailyActivity = dailyActivity,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StatsUiState(),
    )
}