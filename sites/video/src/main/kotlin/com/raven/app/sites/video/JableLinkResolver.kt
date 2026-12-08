package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * Jable link resolution: videos, searches, categories, labels, and legacy `jable.tv` links.
 */
internal class JableLinkResolver : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return JableSitePlugin.DESCRIPTOR.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        JableRoutes.extractVideoId(url)?.let { id -> return "${JableSitePlugin.BASE_URL}/vodplay/$id-1-1/" }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        JableRoutes.extractVideoId(url)?.let { id ->
            return ResolvedLink.Video(
                siteId = SiteId.JABLE,
                id = id,
                canonicalUrl = "${JableSitePlugin.BASE_URL}/vodplay/$id-1-1/",
            )
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val parts = VideoSiteSupport.pathSegments(uri)
        if (parts.isEmpty()) {
            return ResolvedLink.Feed(FeedRequest(SiteId.JABLE, section = "new"))
        }
        return when (parts[0].lowercase()) {
            "vodsearch" -> {
                val rawSegment = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                val match = JableModels.vodSearchSegmentRegex.matchEntire(rawSegment)
                val query = HtmlUrlCleaner.cleanText(match?.groupValues?.get(1) ?: rawSegment)
                val sort = if (match?.groupValues?.get(2) == "hits") FeedSort.POPULAR else FeedSort.NEWEST
                val page = match?.groupValues?.get(4)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.JABLE,
                        query = query,
                        scope = SearchScope.ALL,
                        sort = sort,
                        page = page,
                    ),
                )
            }
            "vodtype" -> {
                val cat = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                val page = if (parts.getOrNull(2) == "page") {
                    parts.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                } else {
                    1
                }
                ResolvedLink.Feed(FeedRequest(SiteId.JABLE, category = cat, page = page))
            }
            "label" -> {
                val key = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                val page = if (parts.getOrNull(2) == "page") {
                    parts.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                } else {
                    1
                }
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.JABLE,
                        section = key,
                        sort = if (key == "hot") FeedSort.POPULAR else FeedSort.NEWEST,
                        page = page,
                    ),
                )
            }
            // Recognize shared original `jable.tv/videos/<code-slug>/` links and route to search.
            "videos" -> {
                val code = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.JABLE,
                        query = code,
                        scope = SearchScope.ALL,
                        sort = FeedSort.NEWEST,
                    ),
                )
            }
            else -> null
        }
    }
}
