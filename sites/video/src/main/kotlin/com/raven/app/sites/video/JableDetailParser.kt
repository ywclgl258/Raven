package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

/**
 * Jable detail-page title and metadata parsing.
 */
internal object JableDetailParser {
    private val bracketTitleRegex = Regex("《(.+?)》")

    /**
     * MacCMS detail pages omit `<h1>`; clean the title from `<title>`'s `《...》` brackets first.
     */
    fun extractTitle(doc: Document, id: String): String {
        val rawTitle = doc.title().trim()
        val bracketed = bracketTitleRegex.find(rawTitle)?.groupValues?.get(1)?.let(HtmlUrlCleaner::cleanText)
        if (!bracketed.isNullOrBlank()) return bracketed
        val ogTitle = HtmlUrlCleaner.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
        if (ogTitle.isNotBlank()) return ogTitle
        val fallback = HtmlUrlCleaner.cleanText(rawTitle)
            .substringBefore("在线播放")
            .substringBefore(" | Jable")
            .trim()
        return fallback.ifBlank { "作品 $id" }
    }

    fun parseDetail(
        doc: Document,
        url: String,
        baseUrl: String,
        streams: List<VideoStream>,
    ): VideoDetail {
        val id = JableRoutes.extractVideoId(url, baseUrl) ?: url.trimEnd('/').substringAfterLast('/')
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val posterRaw = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
            .ifBlank { doc.selectFirst("img.lazyload")?.attr("data-src").orEmpty() }
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }.take(240)
        val durationRaw = doc.selectFirst("meta[property=og:video:duration], meta[property=video:duration]")
            ?.attr("content").orEmpty()
            .ifBlank { doc.selectFirst(".header-left .duration, .video-duration")?.text().orEmpty() }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds

        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("meta[property=video:release_date], meta[property=article:published_time]")
                ?.attr("content")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("time[datetime]")?.attr("datetime")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("time")?.text()?.takeIf { it.isNotBlank() }
                ?: doc.select(".header-left span, .info-header span").map { it.text() }
                    .firstOrNull { VideoSiteSupport.extractDateLabel(it) != null },
        ) ?: jsonLd?.uploadDate

        val views = VideoSiteSupport.parseCount(
            doc.selectFirst(".header-left .views, .video-views")?.text(),
        ) ?: jsonLd?.views
        val likes = VideoSiteSupport.parseCount(
            doc.selectFirst("#likes, .likes-count, .btn-like .count")?.text(),
        )

        val authors = doc.select(".models a[href], a[href*=/models/]").mapNotNull { a ->
            val label = HtmlUrlCleaner.cleanText(a.attr("title").ifBlank { a.text() })
            if (label.isBlank()) return@mapNotNull null
            val slug = a.attr("href").substringAfter("/models/", "").substringBefore('?').substringBefore('#').trimEnd('/')
                .ifBlank { label }
            AuthorRef(
                id = HtmlUrlCleaner.decodeUrlComponent(slug),
                name = label,
                role = "actress",
                url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
            )
        }.distinctBy { it.id }

        val tags = doc.select("a[href*=vodsearch]").mapNotNull { a ->
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (label.isBlank()) return@mapNotNull null
            val encoded = HtmlUrlCleaner.encodePathSegment(label)
            TagRef(
                slug = label,
                label = label,
                url = "${baseUrl.trimEnd('/')}/vodsearch/$encoded-time----------/",
            )
        }.distinctBy { it.slug }.take(24)

        val categories = doc.select("a[href*=vodtype]").mapNotNull { a ->
            val catId = JableModels.vodTypeRegex.find(a.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (label.isBlank() || label == "更多") return@mapNotNull null
            TagRef(
                slug = catId,
                label = label,
                namespace = "category",
                url = "${baseUrl.trimEnd('/')}/vodtype/$catId/",
            )
        }.distinctBy { it.slug }

        val related = JableParser.parseCards(doc, baseUrl).filter { it.id != id }
        val item = MediaItem(
            siteId = SiteId.JABLE,
            id = id,
            url = url,
            kind = MediaKind.VIDEO,
            title = extractTitle(doc, id),
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, posterRaw),
            durationSeconds = durationSeconds,
            views = views,
            likes = likes,
            dateLabel = dateLabel,
            author = authors.firstOrNull(),
            tags = tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            tags = tags,
            authors = authors,
            categories = categories,
            related = related,
        )
    }
}
