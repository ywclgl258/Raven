package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * rou.video link resolution between videos, series, tags, and feeds.
 */
internal class RouvideoLinkResolver : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return RouvideoSitePlugin.DESCRIPTOR.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        RouvideoRoutes.canonicalVideoUrl(url)?.let { return it }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        RouvideoRoutes.canonicalVideoUrl(url)?.let { canonical ->
            val id = canonical.substringAfterLast('/')
            return ResolvedLink.Video(SiteId.ROUVIDEO, id, canonical)
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val parts = VideoSiteSupport.pathSegments(uri)
        val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return when (parts.firstOrNull()?.lowercase()) {
            "t" -> parts.getOrNull(1)?.takeIf {
                parts.size == 2 && it.isNotBlank() && it != "." && it != ".." && '/' !in it
            }?.let { tag ->
                ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, section = "t", category = tag, page = page))
            }
            "s" -> RouvideoRoutes.extractSeriesId(url)?.let { sid ->
                ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, query = sid, scope = SearchScope.TAG, page = page))
            }
            "search" -> VideoSiteSupport.queryParam(uri, "q")?.takeIf { it.isNotBlank() }?.let { q ->
                ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, query = q, scope = SearchScope.ALL, page = page))
            }
            "v", "series" -> {
                val tag = VideoSiteSupport.queryParam(uri, "tag")?.takeIf { it.isNotBlank() }
                if (tag != null) {
                    ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, category = tag, page = page))
                } else if (parts.first().equals("v", ignoreCase = true)) {
                    ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, section = "v", page = page))
                } else if (parts.size == 1) {
                    ResolvedLink.Directory(SiteId.ROUVIDEO, "series", "${RouvideoSitePlugin.BASE_URL}/series")
                } else {
                    null
                }
            }
            "cat" -> ResolvedLink.Directory(SiteId.ROUVIDEO, "category", "${RouvideoSitePlugin.BASE_URL}/cat")
            "home", null -> ResolvedLink.Feed(FeedRequest(SiteId.ROUVIDEO, section = "home", page = page))
            else -> null
        }
    }
}
