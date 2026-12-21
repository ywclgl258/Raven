package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import org.jsoup.nodes.Document

/**
 * Pure HTML/DOM/JSON parsers for Pornhub (`www.pornhub.com`) feeds, details, streams, and comments.
 * Card, stream, and detail parsing live in [PornhubCardParsers], [PornhubStreamParsers], and
 * [PornhubDetailParsers]; this object preserves the stable call surface used by the plugin and tests.
 */
internal object PornhubParser {
    private val pageParamRegex = Regex("[?&]page=(\\d+)")
    private val emptyMarkers = listOf(
        "no results", "didn't match any", "no videos found", "nothing found",
        "沒有找到", "没有找到", "找不到", "無結果", "无结果", "暫無", "暂无", "未找到",
        "沒有符合", "没有符合",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(122, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("pcVideoListItem", ignoreCase = true) ||
            html.contains("data-video-vkey", ignoreCase = true) ||
            html.contains("videoblock", ignoreCase = true) ||
            html.contains("viewkey=", ignoreCase = true) ||
            html.contains("videoSearchResult", ignoreCase = true) ||
            html.contains("noVideos", ignoreCase = true) ||
            html.contains("No results", ignoreCase = true) ||
            html.contains("didn't match any", ignoreCase = true) ||
            html.contains("/categories/", ignoreCase = true) ||
            html.contains("/channels/", ignoreCase = true) ||
            html.contains("/pornstar/", ignoreCase = true) ||
            html.contains("category-wrapper", ignoreCase = true) ||
            html.contains("channelCard", ignoreCase = true) ||
            html.contains("performerCard", ignoreCase = true)
    }

    fun parseCards(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): List<MediaItem> =
        PornhubCardParsers.parseCards(doc, baseUrl)

    fun extractStreams(doc: Document): List<VideoStream> =
        PornhubStreamParsers.extractStreams(doc)

    fun isGetMediaEndpoint(url: String): Boolean =
        PornhubStreamParsers.isGetMediaEndpoint(url)

    fun parseGetMediaJson(jsonText: String): List<VideoStream> =
        PornhubStreamParsers.parseGetMediaJson(jsonText)

    fun extractSeekPreviewVttUrl(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): String? =
        PornhubStreamParsers.extractSeekPreviewVttUrl(doc, baseUrl)

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String? = extractSeekPreviewVttUrl(doc, baseUrl),
    ): VideoDetail = PornhubDetailParsers.parseDetail(doc, canonicalUrl, baseUrl, streams, seekPreviewVttUrl)

    fun totalPages(doc: Document, currentPage: Int): Int {
        val maxFound = doc.select("a[href*=page=], li.page_number a[href]").mapNotNull { a ->
            a.text().trim().toIntOrNull()
                ?: pageParamRegex.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: currentPage
        return maxFound.coerceAtLeast(currentPage)
    }

    fun looksEmpty(doc: Document): Boolean {
        val text = doc.text()
        return emptyMarkers.any { text.contains(it, ignoreCase = true) } ||
            doc.select(".noVideos, .no-videos, .no-results, .noResults").isNotEmpty()
    }
}
