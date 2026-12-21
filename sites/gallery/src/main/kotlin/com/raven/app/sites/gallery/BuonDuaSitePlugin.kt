package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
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
        capabilities = setOf(
            SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.CHALLENGE_VERIFICATION,
            SiteCapability.SEARCH, SiteCapability.TAGS, SiteCapability.RELATED, SiteCapability.LISTING_TAGS,
        ),
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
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
        val query = request.query?.trim().orEmpty()
        if (request.scope !in descriptor.searchScopes) return null
        request.rustGalleryUrl(203, base, request.section ?: "hot") { int(LIST_SIZE) }?.let { return it }
        val url = when {
            request.scope == SearchScope.TAG -> "$base/tag/${archiveSlug(query) ?: return null}"
            query.isNotBlank() -> "$base/?search=${HtmlUrlCleaner.encodeQueryParam(query)}"
            else -> when (request.section) {
                null, "hot" -> "$base/hot"
                "latest" -> "$base/"
                else -> return null
            }
        }
        val offset = pageOffset(request.page, LIST_SIZE)
        if (offset == 0L) return url
        return url + (if ('?' in url) "&" else "?") + "start=$offset"
    }

    override fun parse(uri: URI): ResolvedLink? {
        val path = uri.rawPath.trim('/')
        if (path.isEmpty() || path == "hot" || path.startsWith("tag/")) {
            val params = GalleryUrlUtils.queryParameters(uri)
            val page = listingPage(params) ?: return null
            val query = params["search"]?.trim()
            if (query != null) {
                if (path.isNotEmpty() || query.isBlank()) return null
                return ResolvedLink.Feed(FeedRequest(descriptor.id, query = query, page = page))
            }
            if (path.startsWith("tag/")) {
                val tag = HtmlUrlCleaner.decodePathSegment(path.removePrefix("tag/"))
                gallerySlug(tag) ?: return null
                return ResolvedLink.Feed(FeedRequest(descriptor.id, scope = SearchScope.TAG, query = tag, page = page))
            }
            return ResolvedLink.Feed(FeedRequest(descriptor.id, path.ifEmpty { "latest" }, page = page))
        }
        if ('/' in path) return null
        val key = albumId.find(path)?.groupValues?.get(1) ?: return null
        return ResolvedLink.Gallery(descriptor.id, key, "$base/$path")
    }

    private fun listingPage(params: Map<String, String>): Int? {
        val start = params["start"] ?: return (params["page"] ?: "1").toIntOrNull()?.takeIf { it > 0 }
        val offset = start.toIntOrNull()?.takeIf { it >= 0 && it % LIST_SIZE == 0 } ?: return null
        return offset / LIST_SIZE + 1
    }

    private fun tags(element: Element, selector: String): List<TagRef> =
        tagLinks(element.select(selector).map { it.absUrl("href") to it.text() })

    override fun metadata(refs: List<Pair<String, String>>) = ExtractedGalleryMetadata(tags = tagLinks(refs))

    override fun metadata(doc: Document) = ExtractedGalleryMetadata(
        tags = tags(doc, ".article-tags a[href]"),
    )

    override fun isEmptySearch(doc: Document): Boolean {
        val notice = doc.selectFirst(".view-list pre, #system-message, .alert")?.text().orEmpty()
        return notice.startsWith("No item", ignoreCase = true) ||
            notice.contains("no results", ignoreCase = true) ||
            doc.text().contains("No item found", ignoreCase = true)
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
            MediaItem(
                descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, title, cover.orEmpty(), pageCount = count,
                tags = container?.let { tags(it, ".item-tags a[href]") }.orEmpty(),
            )
        }
    }

    private fun cover(card: Element): String? {
        image(card.selectFirst("img"))?.let { return it }
        val styled = card.selectFirst("[style*=url], [data-bg], [data-background]") ?: return null
        val raw = background.find(styled.attr("style"))?.groupValues?.get(1)
            ?: styled.attr("data-bg").ifBlank { styled.attr("data-background") }
        return descriptor.publicMediaUrl(card.baseUri(), raw)
    }

    override fun validateHeading(heading: String, location: String) {
        val actual = pageCount.find(heading)?.groupValues?.get(1)?.toIntOrNull()
        val uri = descriptor.pageUriOrNull(location)
        val requested = uri?.let { GalleryUrlUtils.queryParameter(it, "page")?.toIntOrNull()
            ?: GalleryUrlUtils.queryParameter(it, "start")?.toIntOrNull()?.plus(1) } ?: 1
        if (actual != null && requested != actual) {
            throw SiteException.ParseError("图集分页返回的页码不符", descriptor.id)
        }
    }

    // A complete 20-photo block and matching totals allow the reader to open large albums immediately.
    override fun indexedPages(doc: AlbumDocument, canonical: String, first: List<String>): List<GalleryPage>? {
        val heading = doc.heading.takeIf { it.isNotBlank() } ?: return null
        val sizes = RustParsers.request(216, {
            text(heading)
            int(ARTICLE_SIZE)
            int(first.size)
        }) {
            buildList {
                while (hasRemaining()) add(int().also { require(it in 1..ARTICLE_SIZE) })
            }
        } ?: articleSizes(heading, first.size)
        if (sizes.isNullOrEmpty()) return null
        val second = appendPageQuery(canonical, 2)
        if (doc.links.none { it.substringBefore('#') == second }) return null
        return PhotoPageAddress.buildPages(sizes, { appendPageQuery(canonical, it) }, mapOf(1 to first))
    }

    private fun articleSizes(heading: String, firstSize: Int): List<Int>? {
        val total = photoCount.find(heading)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val blocks = pageCount.find(heading)?.groupValues?.get(2)?.toIntOrNull() ?: return null
        if (firstSize != ARTICLE_SIZE || total !in (ARTICLE_SIZE + 1)..10_000 ||
            (total - 1) / ARTICLE_SIZE + 1 != blocks
        ) return null
        return List(blocks) { (total - it * ARTICLE_SIZE).coerceAtMost(ARTICLE_SIZE) }
    }

    override fun pageUrls(doc: AlbumDocument, canonical: String): List<String> {
        val pages = doc.links.mapNotNull { url ->
            if (album(url)?.canonicalUrl != canonical) return@mapNotNull null
            val uri = descriptor.pageUriOrNull(url) ?: return@mapNotNull null
            val page = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
            val start = GalleryUrlUtils.queryParameter(uri, "start")?.toIntOrNull()
            page ?: start?.takeIf { it in 1 until Int.MAX_VALUE }?.plus(1)
        }
        val count = pageCount.find(doc.headings)?.groupValues?.get(2)?.toIntOrNull()
        val useStart = doc.links.any { it.contains("start=", ignoreCase = true) && album(it)?.canonicalUrl == canonical }
        return checkedPages(count ?: pages.maxOrNull() ?: 1) { pageUrl(canonical, it, useStart) }
    }

    private fun pageUrl(canonical: String, page: Int, useStart: Boolean) =
        if (useStart && page > 1) "$canonical?start=${page - 1}" else appendPageQuery(canonical, page)

    override fun isPageUrl(url: String, identity: PhotoPageIdentity) =
        url == pageUrl(identity.canonicalUrl, identity.contentPage, useStart = "?start=" in url)
}
