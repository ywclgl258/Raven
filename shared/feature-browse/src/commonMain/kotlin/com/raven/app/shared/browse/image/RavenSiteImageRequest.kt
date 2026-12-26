package com.raven.app.shared.browse.image

import androidx.compose.runtime.Immutable

/**
 * Enforces site-partitioned Coil 3 cache keys (`<siteId>|<url>`) so identical CDN URLs across
 * different sites never collide in memory or disk cache.
 */
fun ravenImageCacheKey(siteId: String, url: String): String = "$siteId|$url"

/**
 * Site-aware image request passed to Coil 3 via [RavenSiteImageKeyer] and [RavenSiteImageFetcher].
 */
@Immutable
data class RavenSiteImageRequest(
    val siteId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val jmChapterId: Long? = null,
    val jmFilenameStem: String? = null,
    val cacheKey: String = ravenImageCacheKey(siteId, url),
)
