package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.VideoCardFields
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * MissAV card/feed DOM parsing.
 */
internal object MissavParser {
    private val pageParamRegex = Regex("[?&]page=(\\d+)")
    private val emptyMarkers = listOf("沒有找到", "没有找到", "找不到", "暫無", "暂无", "No results")

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(120, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("thumbnail group", ignoreCase = true) ||
            html.contains("missav_media-thumbnail", ignoreCase = true) ||
            html.contains("window.searchQuery", ignoreCase = true) ||
            MissavRecombeeSearch.isRecombeeSearchPage(html) ||
            html.contains("/genres/", ignoreCase = true) ||
            html.contains("<h1", ignoreCase = true) ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun parseCards(
        doc: Document,
        assetOrigin: String = MissavSitePlugin.BASE_URL,
        mirrors: List<String> = emptyList(),
    ): List<MediaItem> =
        doc.select("div.thumbnail.group, div.missav_media-thumbnail.missav_media-group")
            .mapNotNull { parseCard(it, assetOrigin, mirrors) }
            .distinctBy { it.id }

    private fun parseCard(card: Element, assetOrigin: String, mirrors: List<String>): MediaItem? {
        val link = card.selectFirst("a[href]") ?: return null
        val canonical = MissavRoutes.canonicalVideoUrl(link.attr("href"), mirrors = mirrors) ?: return null
        val id = canonical.substringAfterLast('/')
        if (id.isBlank()) return null
        val title = VideoCardFields.title(
            card.selectFirst("div.truncate a, div.missav_media-truncate a")?.text(),
            card.selectFirst("img[alt]")?.attr("alt"),
        )
        if (title.isBlank()) return null
        val img = card.selectFirst("img")
        val thumbRaw = VideoCardFields.thumbnail(listOf(img?.attr("data-src"), img?.attr("src")))
        val previewRaw = card.selectFirst("video[data-src]")?.attr("data-src")
        val duration = card.select("span.absolute, span.missav_media-absolute")
            .firstNotNullOfOrNull { VideoSiteSupport.parseDurationSeconds(it.text()) }
        val badge = card.select(
            "a.bg-blue-800, span.bg-blue-800, a.bg-red-800, span.bg-red-800, " +
                ".missav_media-bg-blue-800, .missav_media-bg-red-800",
        )
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .firstOrNull { it.isNotBlank() && VideoSiteSupport.parseDurationSeconds(it) == null }
        return MediaItem(
            siteId = SiteId.MISSAV,
            id = id,
            url = canonical,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, thumbRaw),
            durationSeconds = duration,
            previewUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, previewRaw).ifBlank { null },
            extra = card.videoLabels {
                if (!badge.isNullOrBlank()) putVideoBadge(badge)
            },
        )
    }

    fun looksEmpty(doc: Document, rawHtml: String? = null, cardsAlreadyChecked: Boolean = false): Boolean {
        if (!cardsAlreadyChecked && parseCards(doc).isNotEmpty()) return false
        val text = doc.text()
        if (emptyMarkers.any { text.contains(it, ignoreCase = true) }) return true
        val source = rawHtml ?: doc.select("script").joinToString("\n") { it.data() }.ifBlank { doc.html() }
        return MissavRecombeeSearch.isRecombeeSearchPage(source) ||
            source.contains("window.searchQuery")
    }

    fun lastPage(doc: Document): Int? =
        doc.select("a[href*=page=]").mapNotNull { a ->
            pageParamRegex.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
}
