package com.raven.app.feature.library

import com.raven.app.core.common.RustParsers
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
    val favoritePairs = favorites.mapNotNull { fav ->
        fav.kind.toStatsMediaKind()?.let { kind -> "${fav.siteId.value}:${fav.targetId}" to kind.name }
    }
    return checkNotNull(
        RustParsers.request(733, {
            text("STATS_MEDIA_KIND_SHARES")
            int(watches.size)
            watches.forEach { watch ->
                text("${watch.siteId.value}:${watch.mediaId}")
                text(siteRegistry.resolveWatchMediaKind(watch.siteId, watch.quality).name)
            }
            int(workReadings.size)
            workReadings.forEach { reading ->
                text("${reading.siteId.value}:${reading.seriesId ?: reading.mediaId}")
                text(reading.kind.name)
            }
            int(favoritePairs.size)
            favoritePairs.forEach { (key, kindName) ->
                text(key)
                text(kindName)
            }
            int(downloads.size)
            downloads.forEach { dl ->
                text("${dl.siteId.value}:${dl.mediaId}")
                text(dl.kind.toStatsMediaKind().name)
            }
        }) {
            val n = count(Int.SIZE_BYTES * 3)
            List(n) {
                val kind = MediaKind.valueOf(text())
                val count = int()
                val fraction = Float.fromBits(int())
                StatsMediaKindShare(kind = kind, label = kind.statsLabel(), count = count, fraction = fraction)
            }
        },
    ) { "Rust stats media kind shares (op 733) unavailable" }
}

internal fun buildDailyActivityBuckets(
    timestamps: List<Long>,
    nowMs: Long,
    bucketDays: Int,
    readingRows: List<ReadingSessionDailyRow> = emptyList(),
    dailyCounts: Map<Long, Int> = emptyMap(),
): List<StatsDailyActivityPoint> {
    if (bucketDays <= 0) return emptyList()
    return checkNotNull(
        RustParsers.request(733, {
            text("STATS_DAILY_ACTIVITY")
            long(nowMs)
            int(bucketDays)
            int(timestamps.size)
            timestamps.forEach(::long)
            int(readingRows.size)
            readingRows.forEach { row ->
                long(row.dayStartMs)
                long(row.durationMs)
                int(row.pagesRead)
            }
            int(dailyCounts.size)
            dailyCounts.forEach { (dayStartMs, count) ->
                long(dayStartMs)
                int(count)
            }
        }) {
            val n = count(Long.SIZE_BYTES * 2 + Int.SIZE_BYTES * 2)
            List(n) {
                val dayStartEpochMs = long()
                val label = text()
                val count = int()
                val readingDurationMs = long()
                StatsDailyActivityPoint(
                    dayStartEpochMs = dayStartEpochMs,
                    label = label,
                    count = count,
                    readingDurationMs = readingDurationMs,
                )
            }
        },
    ) { "Rust stats daily activity (op 733) unavailable" }
}

/** Builds aligned reading trend points (duration + pages per day) for the reading line chart. */
internal fun buildReadingDailyPoints(
    rows: List<ReadingSessionDailyRow>,
    nowMs: Long,
    bucketDays: Int,
): List<StatsReadingDailyPoint> {
    if (bucketDays <= 0) return emptyList()
    return checkNotNull(
        RustParsers.request(733, {
            text("STATS_READING_DAILY")
            long(nowMs)
            int(bucketDays)
            int(rows.size)
            rows.forEach { row ->
                long(row.dayStartMs)
                long(row.durationMs)
                int(row.pagesRead)
            }
        }) {
            val n = count(Long.SIZE_BYTES * 2 + Int.SIZE_BYTES * 2)
            List(n) {
                val dayStartEpochMs = long()
                val label = text()
                val durationMs = long()
                val pagesRead = int()
                StatsReadingDailyPoint(
                    dayStartEpochMs = dayStartEpochMs,
                    label = label,
                    durationMs = durationMs,
                    pagesRead = pagesRead,
                )
            }
        },
    ) { "Rust stats reading daily (op 733) unavailable" }
}

/** Splits reading duration into comic and novel shares for the reading donut chart. */
internal fun buildReadingKindShares(entries: List<ReadingBookEntry>): List<StatsReadingKindShare> {
    if (entries.isEmpty()) return emptyList()
    return checkNotNull(
        RustParsers.request(733, {
            text("STATS_READING_KIND_SHARES")
            strings(ReadingTimeKind.entries.map { it.name })
            int(entries.size)
            entries.forEach { entry ->
                text(entry.kind.name)
                long(entry.stat.totalDurationMs)
            }
        }) {
            val n = count(Long.SIZE_BYTES + Int.SIZE_BYTES * 2)
            List(n) {
                val kind = ReadingTimeKind.valueOf(text())
                val durationMs = long()
                val fraction = Float.fromBits(int())
                StatsReadingKindShare(
                    kind = kind,
                    label = kind.label,
                    durationMs = durationMs,
                    fraction = fraction,
                )
            }
        },
    ) { "Rust stats reading kind shares (op 733) unavailable" }
}
