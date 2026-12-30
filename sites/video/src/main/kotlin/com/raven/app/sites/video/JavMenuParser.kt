package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePageParser
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document

internal object JavMenuParser {
    const val HOST = "javmenu.com"
    const val BASE_URL = "https://$HOST"
    const val LEGACY_CDN_DOMAIN = "cdn2020.com"
    val playerHosts = setOf("2608.xbv2608.com", "v.xbcdn12.com", "picc.sex8sex855.com", "pic7.sex8sex866.com", "hsm3.hwzcfz.com")
    val coverHosts = setOf(
        "c0.jdbstatic.com", "pp2.xbp261111.top", "666.9989641.xyz", "pic.sex8sex844.com", "fmtu.sl2025p.com",
        "pp2.xbp261216.top", "kumjnmajn.com", "98jpg1.vip", "img.omutf.com",
    )
    private const val CARD = ".video-list-item .card"
    private const val PLAYER = "#primary-player video#seo-main-video"
    private val emptyResultMarkers = listOf(
        "没有找到", "沒有找到", "找不到", "无结果", "無結果", "暂无", "暫無",
        "no results", "nothing found", "not found",
    )
    val archiveKey = Regex("[A-Za-z0-9_-]{1,80}")
    private val workCode = Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+")
    private val siteId get() = SiteId.JAVMENU

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(116, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("id=\"seo-main-video\"") ||
            (html.contains("video-list-item") && (html.contains("card-title") || html.contains("rank-img-wrapper"))) ||
            html.contains("series-card-text") ||
            html.contains("page-content") ||
            html.contains("name=\"wd\"") ||
            html.contains("search?wd=") ||
            html.contains("display-5") ||
            html.contains("og:url")
    }

    val directoryParser = SitePageParser(135)

    fun nativeDirectory(page: VideoHtmlPage, prefix: String): List<DirectoryEntry>? =
        directoryParser.decode(page.html, page.frame) {
            buildList<DirectoryEntry> {
                while (hasRemaining()) {
                    val url = VideoSiteSupport.resolveAbsolute(page.baseUrl, text())
                    val title = text()
                    val cover = coverUrl(page.baseUrl, text(), text())
                    directoryEntry(url, prefix, title, cover)?.let { add(it) }
                }
            }.distinctBy { it.id }
        }

    fun directory(doc: Document, prefix: String): List<DirectoryEntry> =
        doc.select(".page-content .card").mapNotNull { card ->
            val link = card.selectFirst("a[href]") ?: return@mapNotNull null
            val image = card.selectFirst("img")
            directoryEntry(
                link.absUrl("href"), prefix, card.selectFirst("h4, .series-card-text")?.text().orEmpty().trim(),
                coverUrl(doc.baseUri(), image?.attr("data-src"), image?.attr("src")),
            )
        }.distinctBy { it.id }

    private fun directoryEntry(url: String, prefix: String, title: String, cover: String): DirectoryEntry? {
        val path = siteUri(url)?.let(::sitePath) ?: return null
        if (!path.startsWith(prefix) || title.isBlank()) return null
        val key = path.removePrefix(prefix).takeIf(archiveKey::matches) ?: return null
        return DirectoryEntry(
            siteId, key, title, "$BASE_URL$path",
            kind = if (prefix == "/actor/") SearchScope.AUTHOR else SearchScope.TAG,
            coverUrl = cover,
        )
    }

    fun feed(document: Document): List<MediaItem> {
        val cards = cards(document)
        if (cards.isNotEmpty()) return cards
        val emptyResult = document.select(
            ".page-content p, .page-content .alert, .page-content .no-results, .page-content h1, .page-content h2, .page-content h3",
        ).any { node ->
            val text = node.text().trim().lowercase(Locale.ROOT)
            emptyResultMarkers.any { text.contains(it) }
        }
        if (!emptyResult) {
            throw SiteException.ParseError("JavMenu 未返回可识别的视频列表", siteId)
        }
        return cards
    }

    fun nativeFields(page: VideoHtmlPage): PublicVideoDetail? =
        VideoBrowse.JavMenu.detail(page.withResolvedBase()) { nativeCard(it, page.baseUrl) }

