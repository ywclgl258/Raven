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
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

private const val DAY_MILLIS: Long = 24L * 60L * 60L * 1000L

/**
 * Time window applied to local progress, favorites, completed downloads, and shelf activity
 * before aggregating [StatsUiState]. Comparing timestamps to [startEpochMs] keeps the filter
 * deterministic with an injected clock and avoids collecting a separate repository copy.
 */
enum class StatsTimeRange(
    val label: String,
    private val lookbackMs: Long?,
) {
    ALL("全部", null),
    LAST_7_DAYS("近 7 天", 7L * DAY_MILLIS),
    LAST_30_DAYS("近 30 天", 30L * DAY_MILLIS);

    internal fun startEpochMs(nowMs: Long): Long? = lookbackMs?.let { nowMs - it }
}

/**
 * Per-site aggregated activity breakdown shown in [StatsScreen].
 */
data class SiteActivityStat(
    val siteId: SiteId,
    val siteName: String,
    val watchedCount: Int,
    val watchDurationMs: Long,
    val readCount: Int,
    val readPages: Int,
    val favoriteCount: Int,
    val completedDownloads: Int,
) {
    val totalInteractions: Int get() = watchedCount + readCount + favoriteCount + completedDownloads
}

/**
 * Localized high-frequency tag stat aggregated from cached tags of engaged works.
 */
data class TagFrequencyStat(
    val slug: String,
    val label: String,
    val count: Int,
)

/**
 * Media-kind share item for the segmented distribution bar on [StatsScreen].
 */
data class StatsMediaKindShare(
    val kind: MediaKind,
    val label: String,
    val count: Int,
    val fraction: Float,
)

/**
 * Daily interaction bucket for the mini activity bar chart on [StatsScreen].
 */
data class StatsDailyActivityPoint(
    val dayStartEpochMs: Long,
    val label: String,
    val count: Int,
)

data class StatsUiState(
    val isLoading: Boolean = true,
    val selectedRange: StatsTimeRange = StatsTimeRange.ALL,
    val hasAnyData: Boolean = false,
    val totalWatchDurationMs: Long = 0L,
    val totalWatchedCount: Int = 0,
    val completedWatchCount: Int = 0,
    val totalReadPages: Int = 0,
    val totalReadCount: Int = 0,
    val completedReadCount: Int = 0,
    val favoriteCount: Int = 0,
    val shelfCount: Int = 0,
    val downloadCompletedCount: Int = 0,
    val downloadTotalBytes: Long = 0L,
    val siteBreakdowns: List<SiteActivityStat> = emptyList(),
    val topTags: List<TagFrequencyStat> = emptyList(),
    val mediaKindShares: List<StatsMediaKindShare> = emptyList(),
    val dailyActivity: List<StatsDailyActivityPoint> = emptyList(),
)

private data class StatsLibrarySnapshot(
    val shelves: List<ShelfWithSummary>,
    val downloads: List<DownloadItem>,
    val cachedTags: Map<String, List<TagRef>>,
    val range: StatsTimeRange,
    val visibility: PrivateLibraryVisibility?,
)

/**
 * Reactive personal analytics ViewModel aggregating watch progress duration, reading progress
 * pages, per-site distribution, offline storage footprint, media-kind breakdown, daily activity,
 * and top recurring tags.
 */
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
            historyRepository.observeReadingHistory(),
            favoriteRepository.observeAll(),
        ) { watches, rawReadings, workReadings, favorites ->
            Triple(watches, Pair(rawReadings, workReadings), favorites)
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
        )
        kindByWork.values.forEach { kind ->
            val bucket = when (kind) {
                MediaKind.VIDEO -> MediaKind.VIDEO
                MediaKind.COMIC -> MediaKind.COMIC
                MediaKind.PHOTO -> MediaKind.PHOTO
                MediaKind.AUDIO -> MediaKind.AUDIO
                else -> MediaKind.COMIC
            }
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
        val dailyActivity = buildDailyActivityBuckets(
            timestamps = activityTimestamps,
            nowMs = nowMs,
            bucketDays = when (library.range) {
                StatsTimeRange.LAST_7_DAYS -> 7
                StatsTimeRange.LAST_30_DAYS -> 30
                StatsTimeRange.ALL -> 14
            },
        )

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

private fun isTagCacheKeyAllowed(key: String, policy: PrivateLibraryVisibility): Boolean {
    val sep = key.indexOf(':')
    if (sep <= 0 || sep >= key.lastIndex) return false
    val siteId = SiteId.of(key.substring(0, sep))
    val mediaId = key.substring(sep + 1)
    return policy.allowsMedia(siteId, mediaId)
}

private fun FavoriteKind.toStatsMediaKind(): MediaKind? = when (this) {
    FavoriteKind.VIDEO -> MediaKind.VIDEO
    FavoriteKind.COMIC -> MediaKind.COMIC
    FavoriteKind.PHOTO -> MediaKind.PHOTO
    FavoriteKind.AUDIO -> MediaKind.AUDIO
    FavoriteKind.TAG, FavoriteKind.AUTHOR, FavoriteKind.CHARACTER -> null
}

private fun DownloadKind.toStatsMediaKind(): MediaKind = when (this) {
    DownloadKind.VIDEO -> MediaKind.VIDEO
    DownloadKind.COMIC -> MediaKind.COMIC
    DownloadKind.PHOTO -> MediaKind.PHOTO
}

private fun MediaKind.statsLabel(): String = when (this) {
    MediaKind.VIDEO -> "视频"
    MediaKind.COMIC -> "漫画"
    MediaKind.PHOTO -> "写真"
    MediaKind.AUDIO -> "音声"
    else -> "其他"
}

private fun buildDailyActivityBuckets(
    timestamps: List<Long>,
    nowMs: Long,
    bucketDays: Int,
): List<StatsDailyActivityPoint> {
    if (bucketDays <= 0) return emptyList()
    val todayDayIndex = Math.floorDiv(nowMs, DAY_MILLIS)
    val startDayIndex = todayDayIndex - (bucketDays - 1)
    val counts = IntArray(bucketDays)
    for (ts in timestamps) {
        if (ts <= 0L) continue
        val offset = (Math.floorDiv(ts, DAY_MILLIS) - startDayIndex).toInt()
        if (offset in 0 until bucketDays) {
            counts[offset] += 1
        }
    }
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    return List(bucketDays) { idx ->
        val dayStartMs = (startDayIndex + idx) * DAY_MILLIS
        cal.timeInMillis = dayStartMs
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        StatsDailyActivityPoint(
            dayStartEpochMs = dayStartMs,
            label = "$month/$day",
            count = counts[idx],
        )
    }
}
