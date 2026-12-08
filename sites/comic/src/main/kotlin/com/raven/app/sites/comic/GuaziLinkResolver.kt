package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * URL recognition and resolution for the 瓜子漫画 plugin.
 */
internal class GuaziLinkResolver(
    private val descriptor: SiteDescriptor,
    private val routing: GuaziRouting,
) : LinkResolver {

    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        val id = routing.extractComicId(parsed.toString()) ?: return null
        val base = "${descriptor.baseUrl}/comic.php?id=$id"
        return if (parsed.fragment.equals(GuazimanhuaSitePlugin.CHAPTERS_FRAGMENT, ignoreCase = true)) {
            "$base#${GuazimanhuaSitePlugin.CHAPTERS_FRAGMENT}"
        } else {
            base
        }
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        if (parsed.encodedPath.endsWith("/category.php") || parsed.encodedPath.endsWith("/search.php")) {
            val keyword = parsed.queryParameter("keyword")?.ifBlank { null }
                ?: parsed.queryParameter("q")?.ifBlank { null }
            val cid = parsed.queryParameter("cid")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            val page = parsed.queryParameter("page")?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            val sort = when (parsed.queryParameter("sort")?.lowercase()) {
                "hits" -> FeedSort.POPULAR
                "daily" -> FeedSort.TRENDING
                "score" -> FeedSort.RATING
                "update" -> FeedSort.NEWEST
                else -> FeedSort.DEFAULT
            }
            if (keyword != null) {
                return ResolvedLink.Feed(
                    FeedRequest(siteId = SiteId.GUAZIMANHUA, query = keyword, sort = sort, page = page),
                )
            }
            if (cid != null) {
                return ResolvedLink.Feed(
                    FeedRequest(siteId = SiteId.GUAZIMANHUA, section = "cid_$cid", category = "cid_$cid", sort = sort, page = page),
                )
            }
        }
        val id = routing.extractComicId(parsed.toString()) ?: return null
        if (parsed.fragment.equals(GuazimanhuaSitePlugin.CHAPTERS_FRAGMENT, ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.GUAZIMANHUA, section = GuazimanhuaSitePlugin.CHAPTERS_SECTION, category = id),
            )
        }
        return ResolvedLink.Gallery(SiteId.GUAZIMANHUA, id, "${descriptor.baseUrl}/comic.php?id=$id")
    }
}
