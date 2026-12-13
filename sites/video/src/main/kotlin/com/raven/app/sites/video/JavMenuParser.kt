package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document

internal object JavMenuParser {
    const val HOST = "javmenu.com"
    const val BASE_URL = "https://$HOST"
    const val CDN_DOMAIN = "cdn2020.com"
    private const val CARD = ".video-list-item .card"
    private const val PLAYER = "#primary-player video#seo-main-video[data-m3u8]"
    private val emptyResultText = setOf("no results", "no results found", "no videos found", "未找到影片", "未找到视频", "沒有搜尋結果")
    private val workCode = Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+")
    private val siteId get() = SiteId.JAVMENU

    fun recognizesPage(html: String): Boolean = html.contains("id=\"seo-main-video\"") ||
        (html.contains("video-list-item") && html.contains("card-title"))

    fun feed(document: Document): List<MediaItem> {
        val cards = cards(document)
        if (cards.isNotEmpty()) return cards
        val emptyResult = document.select(".page-content p, .page-content .alert, .page-content .no-results").any {
            it.text().trim().trimEnd('.', '。').lowercase(Locale.ROOT) in emptyResultText
        }
        if (!emptyResult) {
            throw SiteException.ParseError("JavMenu 未返回可识别的视频列表", siteId)
        }
        return cards
    }

    fun detail(document: Document, link: ResolvedLink.Video): VideoDetail {
        val finalLink = videoLink(document.location())
        if (finalLink?.id != link.id) throw SiteException.ParseError("JavMenu 详情地址与所选作品不匹配", siteId)
        val player = document.selectFirst(PLAYER) ?: return metadataDetail(document, finalLink)
        val playlist = mediaUrl(player.attr("data-m3u8"), document.baseUri())
            .takeIf { value -> httpsUri(value)?.rawPath?.endsWith(".m3u8", ignoreCase = true) == true }
            ?: throw SiteException.ParseError("JavMenu 主播放器未提供有效的 HLS 清单", siteId)
        val metadata = VideoJsonLdSupport.extractJsonLdVideoMetadata(document)
        val title = metadata?.title.orEmpty()
            .ifBlank { HtmlUrlCleaner.cleanText(document.selectFirst("h1")?.text().orEmpty()) }
            .ifBlank { link.id }
        val cover = mediaUrl(player.attr("data-poster"), document.baseUri())
            .ifBlank { mediaUrl(metadata?.thumbnailUrl.orEmpty(), document.baseUri()) }
        return VideoDetail(
            item = MediaItem(
                siteId = siteId, id = link.id, url = finalLink.canonicalUrl, kind = MediaKind.VIDEO,
                title = title, coverUrl = cover, durationSeconds = metadata?.durationSeconds,
                dateLabel = metadata?.uploadDate, views = metadata?.views,
            ),
            description = metadata?.description.orEmpty(),
            streams = listOf(VideoStream("auto", "自动", playlist, isHls = true, mimeTypeHint = "application/vnd.apple.mpegurl")),
            related = cards(document).filter { it.id != link.id },
        )
    }

    fun lastPage(document: Document): Int? {
        val current = siteUri(document.location()) ?: return null
        val currentPath = sitePath(current)
        val query = VideoSiteSupport.queryParam(current, "wd")
        return document.select("ul.pagination a.page-link[href]").mapNotNull { node ->
            val uri = siteUri(node.absUrl("href")) ?: return@mapNotNull null
            if (sitePath(uri) != currentPath || VideoSiteSupport.queryParam(uri, "wd") != query) return@mapNotNull null
            VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.takeIf { it > 0 }
        }.maxOrNull()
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
        return ResolvedLink.Video(siteId, code.uppercase(Locale.ROOT), "$BASE_URL/$code")
    }

    private fun metadataDetail(document: Document, link: ResolvedLink.Video): VideoDetail {
        val title = HtmlUrlCleaner.cleanText(document.selectFirst("h1.display-5")?.text().orEmpty())
        val canonical = document.selectFirst("link[rel=canonical]")?.absUrl("href")
        val share = document.selectFirst("meta[property=og:url]")?.absUrl("content")
        if (title.isBlank() || document.selectFirst("#primary-player, video#seo-main-video") != null ||
            listOf(canonical, share).any { it == null || videoLink(it)?.id != link.id }
        ) {
            throw SiteException.ParseError("JavMenu 详情缺少可验证的作品信息", siteId)
        }
        val description = document.selectFirst("meta[property=og:description]")?.attr("content").orEmpty()
        return VideoDetail(
            item = MediaItem(siteId, link.id, link.canonicalUrl, MediaKind.VIDEO, title),
            description = HtmlUrlCleaner.cleanText(description),
            related = cards(document).filter { it.id != link.id },
        )
    }

    private fun cards(document: Document): List<MediaItem> = document.select(CARD).mapNotNull { card ->
        val link = card.select("a[href]").firstNotNullOfOrNull { node -> videoLink(node.absUrl("href")) }
            ?: return@mapNotNull null
        val title = HtmlUrlCleaner.cleanText(card.selectFirst(".card-title")?.text().orEmpty())
            .ifBlank { return@mapNotNull null }
        val cover = mediaUrl(card.selectFirst("img[src]")?.attr("src").orEmpty(), document.baseUri())
        MediaItem(siteId = siteId, id = link.id, url = link.canonicalUrl, kind = MediaKind.VIDEO, title = title, coverUrl = cover)
    }.distinctBy(MediaItem::id)

    private fun mediaUrl(raw: String, baseUrl: String): String {
        val url = VideoSiteSupport.resolveAbsolute(baseUrl, raw)
        val uri = httpsUri(url) ?: return ""
        val host = uri.host.orEmpty().lowercase(Locale.ROOT)
        if (!isSiteHost(host) && host != CDN_DOMAIN && !host.endsWith(".$CDN_DOMAIN")) return ""
        return HtmlUrlCleaner.stripFragment(url)
    }

    private fun isSiteHost(host: String): Boolean = host.equals(HOST, ignoreCase = true) || host.equals("www.$HOST", ignoreCase = true)

    private fun httpsUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }
}
