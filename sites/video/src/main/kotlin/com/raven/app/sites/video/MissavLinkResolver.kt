package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI

/**
 * MissAV link resolution across primary and mirror hosts.
 */
internal class MissavLinkResolver(
    private val router: HostRouter,
) : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val host = UrlSanitizer.extractHost(url) ?: return false
        return MissavSitePlugin.DESCRIPTOR.matchesHost(host) || host in router.candidateHosts()
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        MissavRoutes.canonicalVideoUrl(url, mirrors = router.candidateHosts())?.let { return it }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        MissavRoutes.canonicalVideoUrl(url, mirrors = router.candidateHosts())?.let { canonical ->
            val code = canonical.substringAfterLast('/')
            return ResolvedLink.Video(SiteId.MISSAV, code, canonical)
        }
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        val parts = pathWithoutMirrorAndLang(uri)
        if (parts.isEmpty()) {
            return ResolvedLink.Feed(FeedRequest(SiteId.MISSAV, section = "new"))
        }
        val base = MissavSitePlugin.BASE_URL
        val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return resolvePath(parts, base, page, sortFromQuery(uri))
    }

    private fun pathWithoutMirrorAndLang(uri: URI): List<String> {
        val rawParts = VideoSiteSupport.pathSegments(uri)
        val withoutMirror = if (rawParts.size > 1 && MissavModels.mirrorSegmentRegex.matches(rawParts.first())) {
            rawParts.drop(1)
        } else {
            rawParts
        }
        return if (withoutMirror.size > 1 && withoutMirror.first().matches(MissavModels.langPrefixRegex)) {
            withoutMirror.drop(1)
        } else {
            withoutMirror
        }
    }

    private fun sortFromQuery(uri: URI): FeedSort = when (VideoSiteSupport.queryParam(uri, "sort")) {
        "views" -> FeedSort.VIEWS
        "saved" -> FeedSort.LIKES
        "monthly_views", "today_views" -> FeedSort.POPULAR
        "released_at", "published_at" -> FeedSort.NEWEST
        else -> FeedSort.DEFAULT
    }

    private fun resolvePath(parts: List<String>, base: String, page: Int, sort: FeedSort): ResolvedLink? {
        val head = parts[0].lowercase()
        val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return when (head) {
            "search" -> slug?.let {
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.MISSAV,
                        query = it,
                        scope = SearchScope.ALL,
                        sort = if (sort == FeedSort.DEFAULT) FeedSort.RELEVANCE else sort,
                        page = page,
                    ),
                )
            }
            "genres" -> slug?.let { tagFeed(it, page, sort) }
                ?: directory("genres", "$base/genres")
            "actresses" -> {
                val author = parts.getOrNull(1)?.takeIf { it.isNotBlank() && it != "ranking" }
                author?.let { authorFeed(it, page, sort) }
                    ?: directory("actresses", "$base/actresses")
            }
            "makers" -> slug?.let { categoryFeed("makers/$it", page, sort) }
                ?: directory("makers", "$base/makers")
            "series", "labels", "tags" -> slug?.let { categoryFeed("$head/$it", page, sort) }
            "uncensored-leak", "chinese-subtitle" -> categoryFeed(head, page, sort)
            "today-hot", "weekly-hot", "monthly-hot" -> ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.MISSAV, section = head, sort = FeedSort.POPULAR, page = page),
            )
            "new", "release" -> ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.MISSAV, section = head, sort = newestUnlessDefault(sort), page = page),
            )
            else -> null
        }
    }

    private fun tagFeed(slug: String, page: Int, sort: FeedSort): ResolvedLink = ResolvedLink.Feed(
        FeedRequest(
            siteId = SiteId.MISSAV,
            query = slug,
            scope = SearchScope.TAG,
            sort = newestUnlessDefault(sort),
            page = page,
        ),
    )

    private fun authorFeed(slug: String, page: Int, sort: FeedSort): ResolvedLink = ResolvedLink.Feed(
        FeedRequest(
            siteId = SiteId.MISSAV,
            query = slug,
            scope = SearchScope.AUTHOR,
            sort = newestUnlessDefault(sort),
            page = page,
        ),
    )

    private fun categoryFeed(category: String, page: Int, sort: FeedSort): ResolvedLink = ResolvedLink.Feed(
        FeedRequest(
            siteId = SiteId.MISSAV,
            category = category,
            sort = newestUnlessDefault(sort),
            page = page,
        ),
    )

    private fun directory(section: String, url: String): ResolvedLink =
        ResolvedLink.Directory(SiteId.MISSAV, section, url)

    private fun newestUnlessDefault(sort: FeedSort): FeedSort =
        if (sort == FeedSort.DEFAULT) FeedSort.NEWEST else sort
}
