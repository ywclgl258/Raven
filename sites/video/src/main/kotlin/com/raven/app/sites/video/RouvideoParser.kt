package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.VideoCardFields
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * rou.video card and detail-page DOM parsing.
 */
internal object RouvideoParser {
    fun parseCards(doc: Document, baseUrl: String = RouvideoSitePlugin.BASE_URL): List<MediaItem> =
        doc.select("a[href^='/v/']")
            .mapNotNull { parseCard(it, baseUrl) }
            .distinctBy { it.id }
            .ifEmpty { RouvideoCatalog.cards(doc, baseUrl) }

    private fun parseCard(anchor: Element, baseUrl: String): MediaItem? {
        val canonical = RouvideoRoutes.canonicalVideoUrl(anchor.attr("href"), baseUrl) ?: return null
        val id = canonical.substringAfterLast('/')
        val img = anchor.selectFirst("img")
        val title = VideoCardFields.title(anchor.selectFirst("h3")?.text(), img?.attr("alt"))
        if (title.isBlank()) return null
        val thumbRaw = VideoCardFields.thumbnail(listOf(img?.attr("src"), img?.attr("data-src")))
        val labels = anchor.select("span")
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
        val durationLabel = labels.firstOrNull { RouvideoModels.chineseDurationCheck.containsMatchIn(it) }
            ?: labels.firstOrNull { RouvideoModels.clockDurationCheck.containsMatchIn(it) }
            .orEmpty()
        val viewsLabel = labels.firstOrNull {
            it.contains("次觀看", ignoreCase = true) || it.contains("次观看", ignoreCase = true)
        }.orEmpty()
        val dateLabel = labels.firstOrNull { label ->
            label != durationLabel &&
                label != viewsLabel &&
                VideoSiteSupport.extractDateLabel(label) != null
        }?.let(VideoSiteSupport::extractDateLabel)
        return MediaItem(
            siteId = SiteId.ROUVIDEO,
            id = id,
            url = canonical,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, thumbRaw),
            coverAspectRatio = RouvideoModels.DEFAULT_COVER_RATIO,
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(viewsLabel),
            extra = anchor.videoLabels(),
            dateLabel = dateLabel,
        )
    }

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
    ): VideoDetail = parseDetail(doc, canonicalUrl, baseUrl, streams, seekPreviewVttUrl, evInfo = null)

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
        evInfo: EvPlaybackInfo?,
    ): VideoDetail {
        val id = canonicalUrl.substringAfterLast('/')
        val metadata = RouvideoCatalog.detail(doc, baseUrl, id)
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { HtmlUrlCleaner.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()) }
            .ifBlank { metadata?.title.orEmpty() }
            .ifBlank { jsonLd?.title.orEmpty() }
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
            .ifBlank { evInfo?.posterUrl.orEmpty() }
            .ifBlank { metadata?.coverUrl.orEmpty() }
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val durationRaw = doc.selectFirst("meta[property=og:video:duration]")?.attr("content").orEmpty()
        val detailSpans = doc.select("span, time")
            .filter { it.closest("a[href^='/v/']") == null }
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw)
            ?: evInfo?.durationSeconds
            ?: detailSpans.firstOrNull { RouvideoModels.chineseDurationCheck.containsMatchIn(it) || RouvideoModels.clockDurationCheck.containsMatchIn(it) }
                ?.let(VideoSiteSupport::parseDurationSeconds)
            ?: metadata?.durationSeconds ?: jsonLd?.durationSeconds
        val views = evInfo?.views
            ?: detailSpans.firstOrNull {
                it.contains("次觀看", ignoreCase = true) || it.contains("次观看", ignoreCase = true)
            }?.let(VideoSiteSupport::parseCount)
            ?: metadata?.views ?: jsonLd?.views
        val dateLabel = evInfo?.dateLabel
            ?: VideoSiteSupport.extractDateLabel(
                doc.selectFirst("meta[property=video:release_date], meta[property=article:published_time]")
                    ?.attr("content")?.takeIf { it.isNotBlank() }
                    ?: doc.selectFirst("time[datetime]")?.attr("datetime")?.takeIf { it.isNotBlank() }
                    ?: detailSpans.firstOrNull {
                        !RouvideoModels.chineseDurationCheck.containsMatchIn(it) &&
                            !RouvideoModels.clockDurationCheck.containsMatchIn(it) &&
                            VideoSiteSupport.extractDateLabel(it) != null
                    },
            )
            ?: metadata?.dateLabel ?: jsonLd?.uploadDate
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }

        val categories = doc.select("a[href*=series?tag=], a[href*=/v?tag=]").mapNotNull { a ->
            val encoded = a.attr("href").substringAfter("tag=", "").substringBefore('&').substringBefore('#')
            if (encoded.isBlank()) return@mapNotNull null
            val tag = HtmlUrlCleaner.decodeUrlComponent(encoded).trim()
            if (tag.isBlank()) return@mapNotNull null
            TagRef(
                slug = tag,
                label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { tag },
                namespace = "category",
                url = "${baseUrl.trimEnd('/')}/v?tag=${HtmlUrlCleaner.encodeQueryParam(tag)}",
            )
        }.distinctBy { it.slug }

        val seriesTags = doc.select("a[href^='/s/'], a[href*='rou.video/s/']").mapNotNull { seriesAnchor ->
            val sid = RouvideoRoutes.extractSeriesId(seriesAnchor.attr("href"), baseUrl) ?: return@mapNotNull null
            TagRef(
                slug = sid,
                label = HtmlUrlCleaner.cleanText(seriesAnchor.text()).ifBlank { "系列" },
                namespace = "series",
                url = "${baseUrl.trimEnd('/')}/s/$sid",
            )
        }.distinctBy { it.slug }

        val related = parseCards(doc, baseUrl).filter { it.id != id }
        val item = MediaItem(
            siteId = SiteId.ROUVIDEO,
            id = id,
            url = canonicalUrl,
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "作品 $id" },
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, poster),
            coverAspectRatio = RouvideoModels.DEFAULT_COVER_RATIO,
            durationSeconds = durationSeconds,
            views = views,
            dateLabel = dateLabel,
            tags = seriesTags + categories,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            tags = seriesTags,
            categories = categories,
            related = related,
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }
}
