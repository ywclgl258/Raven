package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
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

    private val feedPaths = setOf("/top.php", "/category.php", "/search.php")

    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        if (parsed.encodedPath in feedPaths) {
            val feed = routing.parseFeedUrl(parsed) ?: return null
            return routing.resolveFeedUrl(feed, feed.page, feed.query.orEmpty())
        }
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
        if (parsed.encodedPath in feedPaths) {
            return routing.parseFeedUrl(parsed)?.let { ResolvedLink.Feed(it) }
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
