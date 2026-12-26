package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.LibraryStatistics
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.observeLibraryStatistics
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

private data class ReadingTimeSlice(
    val range: StatsTimeRange,
    val snapshot: ReadingTimeSnapshot,
    val dailyRows: List<com.raven.app.core.database.dao.ReadingSessionDailyRow>,
)

private data class StatsLibrarySnapshot(
    val shelves: List<ShelfWithSummary>,
    val downloads: List<DownloadItem>,
    val cachedTags: Map<String, List<TagRef>>,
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
    private val readingSessionRepository: ReadingSessionRepository? = null,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val privateLibrary: PrivateLibraryAccess? = null,
    transactionRunner: DatabaseTransactionRunner? = null,
) : ViewModel() {

    private val selectedRange = MutableStateFlow(StatsTimeRange.ALL)
    fun selectRange(range: StatsTimeRange) {
        selectedRange.value = range
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val readingTimes = selectedRange.flatMapLatest { range ->
        val nowMs = clock()
        val since = range.startEpochMs(nowMs) ?: 0L
        val books = readingTimeFlow(readingSessionRepository, since)
        val daily = readingSessionRepository?.dailyReading(
            since = range.chartWindowStartEpochMs(nowMs),
            dayMillis = DAY_MILLIS,
        ) ?: flowOf(emptyList())
        combine(books, daily) { snapshot, rows -> ReadingTimeSlice(range, snapshot, rows) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<StatsUiState> = (if (transactionRunner is RustConnectionTransactionRunner && privateLibrary != null) {
        combine(selectedRange, privateLibrary.observe(), ::Pair).flatMapLatest { (range, policy) ->
            val now = clock()
            combine(
                transactionRunner.observeLibraryStatistics(policy, range.startEpochMs(now), range.chartWindowStartEpochMs(now)),
                mediaTagCacheRepository.observeAllTags(),
                readingTimes,
            ) { stats, tags, reading ->
                if (reading.range != range || privateLibrary.snapshot() != policy) StatsUiState(selectedRange = range)
                else stats.toUiState(now, reading, policy, tags)
            }.onStart { emit(StatsUiState(selectedRange = range)) }
        }.onStart { shelfRepository.ensureWatchLaterShelf() }
    } else combine(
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
            privateLibrary?.observe(includeUnlocked = true) ?: flowOf(null),
        ) { shelves, downloads, cachedTags, visibility ->
            StatsLibrarySnapshot(
                shelves = shelves,
                downloads = downloads,
                cachedTags = cachedTags,
                visibility = visibility,
            )
        },
        readingTimes,
    ) { (watches, readingPair, favorites), library, readingSlice ->
        val range = readingSlice.range
        val readingTime = readingSlice.snapshot
        val readingRows = readingSlice.dailyRows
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
        val visibleTime = if (policy == null) readingTime else {
            readingTime.visibleTo { policy.allowsMedia(it.siteId, it.mediaId) }
        }
        val visibleReadingRows = if (policy == null) readingRows else {
            readingRows.filter { policy.allowsMedia(SiteId.of(it.siteId), it.mediaId) }
        }
        val totalReadingDurationMs = visibleTime.totalDurationMs
        val visibleTopReadBooks = visibleTime.topBooks

        val nowMs = clock()
        val cutoff = range.startEpochMs(nowMs)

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
            allCompletedDownloads.isNotEmpty() ||
            totalReadingDurationMs > 0L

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

        val topTags = topTags(involvedKeys, policy, library.cachedTags)
        val mediaKindShares = buildMediaKindShares(rangedWatches, rangedWorkReadings, rangedFavorites, completedDownloads, siteRegistry)

        val activityTimestamps = buildList {
            rangedWatches.forEach { add(it.updatedAt) }
            rangedWorkReadings.forEach { add(it.updatedAt) }
            rangedFavorites.forEach { add(it.addedAt) }
            completedDownloads.forEach { add(it.updatedAt) }
        }
        val dailyActivity = buildDailyActivityBuckets(activityTimestamps, nowMs, range.bucketDays, visibleReadingRows)
        val readingDaily = buildReadingDailyPoints(visibleReadingRows, nowMs, range.bucketDays)
        val readingKindShares = buildReadingKindShares(visibleTime.entries)

        StatsUiState(
            isLoading = false,
            selectedRange = range,
            hasAnyData = hasAnyData,
            totalWatchDurationMs = rangedWatches.sumOf { it.positionMs.coerceAtLeast(0L) },
            totalWatchedCount = rangedWatches.size,
            completedWatchCount = rangedWatches.count { CompletionPolicy.isWatchCompleted(it) },
            totalReadPages = rangedRawReadings.sumOf { it.currentPage.coerceAtLeast(0) },
            totalReadCount = rangedWorkReadings.size,
            completedReadCount = rangedWorkReadings.count { it.isWorkCompleted() },
            totalReadingDurationMs = totalReadingDurationMs,
            topReadBooks = visibleTopReadBooks,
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
            readingDaily = readingDaily,
            readingKindShares = readingKindShares,
        )
    }).flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        // A returning collector must never replay totals from an earlier unlocked session.
        started = if (privateLibrary != null) SharingStarted.WhileSubscribed(replayExpirationMillis = 0)
        else SharingStarted.WhileSubscribed(5_000L),
        initialValue = StatsUiState(),
    )

    private fun topTags(
        involvedKeys: Collection<String>,
        policy: PrivateLibraryVisibility?,
        cachedTags: Map<String, List<TagRef>>,
    ): List<TagFrequencyStat> {
        val tagCounts = HashMap<String, Pair<String, Int>>()
        for (key in involvedKeys) {
            if (policy != null && !isTagCacheKeyAllowed(key, policy)) continue
            val refs = cachedTags[key].orEmpty()
            val seenSlugs = HashSet<String>()
            for (tag in refs) {
                val slug = tag.slug.trim().lowercase()
                if (slug.isEmpty() || !seenSlugs.add(slug)) continue
                val label = tagDictionary.displayLabel(slug, tag.label.ifBlank { slug })
                val current = tagCounts[slug]
                tagCounts[slug] = (current?.first ?: label) to ((current?.second ?: 0) + 1)
            }
        }
        return tagCounts.entries
            .map { (slug, pair) -> TagFrequencyStat(slug = slug, label = pair.first, count = pair.second) }
            .sortedWith(compareByDescending<TagFrequencyStat> { it.count }.thenBy { it.label })
            .take(16)
    }

    private fun LibraryStatistics.toUiState(
        now: Long,
        reading: ReadingTimeSlice,
        policy: PrivateLibraryVisibility,
        tags: Map<String, List<TagRef>>,
    ): StatsUiState {
        val range = reading.range
        val time = reading.snapshot.visibleTo { policy.allowsMedia(it.siteId, it.mediaId) }
        val rows = reading.dailyRows.filter { policy.allowsMedia(SiteId.of(it.siteId), it.mediaId) }
        val totals = kinds.entries.groupBy { (key, _) ->
            val (site, kind) = key
            if (kind == "watch") siteRegistry.resolveWatchMediaKind(site)
            else MediaKind.entries.firstOrNull { it.name == kind && !it.isSerialComic } ?: MediaKind.COMIC
        }.mapValues { (_, entries) -> entries.sumOf { it.value } }
        val total = totals.values.sum()
        val shares = listOf(MediaKind.VIDEO, MediaKind.COMIC, MediaKind.PHOTO, MediaKind.AUDIO, MediaKind.NOVEL)
            .mapNotNull { kind ->
                totals[kind]?.let { StatsMediaKindShare(kind, kind.statsLabel(), it, it.toFloat() / total) }
            }
        return StatsUiState(
            isLoading = false,
            selectedRange = range,
            hasAnyData = hasData || time.totalDurationMs > 0L,
            totalWatchDurationMs = sites.sumOf { it.duration },
            totalWatchedCount = sites.sumOf { it.watches },
            completedWatchCount = sites.sumOf { it.watchesCompleted },
            totalReadPages = sites.sumOf { it.pages },
            totalReadCount = sites.sumOf { it.reads },
            completedReadCount = sites.sumOf { it.readsCompleted },
            totalReadingDurationMs = time.totalDurationMs,
            topReadBooks = time.topBooks,
            favoriteCount = sites.sumOf { it.favorites },
            shelfCount = shelves,
            downloadCompletedCount = sites.sumOf { it.downloads },
            downloadTotalBytes = sites.sumOf { it.bytes },
            siteBreakdowns = sites.map {
                SiteActivityStat(it.site, siteRegistry.displayNameFor(it.site), it.watches, it.duration,
                    it.reads, it.pages, it.favorites, it.downloads)
            }.sortedByDescending { it.totalInteractions },
            topTags = topTags(tagKeys, policy, tags),
            mediaKindShares = shares,
            dailyActivity = buildDailyActivityBuckets(emptyList(), now, range.bucketDays, rows, days),
            readingDaily = buildReadingDailyPoints(rows, now, range.bucketDays),
            readingKindShares = buildReadingKindShares(time.entries),
        )
    }
}
