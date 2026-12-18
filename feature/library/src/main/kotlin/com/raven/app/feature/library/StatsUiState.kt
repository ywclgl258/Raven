package com.raven.app.feature.library

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

/** Time window applied before aggregating [StatsUiState]. */
enum class StatsTimeRange(val label: String, internal val bucketDays: Int) {
    ALL("全部", 14),
    LAST_7_DAYS("近 7 天", 7),
    LAST_30_DAYS("近 30 天", 30);

    /** Start of the oldest UTC day bucket this range charts; ranges match those buckets. */
    internal fun chartWindowStartEpochMs(nowMs: Long): Long =
        Math.floorDiv(nowMs, DAY_MILLIS) * DAY_MILLIS - (bucketDays - 1L) * DAY_MILLIS

    internal fun startEpochMs(nowMs: Long): Long? = if (this == ALL) null else chartWindowStartEpochMs(nowMs)
}

/** Per-site activity breakdown shown in [StatsScreen]. */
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

/** Localized tag frequency aggregated from cached tags of engaged works. */
data class TagFrequencyStat(val slug: String, val label: String, val count: Int)

/** Media-kind share item for the segmented distribution bar on [StatsScreen]. */
data class StatsMediaKindShare(val kind: MediaKind, val label: String, val count: Int, val fraction: Float)

/** Daily interaction bucket for the activity chart on [StatsScreen]. */
data class StatsDailyActivityPoint(
    val dayStartEpochMs: Long,
    val label: String,
    val count: Int,
    val readingDurationMs: Long = 0L,
)

/** Reading duration and page total for one day in the reading trend chart. */
data class StatsReadingDailyPoint(
    val dayStartEpochMs: Long,
    val label: String,
    val durationMs: Long,
    val pagesRead: Int,
)

/** Reading-time split between comics and novels for the donut chart. */
data class StatsReadingKindShare(val kind: ReadingTimeKind, val label: String, val durationMs: Long, val fraction: Float)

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
    /** Total recorded foreground reading time (comic + novel), from `reading_sessions`. */
    val totalReadingDurationMs: Long = 0L,
    /** Top works by accumulated reading time across comic and novel sessions. */
    val topReadBooks: List<ReadingBookEntry> = emptyList(),
    val favoriteCount: Int = 0,
    val shelfCount: Int = 0,
    val downloadCompletedCount: Int = 0,
    val downloadTotalBytes: Long = 0L,
    val siteBreakdowns: List<SiteActivityStat> = emptyList(),
    val topTags: List<TagFrequencyStat> = emptyList(),
    val mediaKindShares: List<StatsMediaKindShare> = emptyList(),
    val dailyActivity: List<StatsDailyActivityPoint> = emptyList(),
    val readingDaily: List<StatsReadingDailyPoint> = emptyList(),
    val readingKindShares: List<StatsReadingKindShare> = emptyList(),
)
