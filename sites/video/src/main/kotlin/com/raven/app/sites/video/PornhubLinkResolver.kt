package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import java.util.Locale

private val searchPathRegex = Regex("^/video/search/?$", RegexOption.IGNORE_CASE)

internal fun buildPornhubLinkResolver(): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return PornhubSitePlugin.DESCRIPTOR.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        PornhubSitePlugin.extractViewKey(url)?.let { key -> return "${PornhubSitePlugin.BASE_URL}/view_video.php?viewkey=$key" }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        PornhubSitePlugin.extractViewKey(url)?.let { key ->
            return ResolvedLink.Video(
                siteId = SiteId.PORNHUB,
                id = key,
                canonicalUrl = "${PornhubSitePlugin.BASE_URL}/view_video.php?viewkey=$key",
            )
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val rawPath = uri.rawPath.orEmpty()
        if (searchPathRegex.matches(rawPath)) {
            val q = VideoSiteSupport.queryParam(uri, "search")?.takeIf { it.isNotBlank() } ?: return null
            val scope = if (VideoSiteSupport.queryParam(uri, "t").equals("tag", ignoreCase = true)) {
                SearchScope.TAG
            } else {
                SearchScope.ALL
            }
            val sort = when (VideoSiteSupport.queryParam(uri, "o")?.lowercase()) {
                "mr" -> FeedSort.NEWEST
                "mv" -> FeedSort.VIEWS
                "tr" -> FeedSort.RATING
                "lg" -> FeedSort.DURATION
                else -> FeedSort.RELEVANCE
            }
            return ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, query = q, scope = scope, sort = sort, page = page))
        }

        val parts = VideoSiteSupport.pathSegments(uri)
        val orderSort = PornhubRoutes.parseOrderSort(VideoSiteSupport.queryParam(uri, "o"))
        return when (val first = parts.firstOrNull()?.lowercase(Locale.ROOT)) {
            "playlists" -> ResolvedLink.Directory(SiteId.PORNHUB, "playlists", "${PornhubSitePlugin.BASE_URL}/playlists")
            "playlist" -> parts.getOrNull(1)?.takeIf {
                parts.size == 2 && it.isNotEmpty() && it.all { digit -> digit in '0'..'9' }
            }?.let { ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, section = "playlist", category = it)) }
            in PornhubRoutes.specialCategories -> if (parts.size == 1) {
                ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, section = "special", category = first, page = page))
            } else null
            "channels" -> {
                val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                if (slug == null) {
                    ResolvedLink.Directory(SiteId.PORNHUB, "channels", "${PornhubSitePlugin.BASE_URL}/channels")
                } else {
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.PORNHUB,
                            section = first,
                            query = slug,
                            scope = SearchScope.AUTHOR,
                            page = page,
                        ),
                    )
                }
            }
            "pornstar", "model", "users" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { slug ->
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.PORNHUB,
                        section = first,
                        query = slug,
                        scope = SearchScope.AUTHOR,
                        page = page,
                    ),
                )
            }
            "pornstars" -> ResolvedLink.Directory(SiteId.PORNHUB, "pornstars", "${PornhubSitePlugin.BASE_URL}/pornstars")
            "categories" -> {
                val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() && parts.size == 2 }
                if (slug == null) {
                    ResolvedLink.Directory(SiteId.PORNHUB, "categories", "${PornhubSitePlugin.BASE_URL}/categories")
                } else {
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.PORNHUB,
                            category = slug,
                            sort = orderSort,
                            page = page,
                        ),
                    )
                }
            }
            "video" -> {
                val cat = VideoSiteSupport.queryParam(uri, "c")?.takeIf { it.isNotBlank() }
                if (cat != null) {
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.PORNHUB,
                            category = cat,
                            sort = orderSort,
                            page = page,
                        ),
                    )
                } else {
                    val order = VideoSiteSupport.queryParam(uri, "o")?.lowercase()
                    val (section, sort) = when (order) {
                        "ht" -> "featured" to FeedSort.TRENDING
                        "mv" -> "mostviewed" to FeedSort.VIEWS
                        "tr" -> "toprated" to FeedSort.RATING
                        "lg" -> "longest" to FeedSort.DURATION
                        else -> "newest" to FeedSort.NEWEST
                    }
                    ResolvedLink.Feed(FeedRequest(SiteId.PORNHUB, section = section, sort = sort, page = page))
                }
            }
            else -> null
        }
    }
}
