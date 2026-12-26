package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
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
        val parsed = ComicUrl.parseStrictHttps(url)?.takeIf { site.descriptor.matchesHost(it.host) } ?: return null
        parseChapterHid(parsed.toString())?.let { hid ->
            return "${HipmhSitePlugin.READER_BASE}/chapter/$hid"
        }
        val feed = (resolve(url) as? ResolvedLink.Feed)?.request
        if (feed != null && feed.section != "chapters") return site.archiveUrl(feed)
        val slug = extractWorkSlug(parsed.toString()) ?: return null
        val base = "${site.descriptor.baseUrl}/works/$slug"
        return if (parsed.fragment.equals("chapters", ignoreCase = true)) "$base#chapters" else base
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parseStrictHttps(url)?.takeIf { site.descriptor.matchesHost(it.host) } ?: return null
        parseChapterHid(parsed.toString())?.let { hid ->
            return ResolvedLink.Gallery(SiteId.HIPMH, hid, "${HipmhSitePlugin.READER_BASE}/chapter/$hid")
        }
        val path = parsed.pathSegments
        if (path == listOf("random")) return ResolvedLink.Feed(FeedRequest(site.id, section = "random"))
        val state = path.lastOrNull()?.takeIf { it == "ongoing" || it == "completed" }
        if (state != null && (path.size == 1 || path == listOf("status", state))) {
            return ResolvedLink.Feed(FeedRequest(site.id, section = state))
        }
        if (path.size == 2 && path.first() in hipArchives) {
            val slug = path.last().takeIf(::validHipSlug) ?: return null
            val page = (parsed.queryParameter("page") ?: "1").toIntOrNull()?.takeIf { it > 0 } ?: return null
            return ResolvedLink.Feed(FeedRequest(site.id, section = path.first(), query = slug, page = page))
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

internal val hipArchives = setOf("author", "genre", "tag")

/**
 * Archive slugs are path segments: control chars, separators and URL delimiters stay forbidden
 * (`.` 例外允许 `Dr.Stone` / `A.B` 这类带点标题)，但纯 `.` / `..` 仍是相对路径遍历。
 */
internal fun validHipSlug(raw: String) =
    raw.length in 1..160 && raw.none { it.isISOControl() || it in "/\\?#%" } && raw != "." && raw != ".."

internal fun HipmhSitePlugin.archiveUrl(request: FeedRequest): String? {
    val section = request.section ?: return null
    if (section == "random") return "${descriptor.baseUrl}/random"
    if (section == "completed" || section == "ongoing") return "${descriptor.baseUrl}/status/$section"
    if (section !in hipArchives) return null
    val slug = request.query?.takeIf(::validHipSlug) ?: return null
    val url = "${descriptor.baseUrl}/$section/${HtmlUrlCleaner.encodePathSegment(slug)}"
    return if (section == "author" && request.page > 1) "$url?page=${request.page}" else url
}
