package com.raven.app.core.database.repository

import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.database.entity.WatchProgressEntity

// Keep the SQL bind order shared between normal edits and backup import.
// These values never cross JNI. The existing Room converters own the persisted JSON format.
private val converters = RavenTypeConverters()

internal fun TagSubscriptionEntity.arguments(): Array<Any?> = arrayOf(
    siteId, slug, scope.name, label, url, sortOrder, createdAt, lastCheckedAt, avgUpdateIntervalMs, nextCheckAfterMs,
)

internal fun SavedSearchEntity.arguments(): Array<Any?> = arrayOf(
    id, name, query, scope.name, converters.fromStringList(siteIds), mediaKind?.name, sort.name, language.name,
    converters.fromAdvancedSearchFilters(filters), createdAt, lastCheckedAt, converters.fromStringList(baselinedSiteIds),
)

internal fun SeriesFollowEntity.arguments(): Array<Any?> = arrayOf(
    siteId, seriesId, title, url, coverUrl, createdAt, lastCheckedAt, converters.fromStringList(seenChapterIds),
    autoDownload, avgUpdateIntervalMs, nextCheckAfterMs,
)

internal fun UpdateInboxEntity.arguments(): Array<Any?> = arrayOf(
    id, sourceKind.name, sourceId, sourceLabel, siteId, mediaId, converters.fromMediaItem(item), discoveredAt, isRead,
)

internal fun WatchProgressEntity.arguments(): Array<Any?> = arrayOf(
    siteId, mediaId, url, title, coverUrl, positionMs, durationMs, updatedAt, completed, quality,
)

internal fun ReadingProgressEntity.arguments(): Array<Any?> = arrayOf(
    siteId, mediaId, url, title, coverUrl, kind.name, currentPage, totalPages, scrollOffsetPx, updatedAt,
    completed, seriesId, seriesTitle, seriesUrl,
)

internal fun FavoriteEntity.arguments(): Array<Any?> = arrayOf(
    siteId, kind.name, targetId, title, url, coverUrl, addedAt, converters.fromStringMap(extra),
)

internal fun ShelfItemEntity.arguments(): Array<Any?> = arrayOf(
    shelfId, siteId, mediaId, url, kind.name, title, coverUrl, position, addedAt, completed,
    durationSeconds, pageCount, completionChangedAt,
)

internal fun SmartShelfEntity.arguments(): Array<Any?> = arrayOf(
    id, name, rule.name, mediaKindFilter?.name, siteIdFilter, isPinned, createdAt, filterJson,
)

internal fun PageBookmarkEntity.arguments(): Array<Any?> = arrayOf(
    id, siteId, mediaId, url, title, coverUrl, page, totalPages, scrollOffsetPx, note, createdAt,
)

internal fun TimeBookmarkEntity.arguments(): Array<Any?> = arrayOf(
    id, siteId, mediaId, url, title, coverUrl, positionMs, durationMs, label, groupName, createdAt, endPositionMs,
)

internal fun ImageFavoriteEntity.arguments(): Array<Any?> = arrayOf(
    id, siteId, mediaId, mediaTitle, pageUrl, imageUrl, pageIndex, addedAt,
)

internal fun BlockedTermEntity.arguments(): Array<Any?> = arrayOf(
    siteId, term, createdAt,
)

internal fun SearchHistoryEntity.arguments(): Array<Any?> = arrayOf(
    siteId, query, scope.name, searchedAt,
)

internal fun PlaybackPreferencesEntity.arguments(): Array<Any?> = arrayOf(
    siteId, defaultSpeed, longPressSpeed, seekStepSeconds, gestureSensitivitySeconds, preferredQuality,
    autoFullscreen, autoDownload, subtitleOffsetMs,
)

internal fun ReaderPreferencesEntity.arguments(): Array<Any?> = arrayOf(
    siteId, mediaId, mode.name, fit.name, startPosition.name, cropPercent, combineCover, preferOriginalImages,
    volumeKeyPaging, reverseVolumeKeys, keepScreenOn, brightnessPercent, colorFilter, colorFilterIntensity,
    autoTrimMargins, autoScrollSpeedDp, spreadPageOffset, spreadSoloWidePages, spreadPageShift, tapZonePreset,
    stripPageGapDp, smartEdgeBackground, autoWebtoonDetect, backgroundPalette, pageAnimation, tapZoneActions,
)

internal fun TagTranslationEntity.arguments(): Array<Any?> = arrayOf(
    source.name, namespace, rawSlug, chineseName, intro, updatedAt,
)

internal fun NovelAnnotationEntity.arguments(): Array<Any?> = arrayOf(
    id, siteId, mediaId, chapterId, chapterTitle, chapterIndex, blockIndex, startOffset, endOffset,
    textExcerpt, note, color, createdAt, updatedAt,
)

internal fun ReadingSessionEntity.arguments(): Array<Any?> = arrayOf(
    siteId, mediaId, mediaTitle, mediaKind, startedAt, durationMs, pagesRead,
)
