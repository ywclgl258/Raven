package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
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

internal fun buildDailyActivityBuckets(timestamps: List<Long>, nowMs: Long, bucketDays: Int): List<StatsDailyActivityPoint> {
    if (bucketDays <= 0) return emptyList()
    val todayDayIndex = Math.floorDiv(nowMs, DAY_MILLIS)
    val startDayIndex = todayDayIndex - (bucketDays - 1)
    val counts = IntArray(bucketDays)
    for (timestamp in timestamps) {
        if (timestamp <= 0L) continue
        val offset = (Math.floorDiv(timestamp, DAY_MILLIS) - startDayIndex).toInt()
        if (offset in 0 until bucketDays) counts[offset] += 1
    }
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    return List(bucketDays) { index ->
        val dayStartMs = (startDayIndex + index) * DAY_MILLIS
        calendar.timeInMillis = dayStartMs
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        StatsDailyActivityPoint(dayStartEpochMs = dayStartMs, label = "$month/$day", count = counts[index])
    }
}
