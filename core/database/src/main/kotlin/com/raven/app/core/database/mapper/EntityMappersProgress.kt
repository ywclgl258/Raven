package com.raven.app.core.database.mapper

import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId

fun WatchProgress.toEntity(): WatchProgressEntity = WatchProgressEntity(
    siteId = siteId.value,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    positionMs = positionMs.coerceAtLeast(0L),
    durationMs = durationMs.coerceAtLeast(0L),
    updatedAt = updatedAt,
    completed = completed,
    quality = quality,
)

fun WatchProgressEntity.toDomain(): WatchProgress = WatchProgress(
    siteId = SiteId(siteId),
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
    completed = completed,
    quality = quality,
)

fun ReadingProgress.toEntity(): ReadingProgressEntity = ReadingProgressEntity(
    siteId = siteId.value,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    kind = kind,
    currentPage = currentPage.coerceAtLeast(0),
    totalPages = totalPages.coerceAtLeast(0),
    scrollOffsetPx = scrollOffsetPx,
    updatedAt = updatedAt,
    completed = completed,
    seriesId = seriesId?.takeIf(String::isNotBlank) ?: workId.takeIf { it != mediaId },
    seriesTitle = seriesTitle,
    seriesUrl = seriesUrl,
)

fun ReadingProgressEntity.toDomain(): ReadingProgress = ReadingProgress(
    siteId = SiteId(siteId),
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    kind = kind,
    currentPage = currentPage,
    totalPages = totalPages,
    scrollOffsetPx = scrollOffsetPx,
    updatedAt = updatedAt,
    completed = completed,
    seriesId = seriesId,
    seriesTitle = seriesTitle,
    seriesUrl = seriesUrl,
)

fun FavoriteItem.toEntity(): FavoriteEntity = FavoriteEntity(
    siteId = siteId.value,
    kind = kind,
    targetId = targetId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    addedAt = addedAt,
    extra = extra,
)

fun FavoriteEntity.toDomain(): FavoriteItem = FavoriteItem(
    siteId = SiteId(siteId),
    targetId = targetId,
    kind = kind,
    title = title,
    url = url,
    coverUrl = coverUrl,
    addedAt = addedAt,
    extra = extra,
)

fun LikedMedia.toEntity(): MediaLikeEntity = MediaLikeEntity(
    siteId = siteId.value,
    mediaId = mediaId,
    kind = kind,
    title = title,
    url = url,
    coverUrl = coverUrl,
    authorName = authorName,
    tagsJson = RavenTypeConverters.encodeTagRefList(tags),
    likedAt = likedAt,
)

fun MediaLikeEntity.toDomain(): LikedMedia = LikedMedia(
    siteId = SiteId(siteId),
    mediaId = mediaId,
    kind = kind,
    title = title,
    url = url,
    coverUrl = coverUrl,
    authorName = authorName,
    tags = RavenTypeConverters.decodeTagRefList(tagsJson),
    likedAt = likedAt,
)
