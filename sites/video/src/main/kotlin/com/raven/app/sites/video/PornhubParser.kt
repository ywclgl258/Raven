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
        if (doc.select("li.pcVideoListItem, div.pcVideoListItem, li[data-video-vkey], div[data-video-vkey], li.videoblock").isNotEmpty()) {
            return false
        }
        val text = doc.text()
        return text.contains("No results", ignoreCase = true) ||
            text.contains("didn't match any", ignoreCase = true) ||
            text.contains("No videos found", ignoreCase = true)
    }
}
