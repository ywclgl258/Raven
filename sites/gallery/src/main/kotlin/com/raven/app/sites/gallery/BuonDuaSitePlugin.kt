package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.pageOffset
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import java.net.URI
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class BuonDuaSitePlugin(http: HttpClientAdapter) : SitePlugin by PagedAlbumSite(http, BuonDuaRoutes)

private object BuonDuaRoutes : AlbumRoutes(
    SiteDescriptor(
        id = SiteId.BUONDUA, displayName = "BuonDua", primaryKind = MediaKind.PHOTO, defaultHost = "buondua.com",
        capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.CHALLENGE_VERIFICATION),
        sections = listOf(SiteSectionSpec("hot", "热门写真"), SiteSectionSpec("latest", "最新写真")),
        networkProfile = SiteNetworkProfile(
            referer = "https://buondua.com/", mediaReferer = "https://buondua.com/",
            mediaDomains = setOf("buondua.com"), useBrowserChallengeHtml = true,
        ),
    ),
    "img[alt*=' photo '], .article-fulltext img, .article-content img, [itemprop=articleBody] img",
) {
    private const val LIST_SIZE = 20
    private const val ARTICLE_SIZE = 20
    private val base = descriptor.baseUrl
    private val albumId = Regex("""-(\d+)$""")
    private val photoCount = Regex("""\((\d+)\s+photos?""", RegexOption.IGNORE_CASE)
    private val pageCount = Regex("""\bPage\s+(\d+)\s*/\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val background = Regex("""url\(\s*['"]?([^'")]+)""", RegexOption.IGNORE_CASE)

    override fun feedUrl(request: FeedRequest): String? {
        val path = when (request.section) {
            null, "hot" -> "hot"
            "latest" -> ""
            else -> return null
        }
        val url = "$base/$path"
        val offset = pageOffset(request.page, LIST_SIZE)
        return if (offset == 0L) url else "$url?start=$offset"
    }

    override fun parse(uri: URI): ResolvedLink? {
        val path = uri.rawPath.trim('/')
        if (path.isEmpty() || path == "hot") {
            val start = GalleryUrlUtils.queryParameter(uri, "start")
            val page = if (start != null) {
                val offset = start.toIntOrNull()?.takeIf { it >= 0 && it % LIST_SIZE == 0 } ?: return null
                offset / LIST_SIZE + 1
            } else GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            return ResolvedLink.Feed(FeedRequest(descriptor.id, path.ifEmpty { "latest" }, page = page))
        }
        if ('/' in path) return null
        val key = albumId.find(path)?.groupValues?.get(1) ?: return null
        return ResolvedLink.Gallery(descriptor.id, key, "$base/$path")
    }

    override fun items(doc: Document): List<MediaItem> {
        val links = doc.select("a[href]").groupBy { it.absUrl("href") }
        val headings = doc.select(".items-row h2 a[href]").ifEmpty { doc.select("h2 a[href], h3 a[href]") }
        return headings.mapNotNull { link ->
            val url = link.absUrl("href")
            val work = album(url) ?: return@mapNotNull null
            val title = link.text().ifBlank { link.attr("title") }.ifBlank { return@mapNotNull null }
            val container = link.closest(".items-row, article, .item, .post, .blog-item, .thumbnail") ?: link.parent()?.parent()
            val cover = (links[url].orEmpty() + listOfNotNull(container)).firstNotNullOfOrNull(::cover)
            val count = photoCount.find(title)?.groupValues?.get(1)?.toIntOrNull()
            MediaItem(descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, title, cover.orEmpty(), pageCount = count)
        }
    }

    private fun cover(card: Element): String? {
        image(card.selectFirst("img"))?.let { return it }
        val styled = card.selectFirst("[style*=url], [data-bg], [data-background]") ?: return null
        val raw = background.find(styled.attr("style"))?.groupValues?.get(1)
            ?: styled.attr("data-bg").ifBlank { styled.attr("data-background") }
        return descriptor.publicMediaUrl(card.baseUri(), raw)
    }

    override fun images(doc: Document): List<String> {
        val actual = pageCount.find(doc.selectFirst("h1")?.text().orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        val uri = descriptor.pageUriOrNull(doc.location())
        val requested = uri?.let { GalleryUrlUtils.queryParameter(it, "page")?.toIntOrNull()
            ?: GalleryUrlUtils.queryParameter(it, "start")?.toIntOrNull()?.plus(1) } ?: 1
        if (actual != null && requested != actual) {
            throw SiteException.ParseError("图集分页返回的页码不符", descriptor.id)
        }
        return super.images(doc)
    }

    // A complete 20-photo block and matching totals allow the reader to open large albums immediately.
    override fun indexedPages(doc: Document, canonical: String, first: List<String>): List<GalleryPage>? {
        val heading = doc.selectFirst("h1")?.text() ?: return null
        val total = photoCount.find(heading)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val blocks = pageCount.find(heading)?.groupValues?.get(2)?.toIntOrNull() ?: return null
        if (first.size != ARTICLE_SIZE || total !in (ARTICLE_SIZE + 1)..10_000 ||
            (total - 1) / ARTICLE_SIZE + 1 != blocks
        ) return null
        val second = appendPageQuery(canonical, 2)
        if (doc.select("a[href]").none { it.absUrl("href").substringBefore('#') == second }) return null
        val sizes = List(blocks) { (total - it * ARTICLE_SIZE).coerceAtMost(ARTICLE_SIZE) }
        return PhotoPageAddress.buildPages(sizes, { appendPageQuery(canonical, it) }, mapOf(1 to first))
    }

    override fun pageUrls(doc: Document, canonical: String): List<String> {
        val pages = doc.select("a[href]").eachAttr("abs:href").mapNotNull { url ->
            if (album(url)?.canonicalUrl != canonical) return@mapNotNull null
            val uri = descriptor.pageUriOrNull(url) ?: return@mapNotNull null
            val page = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
            val start = GalleryUrlUtils.queryParameter(uri, "start")?.toIntOrNull()
            page ?: start?.takeIf { it in 1 until Int.MAX_VALUE }?.plus(1)
        }
        val count = pageCount.find(doc.select("h1, h2, title").text())?.groupValues?.get(2)?.toIntOrNull()
        val useStart = doc.select("a[href*='start=']").any { album(it.absUrl("href"))?.canonicalUrl == canonical }
        return checkedPages(count ?: pages.maxOrNull() ?: 1) { pageUrl(canonical, it, useStart) }
    }

    private fun pageUrl(canonical: String, page: Int, useStart: Boolean) =
        if (useStart && page > 1) "$canonical?start=${page - 1}" else appendPageQuery(canonical, page)

    override fun isPageUrl(url: String, identity: PhotoPageIdentity) =
        url == pageUrl(identity.canonicalUrl, identity.contentPage, useStart = "?start=" in url)
}
