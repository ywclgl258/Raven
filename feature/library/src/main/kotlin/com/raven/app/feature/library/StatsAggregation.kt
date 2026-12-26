package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.dao.ReadingSessionDailyRow
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Calendar
import java.util.TimeZone

internal const val DAY_MILLIS: Long = 24L * 60L * 60L * 1000L

internal fun isTagCacheKeyAllowed(key: String, policy: PrivateLibraryVisibility): Boolean {
    val separator = key.indexOf(':')
    if (separator <= 0 || separator >= key.lastIndex) return false
    return policy.allowsMedia(SiteId.of(key.substring(0, separator)), key.substring(separator + 1))
}

private val favoriteMediaKinds = mapOf(
    FavoriteKind.VIDEO to MediaKind.VIDEO,
    FavoriteKind.COMIC to MediaKind.COMIC,
    FavoriteKind.PHOTO to MediaKind.PHOTO,
    FavoriteKind.AUDIO to MediaKind.AUDIO,
    FavoriteKind.NOVEL to MediaKind.NOVEL,
)

internal fun FavoriteKind.toStatsMediaKind(): MediaKind? = favoriteMediaKinds[this]

internal fun DownloadKind.toStatsMediaKind(): MediaKind = when (this) {
    DownloadKind.VIDEO -> MediaKind.VIDEO
    DownloadKind.COMIC -> MediaKind.COMIC
    DownloadKind.PHOTO -> MediaKind.PHOTO
    DownloadKind.AUDIO -> MediaKind.AUDIO
    DownloadKind.NOVEL -> MediaKind.NOVEL
}

private val mediaKindLabels = mapOf(
    MediaKind.VIDEO to "视频",
    MediaKind.COMIC to "漫画",
    MediaKind.PHOTO to "写真",
    MediaKind.AUDIO to "音声",
    MediaKind.NOVEL to "轻小说",
)

internal fun MediaKind.statsLabel(): String = mediaKindLabels[this] ?: "其他"

/**
 * Media-kind share bar: counts distinct works engaged in the selected range across watches,
 * readings, favorites and completed downloads, bucketed by [MediaKind].
 */
internal fun buildMediaKindShares(
    watches: List<WatchProgress>,
    workReadings: List<ReadingProgress>,
    favorites: List<FavoriteItem>,
    downloads: List<DownloadItem>,
    siteRegistry: SiteRegistry,
): List<StatsMediaKindShare> {
    val kindByWork = LinkedHashMap<String, MediaKind>()
    watches.forEach { watch ->
        kindByWork["${watch.siteId.value}:${watch.mediaId}"] =
            siteRegistry.resolveWatchMediaKind(watch.siteId, watch.quality)
    }
    workReadings.forEach { reading ->
        kindByWork["${reading.siteId.value}:${reading.seriesId ?: reading.mediaId}"] = reading.kind
    }
    favorites.forEach { fav ->
        val kind = fav.kind.toStatsMediaKind() ?: return@forEach
        kindByWork.putIfAbsent("${fav.siteId.value}:${fav.targetId}", kind)
    }
    downloads.forEach { dl ->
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
    val total = kindCounts.values.sum()
    if (total == 0) return emptyList()
    return kindCounts.entries
        .filter { it.value > 0 }
        .map { (kind, count) ->
            StatsMediaKindShare(kind = kind, label = kind.statsLabel(), count = count, fraction = count.toFloat() / total)
        }
}

private data class ReadingDayTotals(val durationMs: Long, val pagesRead: Int)

/** Sums per-work daily rows into one duration/pages total per UTC day index. */
private fun readingTotalsByDay(rows: List<ReadingSessionDailyRow>): Map<Long, ReadingDayTotals> =
    rows.groupBy { Math.floorDiv(it.dayStartMs, DAY_MILLIS) }.mapValues { (_, dayRows) ->
        ReadingDayTotals(
            durationMs = dayRows.sumOf { it.durationMs },
            pagesRead = dayRows.sumOf { it.pagesRead },
        )
    }

internal fun buildDailyActivityBuckets(
    timestamps: List<Long>,
    nowMs: Long,
    bucketDays: Int,
    readingRows: List<ReadingSessionDailyRow> = emptyList(),
    dailyCounts: Map<Long, Int> = emptyMap(),
): List<StatsDailyActivityPoint> {
    if (bucketDays <= 0) return emptyList()
    val todayDayIndex = Math.floorDiv(nowMs, DAY_MILLIS)
    val startDayIndex = todayDayIndex - (bucketDays - 1)
    val counts = IntArray(bucketDays)
    for (timestamp in timestamps) {
        if (timestamp <= 0L) continue
        val offset = (Math.floorDiv(timestamp, DAY_MILLIS) - startDayIndex).toInt()
        if (offset in 0 until bucketDays) counts[offset] += 1
    }
    val readingByDay = readingTotalsByDay(readingRows)
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    return List(bucketDays) { index ->
        val dayIndex = startDayIndex + index
        val dayStartMs = dayIndex * DAY_MILLIS
        calendar.timeInMillis = dayStartMs
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        StatsDailyActivityPoint(
            dayStartEpochMs = dayStartMs,
            label = "$month/$day",
            count = dailyCounts[dayStartMs] ?: counts[index],
            readingDurationMs = readingByDay[dayIndex]?.durationMs ?: 0L,
        )
    }
}

/** Builds aligned reading trend points (duration + pages per day) for the reading line chart. */
internal fun buildReadingDailyPoints(
    rows: List<ReadingSessionDailyRow>,
    nowMs: Long,
    bucketDays: Int,
): List<StatsReadingDailyPoint> {
    if (bucketDays <= 0) return emptyList()
    val todayDayIndex = Math.floorDiv(nowMs, DAY_MILLIS)
    val startDayIndex = todayDayIndex - (bucketDays - 1)
    val byDay = readingTotalsByDay(rows)
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    return List(bucketDays) { index ->
        val dayIndex = startDayIndex + index
        val dayStartMs = dayIndex * DAY_MILLIS
        calendar.timeInMillis = dayStartMs
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val totals = byDay[dayIndex]
        StatsReadingDailyPoint(
            dayStartEpochMs = dayStartMs,
            label = "$month/$day",
            durationMs = totals?.durationMs ?: 0L,
            pagesRead = totals?.pagesRead ?: 0,
        )
    }
}

/** Splits reading duration into comic and novel shares for the reading donut chart. */
internal fun buildReadingKindShares(entries: List<ReadingBookEntry>): List<StatsReadingKindShare> {
    val totals = ReadingTimeKind.entries.associateWith { kind ->
        entries.filter { it.kind == kind }.sumOf { it.stat.totalDurationMs.coerceAtLeast(0L) }
    }
    val total = totals.values.sum()
    if (total <= 0L) return emptyList()
    return ReadingTimeKind.entries.mapNotNull { kind ->
        val duration = totals.getValue(kind)
        if (duration <= 0L) null else StatsReadingKindShare(
            kind = kind,
            label = kind.label,
            durationMs = duration,
            fraction = duration.toFloat() / total.toFloat(),
        )
    }
}