    fun legacyFields(document: Document): PublicVideoDetail {
        val player = document.selectFirst(PLAYER)
        if (player == null && document.selectFirst("#primary-player, video#seo-main-video") != null) {
            throw SiteException.ParseError("JavMenu 详情缺少可验证的作品信息", siteId)
        }
        return PublicVideoDetail(
            schema = VideoJsonLdSupport.extractJsonLdVideoMetadata(document),
            title = HtmlUrlCleaner.cleanText(document.selectFirst("h1")?.text().orEmpty()),
            fallback = HtmlUrlCleaner.cleanText(document.selectFirst("h1.display-5")?.text().orEmpty()),
            description = document.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
            covers = covers(document), tags = emptyList(), related = cards(document),
            menu = MenuPlayerFields(
                streamHint = player?.attr("data-m3u8"),
                posters = listOf(player?.attr("data-poster").orEmpty(), player?.attr("poster").orEmpty()),
                sources = player?.declaredVideoSources()?.toList().orEmpty(),
                identity = listOf(
                    document.selectFirst("link[rel=canonical]")?.absUrl("href").orEmpty(),
                    document.selectFirst("meta[property=og:url]")?.absUrl("content").orEmpty(),
                ),
                codes = document.select(".code a[href]").map { it.absUrl("href") to it.text() },
            ),
        )
    }

    fun detail(location: String, link: ResolvedLink.Video, fields: PublicVideoDetail, baseUrl: String = location): VideoDetail {
        val finalLink = videoLink(location)
        if (finalLink?.id != link.id) throw SiteException.ParseError("JavMenu 详情地址与所选作品不匹配", siteId)
        val player = requireNotNull(fields.menu)
        val metadata = fields.schema
        val cover = coverUrl(baseUrl, *player.posters.toTypedArray(), metadata?.thumbnailUrl, *fields.covers.toTypedArray())
        val related = fields.related.filter { it.id != link.id }
        if (player.streamHint == null) {
            if (fields.fallback.isBlank() || player.identity.size != 2 ||
                player.identity.any { it.isBlank() || videoLink(VideoSiteSupport.resolveAbsolute(baseUrl, it))?.id != link.id }
            ) {
                throw SiteException.ParseError("JavMenu 详情缺少可验证的作品信息", siteId)
            }
            return VideoDetail(
                item = MediaItem(siteId, link.id, finalLink.canonicalUrl, MediaKind.VIDEO, fields.fallback, cover),
                description = HtmlUrlCleaner.cleanText(fields.description), related = related,
            )
        }
        val hinted = mediaUrl(player.streamHint, baseUrl).takeIf { it.isNotBlank() }
        val stream = hinted?.let { nativeVideoStream(it, HLS_VIDEO_MIME) }?.takeIf { it.isHls }
            ?: player.sources.firstNotNullOfOrNull { source ->
                val url = mediaUrl(source.url, baseUrl).takeIf { it.isNotBlank() }
                    ?: return@firstNotNullOfOrNull null
                nativeVideoStream(url, source.declaredType)
            }
            ?: throw SiteException.ParseError("JavMenu 主播放器未提供可识别的视频流", siteId)
        return VideoDetail(
            item = MediaItem(
                siteId = siteId, id = link.id, url = finalLink.canonicalUrl, kind = MediaKind.VIDEO,
                title = metadata?.title.orEmpty().ifBlank { fields.title }.ifBlank { link.id },
                coverUrl = cover, durationSeconds = metadata?.durationSeconds,
                dateLabel = metadata?.uploadDate, views = metadata?.views,
            ),
            description = metadata?.description.orEmpty(),
            streams = listOf(stream), related = related,
        )
    }

    fun lastPage(document: Document): Int? =
        lastPage(document.location(), document.select("ul.pagination a.page-link[href]").eachAttr("abs:href"))

    fun lastPage(location: String, links: List<String>): Int? {
        val current = siteUri(location) ?: return null
        val currentPath = sitePath(current)
        val query = VideoSiteSupport.queryParam(current, "wd")
        val pages = links.mapNotNull(::siteUri)
        val last = RustParsers.request(132, {
            text(currentPath)
            strings(listOfNotNull(query))
            int(pages.size)
            pages.forEach { page ->
                text(sitePath(page))
                strings(listOfNotNull(VideoSiteSupport.queryParam(page, "wd")))
                text(VideoSiteSupport.queryParam(page, "page")?.toIntOrNull()?.toString().orEmpty())
            }
        }) { int() }
        return checkNotNull(last) { "Rust op 132 unavailable" }.takeIf { it > 0 }
    }

