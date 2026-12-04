package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.sites.video.IwaraPayloadParser.idRegex
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_HOSTS
import com.raven.app.sites.video.IwaraSitePlugin.Companion.BASE_URL
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DESCRIPTOR
import java.net.URI

internal object IwaraLinkResolver : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return DESCRIPTOR.matchesRequestHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        extractMediaId(url, "video")?.let { return "$BASE_URL/video/$it" }
        extractMediaId(url, "image")?.let { return "$BASE_URL/image/$it" }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val host = uri.host?.lowercase() ?: return null
        val isApi = host in API_HOSTS
        if (isApi && !isValidApiLink(uri)) return null
        val segments = VideoSiteSupport.pathSegments(uri)
        return when (val path = segments.firstOrNull()?.lowercase()) {
            "video", "image" -> resolveMedia(uri, path, segments.getOrNull(1))
            "profile", "user" -> resolveAuthor(segments.getOrNull(1), isApi)
            "search" -> resolveSearch(uri, isApi)
            "videos", "images" -> if (segments.size == 1) resolveListing(uri, path, isApi) else null
            else -> null
        }
    }

    fun extractMediaId(url: String, path: String): String? {
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!DESCRIPTOR.matchesRequestHost(host)) return null
        val parts = VideoSiteSupport.pathSegments(uri)
        return parts.getOrNull(1)?.takeIf { parts.firstOrNull() == path && idRegex.matches(it) }
    }

    fun pageIndex(uri: URI): Int? = uri.rawFragment?.removePrefix("page=")?.toIntOrNull()
        ?: VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()

    private fun isValidApiLink(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) && (uri.port <= 0 || uri.port == 443) && uri.rawUserInfo.isNullOrEmpty()

    private fun resolveMedia(uri: URI, path: String, id: String?): ResolvedLink? {
        val mediaId = id?.takeIf { idRegex.matches(it) } ?: return null
        val canonical = "$BASE_URL/$path/$mediaId"
        return if (path == "video") {
            ResolvedLink.Video(SiteId.IWARA, mediaId, canonical)
        } else {
            ResolvedLink.Gallery(SiteId.IWARA, mediaId, canonical, pageIndex(uri))
        }
    }

    private fun resolveAuthor(user: String?, isApi: Boolean): ResolvedLink.Feed? {
        if (isApi || user.isNullOrBlank()) return null
        return ResolvedLink.Feed(FeedRequest(siteId = SiteId.IWARA, query = user, scope = SearchScope.AUTHOR))
    }

    private fun resolveSearch(uri: URI, isApi: Boolean): ResolvedLink.Feed? {
        val params = VideoSiteSupport.parseQueryParams(uri)
        val query = params["query"]?.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val type = params["type"]?.firstOrNull()?.lowercase()
        return ResolvedLink.Feed(
            FeedRequest(
                siteId = SiteId.IWARA,
                query = query,
                scope = SearchScope.ALL,
                sort = IwaraFeed.parseApiSort(params["sort"]?.firstOrNull()),
                page = feedPage(params["page"]?.firstOrNull(), isApi) ?: 1,
                mediaKind = if (type == "images") MediaKind.PHOTO else MediaKind.VIDEO,
            ),
        )
    }

    private fun resolveListing(uri: URI, path: String, isApi: Boolean): ResolvedLink.Feed? {
        val kind = if (path == "images") MediaKind.PHOTO else MediaKind.VIDEO
        val params = VideoSiteSupport.parseQueryParams(uri)
        val page = feedPage(params["page"]?.firstOrNull(), isApi) ?: return null
        val tags = params["tags"]?.firstOrNull().orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val user = params["user"]?.firstOrNull()?.takeIf { it.isNotBlank() }
        val (year, month) = IwaraPayloadParser.parseDateFilterParam(params["date"]?.firstOrNull())
        val query = user ?: tags.firstOrNull()
        val scope = when {
            user != null -> SearchScope.AUTHOR
            query != null -> SearchScope.TAG
            else -> SearchScope.ALL
        }
        val section = when {
            query != null -> null
            kind == MediaKind.PHOTO -> "images"
            else -> "latest"
        }
        return ResolvedLink.Feed(
            FeedRequest(
                siteId = SiteId.IWARA,
                section = section,
                query = query,
                scope = scope,
                sort = IwaraFeed.parseApiSort(params["sort"]?.firstOrNull()),
                page = page,
                mediaKind = kind,
                advancedFilters = AdvancedSearchFilters(
                    includeTags = if (scope == SearchScope.TAG) tags.drop(1) else tags,
                    year = year,
                    month = month,
                ),
            ),
        )
    }

    private fun feedPage(rawPage: String?, isApi: Boolean): Int? {
        if (rawPage == null) return 1
        val page = rawPage.toIntOrNull()
        if (!isApi) return page?.coerceAtLeast(1) ?: 1
        return page?.takeIf { it in 0 until Int.MAX_VALUE }?.plus(1)
    }
}
