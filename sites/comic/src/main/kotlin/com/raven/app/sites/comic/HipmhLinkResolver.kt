package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * URL recognition and resolution for the 嬉皮漫畫 plugin.
 */
internal class HipmhLinkResolver(
    private val site: HipmhSitePlugin,
) : LinkResolver {

    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return site.descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { site.descriptor.matchesHost(it.host) } ?: return null
        parseChapterHid(parsed.toString())?.let { hid ->
            return "${HipmhSitePlugin.READER_BASE}/chapter/$hid"
        }
        val slug = extractWorkSlug(parsed.toString()) ?: return null
        val base = "${site.descriptor.baseUrl}/works/$slug"
        return if (parsed.fragment.equals("chapters", ignoreCase = true)) "$base#chapters" else base
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { site.descriptor.matchesHost(it.host) } ?: return null
        parseChapterHid(parsed.toString())?.let { hid ->
            return ResolvedLink.Gallery(SiteId.HIPMH, hid, "${HipmhSitePlugin.READER_BASE}/chapter/$hid")
        }
        val segments = parsed.pathSegments
        if (segments.size >= 2 && (segments[0] == "tag" || segments[0] == "author")) {
            val query = segments[1].trim()
            if (query.isNotBlank()) {
                return ResolvedLink.Feed(FeedRequest(siteId = SiteId.HIPMH, query = query, scope = SearchScope.ALL))
            }
        }
        val slug = extractWorkSlug(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.HIPMH,
                    section = "chapters",
                    category = slug,
                ),
            )
        }
        return ResolvedLink.Gallery(SiteId.HIPMH, slug, "${site.descriptor.baseUrl}/works/$slug")
    }
}
