package com.raven.app.core.database.mapper

import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.UpdateInboxItem

fun PageBookmark.toEntity(): PageBookmarkEntity = PageBookmarkEntity(
    id = id,
    siteId = siteId.value,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    page = page,
    totalPages = totalPages,
    scrollOffsetPx = scrollOffsetPx,
    note = note,
    createdAt = createdAt,
)

fun PageBookmarkEntity.toDomain(): PageBookmark = PageBookmark(
    id = id,
    siteId = SiteId(siteId),
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    page = page,
    totalPages = totalPages,
    scrollOffsetPx = scrollOffsetPx,
    note = note,
    createdAt = createdAt,
)

fun TimeBookmark.toEntity(): TimeBookmarkEntity = TimeBookmarkEntity(
    id = id,
    siteId = siteId.value,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    positionMs = positionMs.coerceAtLeast(0L),
    durationMs = durationMs.coerceAtLeast(0L),
    label = label,
    groupName = groupName,
    createdAt = createdAt,
    endPositionMs = endPositionMs?.takeIf { it > positionMs.coerceAtLeast(0L) },
)

fun TimeBookmarkEntity.toDomain(): TimeBookmark = TimeBookmark(
    id = id,
    siteId = SiteId(siteId),
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    positionMs = positionMs,
    durationMs = durationMs,
    label = label,
    groupName = groupName,
    createdAt = createdAt,
    endPositionMs = endPositionMs?.takeIf { it > positionMs.coerceAtLeast(0L) },
)

fun ImageFavorite.toEntity(): ImageFavoriteEntity = ImageFavoriteEntity(
    id = id,
    siteId = siteId.value,
    mediaId = mediaId,
    mediaTitle = mediaTitle,
    pageUrl = pageUrl,
    imageUrl = imageUrl,
    pageIndex = pageIndex,
    addedAt = addedAt,
)

fun ImageFavoriteEntity.toDomain(): ImageFavorite = ImageFavorite(
    id = id,
    siteId = SiteId(siteId),
    mediaId = mediaId,
    mediaTitle = mediaTitle,
    pageUrl = pageUrl,
    imageUrl = imageUrl,
    pageIndex = pageIndex,
    addedAt = addedAt,
)

fun TagSubscription.toEntity(): TagSubscriptionEntity = TagSubscriptionEntity(
    siteId = siteId.value,
    slug = slug,
    label = label.ifBlank { slug },
    url = url,
    scope = scope,
    sortOrder = sortOrder,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)

fun TagSubscriptionEntity.toDomain(): TagSubscription = TagSubscription(
    siteId = SiteId(siteId),
    slug = slug,
    label = label,
    url = url,
    scope = scope,
    sortOrder = sortOrder,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)

fun SeriesFollow.toEntity(): SeriesFollowEntity = SeriesFollowEntity(
    siteId = siteId.value,
    seriesId = seriesId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    createdAt = createdAt.takeIf { it > 0L } ?: 0L,
    lastCheckedAt = lastCheckedAt,
    seenChapterIds = seenChapterIds,
    autoDownload = autoDownload,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)

fun SeriesFollowEntity.toDomain(): SeriesFollow = SeriesFollow(
    siteId = SiteId(siteId),
    seriesId = seriesId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    seenChapterIds = seenChapterIds,
    autoDownload = autoDownload,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)

fun SavedSearch.toEntity(): SavedSearchEntity = SavedSearchEntity(
    id = id,
    name = name,
    query = query,
    scope = scope,
    siteIds = siteIds.map { it.value },
    mediaKind = mediaKind,
    sort = sort,
    language = language,
    filters = filters,
    createdAt = createdAt,
    baselinedSiteIds = baselinedSiteIds.map { it.value },
    lastCheckedAt = lastCheckedAt,
)

fun SavedSearchEntity.toDomain(): SavedSearch = SavedSearch(
    id = id,
    name = name,
    query = query,
    scope = scope,
    siteIds = siteIds.mapNotNull { token -> token.trim().takeIf(String::isNotEmpty)?.let(SiteId::of) },
    mediaKind = mediaKind,
    sort = sort,
    language = language,
    filters = filters,
    createdAt = createdAt,
    baselinedSiteIds = baselinedSiteIds.map(SiteId::of),
    lastCheckedAt = lastCheckedAt,
)

fun UpdateInboxItem.toEntity(): UpdateInboxEntity = UpdateInboxEntity(
    id = id,
    sourceKind = sourceKind,
    sourceId = sourceId,
    sourceLabel = sourceLabel,
    siteId = item.siteId.value,
    mediaId = item.id,
    item = item,
    discoveredAt = discoveredAt,
    isRead = isRead,
)

fun UpdateInboxEntity.toDomain(): UpdateInboxItem = UpdateInboxItem(
    id = id,
    sourceKind = sourceKind,
    sourceId = sourceId,
    sourceLabel = sourceLabel,
    item = item,
    discoveredAt = discoveredAt,
    isRead = isRead,
)

fun BlockedTerm.toEntity(): BlockedTermEntity = BlockedTermEntity(
    siteId = siteId.value,
    term = term,
    createdAt = createdAt,
)

fun BlockedTermEntity.toDomain(): BlockedTerm = BlockedTerm(
    siteId = SiteId(siteId),
    term = term,
    createdAt = createdAt,
)

fun SearchHistoryEntry.toEntity(): SearchHistoryEntity = SearchHistoryEntity(
    siteId = siteId.value,
    query = query,
    scope = scope,
    searchedAt = searchedAt,
)

fun SearchHistoryEntity.toDomain(): SearchHistoryEntry = SearchHistoryEntry(
    siteId = SiteId(siteId),
    query = query,
    scope = scope,
    searchedAt = searchedAt,
)
