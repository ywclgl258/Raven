package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/**
 * E-Hentai/ExHentai URL recognition and canonicalization shared by both host plugins.
 * Pure host/URL logic extracted from [EhSharedEngine].
 */
internal class EhLinkResolver(
    private val descriptor: SiteDescriptor,
    private val siteId: SiteId,
) : LinkResolver {

    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        val normalized = ComicUrl.parseStrictHttps("https://${descriptor.defaultHost}${parsed.encodedPath}")
            ?.withQuery(parsed.queryParams)
            ?: return null
        EhSharedEngine.GALLERY_PATH_REGEX.matchEntire(normalized.encodedPath)?.let { m ->
            return "https://${descriptor.defaultHost}/g/${m.groupValues[1]}/${m.groupValues[2]}/"
        }
        EhSharedEngine.IMAGE_PATH_REGEX.matchEntire(normalized.encodedPath)?.let { m ->
            return "https://${descriptor.defaultHost}/s/${m.groupValues[1]}/${m.groupValues[2]}-${m.groupValues[3]}"
        }
        return normalized.withFragment(null).toString()
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
        EhSharedEngine.GALLERY_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            val gid = m.groupValues[1]
            val token = m.groupValues[2]
            return ResolvedLink.Gallery(
                siteId = siteId,
                id = gid,
                canonicalUrl = "https://${descriptor.defaultHost}/g/$gid/$token/",
            )
        }
        EhSharedEngine.IMAGE_PATH_REGEX.matchEntire(parsed.encodedPath)?.let { m ->
            val key = m.groupValues[1]
            val gid = m.groupValues[2]
            val page = m.groupValues[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return ResolvedLink.Gallery(
                siteId = siteId,
                id = gid,
                canonicalUrl = "https://${descriptor.defaultHost}/s/$key/$gid-$page",
                pageIndex = page,
            )
        }
        val segments = parsed.pathSegments
        if (segments.firstOrNull() == "tag" && segments.size >= 2) {
            val tag = segments.drop(1).joinToString("/").replace('+', ' ')
            if (tag.isNotBlank()) {
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = siteId,
                        query = tag,
                        scope = SearchScope.TAG,
                    ),
                )
            }
        }
        if (segments.firstOrNull() == "uploader" && segments.size >= 2) {
            val uploader = segments.drop(1).joinToString("/").replace('+', ' ').trim()
            if (uploader.isNotBlank()) {
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = siteId,
                        query = uploader,
                        scope = SearchScope.AUTHOR,
                    ),
                )
            }
        }
        if (parsed.encodedPath == "/popular" || parsed.encodedPath == "/popular/") {
            return ResolvedLink.Feed(
                FeedRequest(siteId = siteId, section = "popular", sort = FeedSort.POPULAR),
            )
        }
        if (parsed.encodedPath == "/toplist.php") {
            return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "toplist"))
        }
        if (parsed.encodedPath == "/watched" || parsed.encodedPath == "/watched/") {
            return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "watched"))
        }
        if (parsed.encodedPath == "/mytags" || parsed.encodedPath == "/mytags/") {
            return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "mytags"))
        }
        parsed.queryParameter("f_search")?.takeIf { it.isNotBlank() }?.let { query ->
            val uploaderMatch = UPLOADER_QUERY_REGEX.matchEntire(query.trim())
            return if (uploaderMatch != null) {
                ResolvedLink.Feed(
                    FeedRequest(
                        siteId = siteId,
                        query = uploaderMatch.groupValues[1],
                        scope = SearchScope.AUTHOR,
                    ),
                )
            } else {
                ResolvedLink.Feed(
                    FeedRequest(siteId = siteId, query = query, scope = SearchScope.ALL),
                )
            }
        }
        parsed.queryParameter("f_cats")?.toIntOrNull()?.let { mask ->
            val catId = (EhSharedEngine.ALL_CATEGORIES_MASK xor mask).toString()
            if (catId in EhSharedEngine.CATEGORIES) {
                return ResolvedLink.Feed(
                    FeedRequest(siteId = siteId, section = catId, category = catId),
                )
            }
        }
        return null
    }

    private companion object {
        private val UPLOADER_QUERY_REGEX = Regex("""^uploader:"(.+)"$""", RegexOption.IGNORE_CASE)
    }
}
