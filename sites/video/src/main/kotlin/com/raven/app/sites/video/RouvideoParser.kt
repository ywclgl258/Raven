package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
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
    private val episodeTitle = Regex("""第\s*[0-9]+\s*集""")

    fun parseCards(doc: Document, baseUrl: String = RouvideoSitePlugin.BASE_URL): List<MediaItem> =
        doc.select("a[href^='/v/']")
            .mapNotNull { parseCard(it, baseUrl) }
            .distinctBy { it.id }
            .ifEmpty { RouvideoCatalog.cards(doc, baseUrl) }

    fun browse(html: String, location: String, frame: ByteArray? = null): VideoBrowsePage? =
        VideoBrowse.Rouvideo.parse(html, location, frame, ::nativeCard)

    fun nativeFields(page: VideoHtmlPage): PublicVideoDetail? {
        val html = page.html
        val prepared = if (html.contains("<base", ignoreCase = true) ||
            html.contains("application/ld+json", ignoreCase = true) || html.contains("_TSR.router")
        ) {
            val sanitized = RustParsers.request(429, { int(9); text(html) }) {
                if (hasRemaining()) VideoHtmlPage(text(), page.location, page.fromCache) else page
            }
            if (sanitized == null) return null
            sanitized
        } else page
        return VideoBrowse.Rouvideo.detail(prepared, ::nativeCard)
    }

    private fun nativeCard(card: VideoBrowseCard): MediaItem? {
        val canonical = RouvideoRoutes.canonicalVideoUrl(card.links.first().href) ?: return null
        val title = card.title.ifBlank { card.fallback }.ifBlank { return null }
        val thumb = VideoCardFields.thumbnail(card.images)
        return MediaItem(
            SiteId.ROUVIDEO, canonical.substringAfterLast('/'), canonical, MediaKind.VIDEO, title,
            coverUrl = VideoSiteSupport.resolveAbsolute(RouvideoSitePlugin.BASE_URL, thumb),
            coverAspectRatio = RouvideoModels.DEFAULT_COVER_RATIO,
            durationSeconds = card.duration, views = card.views, extra = card.extra,
            dateLabel = card.dates.firstNotNullOfOrNull(VideoSiteSupport::extractDateLabel),
        )
    }

    private fun parseCard(anchor: Element, baseUrl: String): MediaItem? {
        val canonical = RouvideoRoutes.canonicalVideoUrl(anchor.attr("href"), baseUrl) ?: return null
        val id = canonical.substringAfterLast('/')
        val img = anchor.selectFirst("img")
        val title = VideoCardFields.title(anchor.selectFirst("h3")?.text(), img?.attr("alt")).ifBlank {
            anchor.ownText().takeIf { anchor.selectFirst("small") != null && episodeTitle.matches(it) }.orEmpty()
        }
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
        evInfo: EvPlaybackInfo? = null,
        native: PublicVideoDetail? = null,
    ): VideoDetail = parseDetail({ doc }, canonicalUrl, baseUrl, streams, seekPreviewVttUrl, evInfo, native)

    fun parseDetail(
        document: () -> Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
        evInfo: EvPlaybackInfo?,
        native: PublicVideoDetail? = null,
    ): VideoDetail {
        val fields = native ?: documentFields(document(), baseUrl, canonicalUrl.substringAfterLast('/'))
        return parseDetail(fields, canonicalUrl, baseUrl, streams, seekPreviewVttUrl, evInfo)
    }

    private fun documentFields(doc: Document, baseUrl: String, id: String): PublicVideoDetail {
        fun anchors(selector: String) = doc.select(selector).map { it.attr("href") to HtmlUrlCleaner.cleanText(it.text()) }
        fun meta(property: String) = doc.selectFirst("meta[property=$property]")?.attr("content").orEmpty()
        return PublicVideoDetail(
            schema = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc),
            title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
                .ifBlank { HtmlUrlCleaner.cleanText(meta("og:title")) },
            fallback = "",
            description = HtmlUrlCleaner.cleanText(meta("og:description")),
            covers = listOf(meta("og:image")),
            tags = emptyList(),
            related = parseCards(doc, baseUrl),
            rou = RouDetailFields(
                duration = meta("og:video:duration"),
                date = doc.selectFirst("meta[property=video:release_date], meta[property=article:published_time]")
                    ?.attr("content").orEmpty().ifBlank { doc.selectFirst("time[datetime]")?.attr("datetime").orEmpty() },
                labels = doc.select("span, time").filter { it.closest("a[href^='/v/']") == null }
                    .map { HtmlUrlCleaner.cleanText(it.text()) }.filter(String::isNotBlank),
                categories = anchors("a[href*=series?tag=], a[href*=/v?tag=]"),
                series = anchors("a[href^='/s/'], a[href*='rou.video/s/']"),
                metadata = RouvideoCatalog.detail(doc, baseUrl, id),
            ),
        )
    }

    fun parseDetail(
        fields: PublicVideoDetail,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
        evInfo: EvPlaybackInfo?,
    ): VideoDetail {
        val id = canonicalUrl.substringAfterLast('/')
        val rou = requireNotNull(fields.rou)
        val metadata = rou.metadata?.takeIf { it.id == id }
        val jsonLd = fields.schema
        val heading = fields.title.ifBlank { metadata?.title.orEmpty() }.ifBlank { jsonLd?.title.orEmpty() }
        val poster = fields.covers.firstOrNull().orEmpty()
            .ifBlank { evInfo?.posterUrl.orEmpty() }
            .ifBlank { metadata?.coverUrl.orEmpty() }
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val durationRaw = rou.duration
        val detailSpans = rou.labels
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
                rou.date.takeIf { it.isNotBlank() }
                    ?: detailSpans.firstOrNull {
                        !RouvideoModels.chineseDurationCheck.containsMatchIn(it) &&
                            !RouvideoModels.clockDurationCheck.containsMatchIn(it) &&
                            VideoSiteSupport.extractDateLabel(it) != null
                    },
            )
            ?: metadata?.dateLabel ?: jsonLd?.uploadDate
        val description = fields.description.ifBlank { jsonLd?.description.orEmpty() }
        val categories = rou.categories.mapNotNull { (href, label) ->
            val encoded = href.substringAfter("tag=", "").substringBefore('&').substringBefore('#')
            if (encoded.isBlank()) return@mapNotNull null
            val tag = HtmlUrlCleaner.decodeUrlComponent(encoded).trim()
            if (tag.isBlank()) return@mapNotNull null
            TagRef(
                slug = tag,
                label = label.ifBlank { tag },
                namespace = "category",
                url = "${baseUrl.trimEnd('/')}/v?tag=${HtmlUrlCleaner.encodeQueryParam(tag)}",
            )
        }.distinctBy { it.slug }

        val seriesTags = rou.series.mapNotNull { (href, label) ->
            val sid = RouvideoRoutes.extractSeriesId(href, baseUrl) ?: return@mapNotNull null
            TagRef(
                slug = sid,
                label = label.ifBlank { "系列" },
                namespace = "series",
                url = "${baseUrl.trimEnd('/')}/s/$sid",
            )
        }.distinctBy { it.slug }

        val related = fields.related.filter { it.id != id }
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
