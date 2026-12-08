package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * Rule34Video link resolution: canonical video/feed/directory routing.
 */
internal class R34vLinkResolver : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return R34vSitePlugin.DESCRIPTOR.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val path = uri.rawPath.orEmpty()
        R34vModels.videoIdRegex.find(path)?.let { match ->
            return "${R34vSitePlugin.BASE_URL}/video/${match.groupValues[1]}/"
        }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val segments = VideoSiteSupport.pathSegments(uri)
        if (segments.isEmpty()) {
            return ResolvedLink.Feed(FeedRequest(siteId = SiteId.R34V, section = "latest"))
        }
        val sort = R34vRoutes.parseSortParam(VideoSiteSupport.queryParam(uri, "sort_by"))
        return when (segments[0].lowercase()) {
            "video" -> videoLink(segments)
            "search" -> searchLink(segments, sort)
            "tags", "models", "categories", "channels" -> directoryOrFeed(segments, segments[0].lowercase(), sort)
            "characters" -> characterLink(segments, sort)
            "top-characters" -> topCharactersLink(segments)
            "top-model" -> ResolvedLink.Directory(
                SiteId.R34V,
                "artists",
                "${R34vSitePlugin.BASE_URL}/top-model/?sort=az",
            )
            "latest-updates" -> sectionLink(segments, "latest", sort)
            "most-popular" -> sectionLink(segments, "popular", sort)
            "top-rated" -> sectionLink(segments, "rated", sort)
            "for-you" -> ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "foryou", sort = sort))
            else -> null
        }
    }

    private fun pageOf(segments: List<String>): Int =
        segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1

    private fun videoLink(segments: List<String>): ResolvedLink? {
        val id = segments.getOrNull(1)?.takeIf { it.all(Char::isDigit) } ?: return null
        return ResolvedLink.Video(SiteId.R34V, id, "${R34vSitePlugin.BASE_URL}/video/$id/")
    }

    private fun searchLink(segments: List<String>, sort: FeedSort): ResolvedLink? {
        val query = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink.Feed(
            FeedRequest(SiteId.R34V, query = query, scope = SearchScope.ALL, sort = sort, page = pageOf(segments)),
        )
    }

    private fun characterLink(segments: List<String>, sort: FeedSort): ResolvedLink? {
        val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink.Feed(
            FeedRequest(SiteId.R34V, query = slug, scope = SearchScope.CHARACTER, sort = sort, page = pageOf(segments)),
        )
    }

    private fun directoryOrFeed(segments: List<String>, section: String, sort: FeedSort): ResolvedLink {
        val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
            ?: return ResolvedLink.Directory(SiteId.R34V, section, "${R34vSitePlugin.BASE_URL}/$section/")
        val page = pageOf(segments)
        val request = when (section) {
            "tags" -> FeedRequest(SiteId.R34V, query = slug, scope = SearchScope.TAG, sort = sort, page = page)
            "models" -> FeedRequest(SiteId.R34V, query = slug, scope = SearchScope.AUTHOR, sort = sort, page = page)
            "categories" -> FeedRequest(SiteId.R34V, category = slug, sort = sort, page = page)
            else -> FeedRequest(SiteId.R34V, section = "channel:$slug", sort = sort, page = page)
        }
        return ResolvedLink.Feed(request)
    }

    private fun sectionLink(segments: List<String>, section: String, sort: FeedSort): ResolvedLink =
        ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = section, sort = sort, page = pageOf(segments)))

    private fun topCharactersLink(segments: List<String>): ResolvedLink {
        val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() }
        val section = if (slug == null) "works" else "work:$slug"
        val canonical = if (slug == null) {
            "${R34vSitePlugin.BASE_URL}/top-characters/"
        } else {
            "${R34vSitePlugin.BASE_URL}/top-characters/$slug/"
        }
        return ResolvedLink.Directory(SiteId.R34V, section, canonical)
    }
}
