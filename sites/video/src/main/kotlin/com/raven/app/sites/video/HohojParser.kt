package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.VideoCardFields
import java.net.URI
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal object HohojParser {
    const val HOST = "hohoj.tv"
    const val BASE_URL = "https://$HOST"
    const val IMAGE_HOST = "cdn-1.ggjav.com"
    val streamHosts = setOf("video-7.ggjav.com", "video-8.ggjav.com")

    private val numericId = Regex("[0-9]+")
    private val boundVideo = Regex("""\bvar\s+video\s*=\s*document\.getElementById\(\s*['"]my-video['"]\s*\)""")
    private val hlsLoad = Regex("""\bhls\.loadSource\(\s*videoSrc\s*\)""")
    private val hlsAttach = Regex("""\bhls\.attachMedia\(\s*video\s*\)""")
    private val emptyMarkers = listOf(
        "找不到", "沒有找到", "没有找到", "無結果", "无结果", "暫無", "暂无", "no results", "nothing found",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(115, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("video-item", ignoreCase = true) ||
            html.contains("video-list", ignoreCase = true) ||
            html.contains("main_ctg", ignoreCase = true) ||
            html.contains("hh-person", ignoreCase = true) ||
            html.contains("pagination", ignoreCase = true) ||
            html.contains("video?id=", ignoreCase = true) ||
            html.contains("changePage(", ignoreCase = true) ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun parseCards(doc: Document): List<MediaItem> = doc.select(".video-item > a[href]")
        .mapNotNull(::parseCard)
        .distinctBy { it.id }

    fun browse(html: String, location: String, frame: ByteArray? = null) = VideoBrowse.Hohoj.parse(html, location, frame, ::nativeCard)

    private fun nativeCard(card: VideoBrowseCard): MediaItem? {
        val id = videoId(resolvedSiteUri(card.links.first().href)) ?: return null
        if (card.title.isBlank()) return null
        return MediaItem(
            SiteId.HOHOJ, id, videoUrl(id), MediaKind.VIDEO, card.title, cardCover(card.images),
            durationSeconds = card.duration, extra = card.extra, rating = card.rating,
        )
    }

    private fun parseCard(anchor: Element): MediaItem? {
        val id = videoId(resolvedSiteUri(anchor.attr("href"))) ?: return null
        val title = VideoCardFields.title(anchor.selectFirst(".video-item-title")?.text())
        if (title.isBlank()) return null
        val image = anchor.selectFirst("img[data-src],img[data-original]")
        val cover = image?.let {
            cardCover(listOf(it.attr("data-src"), it.attr("data-original"), it.attr("src")))
        }.orEmpty().ifBlank {
            val fallback = anchor.selectStream("img[src]").filter { it !== image }.findFirst().orElse(null)
            coverUrl(fallback?.attr("src"))
        }
        return MediaItem(
            siteId = SiteId.HOHOJ,
            id = id,
            url = videoUrl(id),
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = cover,
            durationSeconds = anchor.listingDuration(),
            extra = anchor.videoLabels(),
            rating = VideoSiteSupport.parseRatingStars(anchor.selectFirst(".video-item-rating")?.text()),
        )
    }

    fun isEmptyListing(doc: Document): Boolean {
        if (doc.selectFirst(".video-item") != null) return false
        if (doc.selectFirst(".video-list") != null) return true
        val text = doc.text()
        return emptyMarkers.any { text.contains(it, ignoreCase = true) }
    }

    fun lastPage(doc: Document): Int? {
        val links = doc.select("ul.pagination a.page-link, nav.hh-pager a.hh-pg")
        val last = RustParsers.request(124, {
            int(links.size)
            links.forEach { link ->
                text(link.attr("onclick"))
                text(link.attr("href"))
            }
        }) { int() }
        return checkNotNull(last) { "Rust op 124 unavailable" }.takeIf { it >= 0 }
    }

    data class Category(val id: String, val name: String) {
        // Directory navigation must preserve the name the site expects alongside the numeric ID.
        val key: String get() = "$id/$name"
        fun url(model: Boolean = false): String {
            val path = if (model) "model" else "main_ctg"
            return "$BASE_URL/$path?id=$id&name=${HtmlUrlCleaner.encodeQueryParam(name)}"
        }
    }

    val categoriesParser = SitePageParser(134)
    val streamParser = SitePageParser(198)

    fun nativeCategories(html: String, frame: ByteArray? = null): List<DirectoryEntry>? = categoriesParser.decode(html, frame) {
        if (!hasRemaining()) return@decode NativeVideoResult.invalid(134)
        NativeVideoResult(categories(List(count(4)) { text() }))
    }?.value

    fun parseCategories(doc: Document): List<DirectoryEntry> =
        categories(doc.select("a[href*=/main_ctg?]").eachAttr("href"))

    private fun categories(hrefs: List<String>): List<DirectoryEntry> =
        hrefs.mapNotNull { href ->
            val category = resolvedSiteUri(href)?.let { categoryFromUri(it) } ?: return@mapNotNull null
            DirectoryEntry(
                siteId = SiteId.HOHOJ,
                id = category.key,
                title = HtmlUrlCleaner.cleanText(category.name),
                url = category.url(),
            )
        }.distinctBy { it.id.substringBefore('/') }

    fun categoryFromKey(key: String?): Category? =
        category(key?.substringBefore('/'), key?.substringAfter('/', ""))

    fun modelEntry(href: String, title: String, image: String): DirectoryEntry? {
        val uri = resolvedSiteUri(href.replace(" ", "%20")) ?: return null
        val model = categoryFromUri(uri, model = true) ?: return null
        return DirectoryEntry(
            SiteId.HOHOJ, model.id, title, model.url(model = true),
            kind = SearchScope.AUTHOR, coverUrl = coverUrl(image),
        )
    }

    fun categoryFromUri(uri: URI, model: Boolean = false): Category? {
        val path = if (model) "/model" else "/main_ctg"
        if (uri.rawPath != path) return null
        val params = VideoSiteSupport.parseQueryParams(uri)
        return category(params["id"]?.singleOrNull(), params["name"]?.singleOrNull())
    }

    private fun category(id: String?, name: String?): Category? {
        if (id == null || !numericId.matches(id) || name.isNullOrBlank()) return null
        return Category(id, name)
    }

    fun videoUrl(id: String): String = "$BASE_URL/video?id=$id"

    fun videoId(uri: URI?): String? = idAtPath(uri, "/video")

    fun playbackId(url: String, path: String): String? =
        idAtPath(webUri(url)?.takeIf { it.host.equals(HOST, ignoreCase = true) }, path)

    private fun idAtPath(uri: URI?, path: String): String? {
        if (uri == null || uri.rawPath != path) return null
        return VideoSiteSupport.parseQueryParams(uri)["id"]?.singleOrNull()?.takeIf(numericId::matches)
    }

    fun nativeStream(page: VideoHtmlPage): VideoStream? = streamParser.decode(page.html, page.frame) {
        val declared = videoSources()
        val scripts = buildList<String> { while (hasRemaining()) add(text()) }
        declared.firstNotNullOfOrNull { toHls(it.url, it.declaredType) }
            ?: scripts.firstNotNullOfOrNull { toHls(JsExtractor.unescapeJsString(it), null) }
    }

    fun parseStream(doc: Document): VideoStream? {
        val player = doc.select("video#my-video").singleOrNull() ?: return null
        return player.declaredVideoSources().firstNotNullOfOrNull { toHls(it.url, it.declaredType) }
            ?: doc.select("script:not([src])").firstNotNullOfOrNull { node ->
                val code = node.data()
                if (!boundVideo.containsMatchIn(code) || !hlsLoad.containsMatchIn(code) ||
                    !hlsAttach.containsMatchIn(code)
                ) return@firstNotNullOfOrNull null
                JsExtractor.extractJsStringVar(code, "videoSrc")?.let { toHls(it, null) }
            }
    }

    private fun toHls(raw: String?, declaredType: String?): VideoStream? {
        val url = VideoSiteSupport.resolveAbsolute(BASE_URL, raw)
        val uri = webUri(url) ?: return null
        if (streamHosts.none { uri.host.equals(it, ignoreCase = true) }) return null
        return nativeVideoStream(HtmlUrlCleaner.stripFragment(url), declaredType.orEmpty())?.takeIf { it.isHls }
    }

    fun nativeFields(page: VideoHtmlPage): PublicVideoDetail? = VideoBrowse.Hohoj.detail(page, ::nativeCard)

    fun nativeDetail(page: VideoHtmlPage, id: String, stream: VideoStream): VideoDetail? =
        nativeFields(page)?.let { nativeDetail(it, id, stream) }

    fun nativeDetail(fields: PublicVideoDetail, id: String, stream: VideoStream): VideoDetail {
        val meta = fields.schema
        val title = fields.title.ifBlank { meta?.title.orEmpty() }.ifBlank { fields.fallback }
        val cover = coverUrl(fields.covers.firstOrNull()).ifBlank { coverUrl(meta?.thumbnailUrl) }
        val tags = fields.tags.map { TagRef(slug = it) }
        return detail(
            id, stream, meta, title, cover, fields.description.ifBlank { meta?.description.orEmpty() },
            tags, fields.related,
        )
    }

    fun parseDetail(doc: Document, id: String, stream: VideoStream): VideoDetail {
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
            .ifBlank { jsonLd?.title.orEmpty() }
            .ifBlank { HtmlUrlCleaner.cleanText(doc.selectFirst("h1.hh-watch__title")?.text().orEmpty()) }
            .ifBlank { HtmlUrlCleaner.cleanText(doc.title()) }
        val cover = coverUrl(doc.selectFirst("meta[property=og:image]")?.attr("content"))
            .ifBlank { coverUrl(jsonLd?.thumbnailUrl) }
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }
        val tags = doc.select("meta[property=video:tag][content]").mapNotNull { meta ->
            val label = HtmlUrlCleaner.cleanText(meta.attr("content"))
            label.takeIf { it.isNotEmpty() }?.let { TagRef(slug = it) }
        }.distinctBy { it.slug }
        return detail(id, stream, jsonLd, title, cover, description, tags, parseCards(doc))
    }

    private fun detail(
        id: String, stream: VideoStream, jsonLd: VideoJsonLdSupport.JsonLdVideoMetadata?,
        title: String, cover: String, description: String, tags: List<TagRef>, related: List<MediaItem>,
    ): VideoDetail {
        return VideoDetail(
            item = MediaItem(
                siteId = SiteId.HOHOJ,
                id = id,
                url = videoUrl(id),
                kind = MediaKind.VIDEO,
                title = title.ifBlank { "作品 $id" },
                coverUrl = cover,
                durationSeconds = jsonLd?.durationSeconds,
                views = jsonLd?.views,
                dateLabel = jsonLd?.uploadDate,
                tags = tags,
            ),
            description = description,
            streams = listOf(stream),
            tags = tags,
            related = related.filter { it.id != id },
        )
    }

    fun siteUri(url: String): URI? = webUri(url, allowHttp = true)?.takeIf {
        it.host.equals(HOST, ignoreCase = true) || it.host.equals("www.$HOST", ignoreCase = true)
    }

    private fun resolvedSiteUri(raw: String): URI? = siteUri(VideoSiteSupport.resolveAbsolute(BASE_URL, raw))

    private fun cardCover(candidates: List<String>): String =
        candidates.firstNotNullOfOrNull { coverUrl(it).ifBlank { null } }.orEmpty()

    private fun coverUrl(raw: String?): String {
        val url = VideoSiteSupport.resolveAbsolute(BASE_URL, raw)
        val host = webUri(url)?.host ?: return ""
        return url.takeIf { host.equals(IMAGE_HOST, ignoreCase = true) || host.equals(HOST, ignoreCase = true) }.orEmpty()
    }

    private fun webUri(url: String, allowHttp: Boolean = false): URI? {
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        if (uri.host == null || uri.rawUserInfo != null) return null
        val defaultPort = when {
            uri.scheme.equals("https", ignoreCase = true) -> 443
            allowHttp && uri.scheme.equals("http", ignoreCase = true) -> 80
            else -> return null
        }
        return uri.takeIf { it.port == -1 || it.port == defaultPort }
    }
}
