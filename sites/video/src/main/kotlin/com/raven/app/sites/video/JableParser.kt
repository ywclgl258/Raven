package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.VideoCardFields
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Jable card/feed DOM parsing.
 */
internal object JableParser {
    fun parseCards(doc: Document, baseUrl: String = JableSitePlugin.BASE_URL): List<MediaItem> =
        doc.select("div.video-img-box")
            .mapNotNull { parseCard(it, baseUrl) }
            .distinctBy { it.id }

    private fun parseCard(card: Element, baseUrl: String): MediaItem? {
        val link = card.selectFirst("h6.title a[href]") ?: card.selectFirst("a[href*=vodplay]") ?: return null
        val href = link.attr("href").ifBlank { link.absUrl("href") }
        val id = JableRoutes.extractVideoId(href, baseUrl) ?: return null
        val title = VideoCardFields.title(link.text(), card.selectFirst("img")?.attr("alt"))
        if (title.isBlank()) return null

        val image = card.selectFirst("img.lazyload, img")
        val thumbRaw = VideoCardFields.thumbnail(
            candidates = listOf(image?.attr("data-src"), image?.attr("src")),
            rejectPrefixes = listOf("/template/"),
        )
        val stats = card.select("p.sub-title span")
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
        val durationLabel = HtmlUrlCleaner.cleanText(
            card.selectFirst("span.label, .duration, .video-duration, .ribbon-top-left")?.text().orEmpty(),
        )
        val previewRaw = card.selectFirst("[data-preview]")?.attr("data-preview")
        val dateLabel = stats.firstNotNullOfOrNull { VideoSiteSupport.extractDateLabel(it) }
            ?: VideoSiteSupport.extractDateLabel(card.selectFirst(".date, time")?.text())
        val numericStats = stats.filter { VideoSiteSupport.extractDateLabel(it) == null }
        return MediaItem(
            siteId = SiteId.JABLE,
            id = id,
            url = "${baseUrl.trimEnd('/')}/vodplay/$id-1-1/",
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, thumbRaw),
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(numericStats.firstOrNull()),
            likes = VideoSiteSupport.parseCount(numericStats.getOrNull(1)),
            dateLabel = dateLabel,
            previewUrl = VideoSiteSupport.resolveAbsolute(baseUrl, previewRaw).ifBlank { null },
        )
    }

    fun looksEmpty(doc: Document): Boolean {
        if (doc.select("div.video-img-box").isNotEmpty()) return false
        val text = doc.text()
        return text.contains("沒有找到", ignoreCase = true) ||
            text.contains("没有找到", ignoreCase = true) ||
            text.contains("暂无", ignoreCase = true)
    }

    fun lastPage(doc: Document): Int? =
        doc.select("ul.pagination a[href]").mapNotNull { a ->
            a.text().trim().toIntOrNull()
                ?: JableModels.pagePathRegex.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
}
