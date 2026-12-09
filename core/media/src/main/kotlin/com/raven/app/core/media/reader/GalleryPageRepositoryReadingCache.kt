package com.raven.app.core.media.reader

import com.raven.app.core.model.SiteId

/**
 * Reading-cache maintenance for [GalleryPageRepository].
 *
 * Same-package extensions keeping the facade under the detekt function ceiling; each one only
 * forwards to [GalleryPageCache].
 */
fun GalleryPageRepository.readingCacheStats(siteId: SiteId): Pair<Int, Long> = cache.stats(siteId)

fun GalleryPageRepository.readingCacheBytes(): Long = cache.totalBytes()

fun GalleryPageRepository.clearReadingCache(siteId: SiteId) = cache.clearSite(siteId)

fun GalleryPageRepository.clearIncognitoCache() = cache.clearIncognito()

fun GalleryPageRepository.clearAllReadingCaches() = cache.clearAll()

fun GalleryPageRepository.clearFinishedReadingCaches(
    galleryUrls: Map<SiteId, Set<String>>,
    cutoffMs: Long,
) = cache.clearFinished(galleryUrls, cutoffMs)