    fun siteUri(url: String): URI? = httpsUri(url)?.takeIf { uri -> isSiteHost(uri.host.orEmpty()) }

    fun sitePath(uri: URI): String = uri.rawPath.orEmpty().trimEnd('/').let { path ->
        when {
            path == "/zh" -> ""
            path.startsWith("/zh/") -> path.removePrefix("/zh")
            else -> path
        }
    }

    fun videoLink(url: String): ResolvedLink.Video? {
        val uri = siteUri(url) ?: return null
        val code = HtmlUrlCleaner.decodePathSegments(sitePath(uri)).singleOrNull()?.takeIf(workCode::matches) ?: return null
        if (code == "ai-short-dramas") return null
        return ResolvedLink.Video(siteId, code.uppercase(Locale.ROOT), "$BASE_URL/$code")
    }

    fun browse(page: VideoHtmlPage): VideoBrowsePage? =
        VideoBrowse.JavMenu.parse(page.html, page.baseUrl, page.frame) { nativeCard(it, page.baseUrl) }

    private fun nativeCard(card: VideoBrowseCard, location: String): MediaItem? {
        val work = card.links.firstNotNullOfOrNull { videoLink(it.href) } ?: return null
        if (card.title.isBlank()) return null
        val cover = card.images.firstNotNullOfOrNull {
            mediaUrl(it, location, isCover = true).takeIf(String::isNotBlank)
        }.orEmpty()
        return MediaItem(
            siteId, work.id, work.canonicalUrl, MediaKind.VIDEO, card.title, cover,
            durationSeconds = card.duration, extra = card.extra,
            dateLabel = card.dates.firstOrNull()?.takeIf(String::isNotBlank),
        )
    }

    private fun cards(document: Document): List<MediaItem> = document.select(CARD).mapNotNull { card ->
        val link = card.select("a[href]").firstNotNullOfOrNull { node -> videoLink(node.absUrl("href")) }
            ?: return@mapNotNull null
        val title = HtmlUrlCleaner.cleanText(card.selectFirst(".card-title")?.text().orEmpty())
            .ifBlank { return@mapNotNull null }
        val image = card.selectFirst("img.card-img-top") ?: card.selectFirst("img[data-src], img[data-original]")
            ?: card.selectFirst("img[src]")
        val cover = coverUrl(document.baseUri(), image?.attr("data-src"), image?.attr("data-original"), image?.attr("src"))
        MediaItem(
            siteId = siteId, id = link.id, url = link.canonicalUrl, kind = MediaKind.VIDEO, title = title,
            coverUrl = cover, durationSeconds = card.listingDuration(), extra = card.videoLabels(),
            dateLabel = card.selectFirst(".video-card__meta time")?.text()?.trim()?.takeIf(String::isNotBlank),
        )
    }.distinctBy(MediaItem::id)

    fun covers(document: Document): List<String> = listOf(
        document.selectFirst("meta[property=og:image]")?.attr("content").orEmpty(),
        document.selectFirst("meta[name=twitter:image]")?.attr("content").orEmpty(),
    )

    fun coverUrl(baseUrl: String, vararg candidates: String?): String =
        candidates.firstNotNullOfOrNull { raw ->
            mediaUrl(raw, baseUrl, isCover = true).takeIf(String::isNotBlank)
        }.orEmpty()

    private fun mediaUrl(raw: String?, baseUrl: String, isCover: Boolean = false): String {
        val url = VideoSiteSupport.resolveAbsolute(baseUrl, raw)
        val uri = httpsUri(url) ?: return ""
        val host = uri.host.orEmpty().lowercase(Locale.ROOT)
        if (isCover && uri.path.orEmpty().startsWith("/theme/javmenu/")) return ""
        val allowed = isSiteHost(host) || host in playerHosts ||
            host == LEGACY_CDN_DOMAIN || host.endsWith(".$LEGACY_CDN_DOMAIN")
        if (!allowed && !(isCover && host in coverHosts)) return ""
        return HtmlUrlCleaner.stripFragment(url)
    }

    private fun isSiteHost(host: String): Boolean = host.equals(HOST, ignoreCase = true) || host.equals("www.$HOST", ignoreCase = true)

    private fun httpsUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }
}
