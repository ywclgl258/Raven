package com.raven.app.feature.library

import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle

fun WatchProgress.toMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = MediaKind.VIDEO,
    title = title,
    coverUrl = coverUrl,
    durationSeconds = if (durationMs > 0L) (durationMs / 1000L).toInt() else null,
)

fun ReadingProgress.toWorkMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = workId,
    url = seriesUrl?.takeIf { it.isNotBlank() } ?: url,
    kind = kind,
    title = workTitle,
    coverUrl = coverUrl,
    pageCount = totalPages.takeIf { it > 0 },
)

val ReadingProgress.isSerialWork: Boolean
    get() = seriesId != null

fun ReadingProgress.isWorkCompleted(): Boolean =
    !isSerialWork && CompletionPolicy.isReadingCompleted(this)

fun ReadingProgress.chapterCaption(): String? =
    if (isSerialWork) title else null

fun ReadingProgress.workResumeCaption(): String {
    val chapter = if (isSerialWork) "「$title」· " else ""
    return chapter + resumeCaption()
}

fun ReadingProgress.toMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    pageCount = totalPages.takeIf { it > 0 },
)

fun ShelfItem.toMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
)

fun SmartShelfEntry.toMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
)

fun DownloadItem.toMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = kind.toMediaKind(),
    title = title,
    coverUrl = coverUrl,
    pageCount = if (kind != DownloadKind.VIDEO && totalUnits > 0) totalUnits else null,
)

fun MediaItem.toLibraryShelfItem(shelfId: String = Shelf.WATCH_LATER_ID): ShelfItem = ShelfItem(
    shelfId = shelfId,
    siteId = siteId,
    mediaId = id,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
)

fun FavoriteItem.toShelfItemOrNull(shelfId: String = Shelf.WATCH_LATER_ID): ShelfItem? {
    val mediaKind = kind.toMediaKindOrNull() ?: return null
    return ShelfItem(
        shelfId = shelfId,
        siteId = siteId,
        mediaId = targetId,
        url = url,
        kind = mediaKind,
        title = title,
        coverUrl = coverUrl,
    )
}

fun FavoriteItem.toMediaItemOrNull(): MediaItem? {
    val mediaKind = kind.toMediaKindOrNull() ?: return null
    return MediaItem(
        siteId = siteId,
        id = targetId,
        url = url,
        kind = mediaKind,
        title = title,
        coverUrl = coverUrl,
    )
}

fun WatchProgress.resumeCaption(): String {
    val pos = RavenFormatters.formatDurationMs(positionMs)
    val dur = RavenFormatters.formatDurationMs(durationMs)
    return when {
        completed -> "已看完"
        dur.isNotEmpty() -> "已看 $pos / $dur"
        pos.isNotEmpty() -> "已看 $pos"
        else -> "继续观看"
    }
}

fun ReadingProgress.resumeCaption(): String = when {
    completed -> "已读完"
    totalPages > 0 -> "第 ${RavenFormatters.formatPageProgress(currentPage, totalPages)} 页"
    currentPage > 0 -> "第 $currentPage 页"
    else -> "继续阅读"
}
