package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.publicMediaUrl
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML/DOM parsers for Hanime1 (`hanime1.me`) cards, detail pages, streams, and comments.
 */
internal object HanimeParser {
    private val viewsLabelRegex = Regex("觀看次數：([^\\s]+)")
    private val dateLabelRegex = Regex("(\\d{4}-\\d{2}-\\d{2})")
    private val ratingPercentRegex = Regex("(\\d{1,3}(?:\\.\\d+)?)%")
    private val sourceLiteralRegex = Regex("""const\s+source\s*=\s*(['"])([^'"]+)\1""")

    private const val VIDEO_LINK = "a.video-link"
    private const val WATCH_LINK = "$VIDEO_LINK[href*=watch]"
    private val emptyMarkers = listOf("沒有找到", "没有找到", "找不到", "暫無", "暂无", "No results")

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(114, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("video-item-container", ignoreCase = true) ||
            html.contains("home-rows-videos-wrapper", ignoreCase = true) ||
            html.contains("name=\"query\"", ignoreCase = true) ||
            html.contains("name='query'", ignoreCase = true) ||
            html.contains("/search?", ignoreCase = true) ||
            html.contains("hanime1.me/search", ignoreCase = true) ||
            html.contains("id=\"shareBtn-title\"", ignoreCase = true) ||
            html.contains("video-details-wrapper", ignoreCase = true) ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun parseCards(doc: Document, baseUrl: String = HanimeSitePlugin.BASE_URL, accountList: Boolean = false): List<MediaItem> {
        val containers = doc.select("div.video-item-container, .home-rows-videos-wrapper > a[href*=/watch?]")
        val items = containers.mapNotNull { parseCard(it, baseUrl) }.distinctBy { it.id }
        if (accountList && items.isEmpty() && containers.any { it.normalName() == "a" || it.selectFirst(VIDEO_LINK) != null }) {
            throw SiteException.ParseError("原站列表中的视频无法解析", siteId = SiteId.HANIME1)
        }
        return items
    }

    fun parseCard(card: Element, baseUrl: String): MediaItem? {
        // Filter out ad containers by requiring a `watch?v=` link.
        val link = if (card.normalName() == "a") card else card.selectFirst(WATCH_LINK) ?: return null
        val rawHref = link.attr("href").ifBlank { link.absUrl("href") }
        val id = HanimeSitePlugin.videoId(rawHref) ?: return null
        val title = HtmlUrlCleaner.cleanText(
            card.selectFirst(".title, .home-rows-videos-title")?.text().orEmpty().ifBlank { card.attr("title") },
        )
        if (title.isBlank()) return null
        val thumbEl = card.selectFirst("img.main-thumb, img")
        val thumbRaw = listOf(
            thumbEl?.attr("src"),
            thumbEl?.attr("data-src"),
        ).firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
        val stats = card.select(".stats-container .stat-item")
        val ratingLabel = HtmlUrlCleaner.cleanText(stats.getOrNull(0)?.text().orEmpty())
        val viewsLabel = HtmlUrlCleaner.cleanText(stats.getOrNull(1)?.text().orEmpty())
        val durationLabel = HtmlUrlCleaner.cleanText(
            card.selectFirst(".duration, .card-mobile-duration")?.text().orEmpty(),
        )
        val authorName = HtmlUrlCleaner.cleanText(
            card.selectFirst(".card-mobile-user, .video-author, .channel-name")?.text().orEmpty(),
        )
        val author = authorName.takeIf { it.isNotBlank() }?.let { name ->
            AuthorRef(
                id = name,
                name = name,
                role = "brand",
                url = "${baseUrl.trimEnd('/')}/search?brands%5B%5D=${HtmlUrlCleaner.encodeQueryParam(name)}",
            )
        }
        val dateLabel = VideoSiteSupport.extractDateLabel(
            card.selectFirst(".card-mobile-date, .upload-date, time")?.text(),
        )
        val url = "${baseUrl.trimEnd('/')}/watch?v=$id"
        return MediaItem(
            siteId = SiteId.HANIME1,
            id = id,
            url = url,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(baseUrl, thumbRaw).orEmpty(),
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(viewsLabel),
            rating = VideoSiteSupport.parseRatingStars(ratingLabel),
            dateLabel = dateLabel,
            author = author,
            extra = card.videoLabels {
                if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
            },
        )
    }

    fun parseDetail(
        doc: Document,
        fallbackUrl: String,
        baseUrl: String = HanimeSitePlugin.BASE_URL,
    ): VideoDetail {
        val id = HanimeSitePlugin.videoId(fallbackUrl)
            ?: throw SiteException.ParseError("详情页无法识别：缺少视频 ID", siteId = SiteId.HANIME1)
        val streams = parseDetailStreams(doc, baseUrl)
        if (streams.isEmpty()) {
            throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.HANIME1)
        }

        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(
            doc.getElementById("shareBtn-title")?.text().orEmpty()
                .ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
                .ifBlank { jsonLd?.title.orEmpty() },
        )
        val poster = HanimeSitePlugin.DESCRIPTOR.publicMediaUrl(
            baseUrl,
            doc.selectFirst("video#player")?.attr("poster")
                ?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: jsonLd?.thumbnailUrl,
        ).orEmpty()
        val metaText = doc.select("div.video-details-wrapper")
            .firstOrNull { it.text().contains("觀看次數") }
            ?.text()
            .orEmpty()
        val viewsText = viewsLabelRegex.find(metaText)?.groupValues?.get(1).orEmpty()
        val dateText = dateLabelRegex.find(metaText)?.groupValues?.get(1).orEmpty()
            .ifBlank { jsonLd?.uploadDate.orEmpty() }

        val likeBtnText = HtmlUrlCleaner.cleanText(
            doc.selectFirst("#video-like-btn, .video-like-btn, button[data-action=like]")?.text().orEmpty(),
        )
        val ratingMatch = ratingPercentRegex.find(likeBtnText) ?: ratingPercentRegex.find(metaText)
        val rating = ratingMatch?.value?.let { VideoSiteSupport.parseRatingStars(it) }
        val likes = if (likeBtnText.isNotBlank() && !likeBtnText.contains('%')) {
            VideoSiteSupport.parseCount(likeBtnText)
        } else {
            null
        }

        val sections = HanimeDetailSections(doc, baseUrl)
        val tags = sections.tags()
        val authors = sections.authors()

        val captionEl = doc.selectFirst("div[class^=video-caption-text]")
        val description = HtmlUrlCleaner.cleanText(
            captionEl?.ownText().orEmpty().ifBlank { captionEl?.text().orEmpty() },
        ).ifBlank { jsonLd?.description.orEmpty() }

        val durationRaw = doc.selectFirst("meta[property=og:video:duration]")?.attr("content").orEmpty()
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds
        val downloadStreams = streams.filterNot { it.isHls }

        val item = MediaItem(
            siteId = SiteId.HANIME1,
            id = id,
            url = "${baseUrl.trimEnd('/')}/watch?v=$id",
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "视频 $id" },
            coverUrl = poster,
            durationSeconds = durationSeconds,
            views = VideoSiteSupport.parseCount(viewsText) ?: jsonLd?.views,
            likes = likes,
            rating = rating,
            dateLabel = dateText.ifBlank { null },
            author = authors.firstOrNull(),
            tags = tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            downloadStreams = downloadStreams,
            tags = tags,
            authors = authors,
            categories = sections.categories(),
            comments = sections.comments(),
            related = sections.related(id),
        )
    }

    private fun parseDetailStreams(doc: Document, baseUrl: String): List<VideoStream> {
        val sourceTags = doc.select(
            "video#player source[src], video#player source[data-src], video source[src], video source[data-src]",
        )
        val directVideoTags = if (sourceTags.isEmpty()) {
            doc.select("video#player[src], video#player[data-src], video[src], video[data-src]")
        } else {
            emptyList()
        }
        val candidates = (sourceTags.ifEmpty { directVideoTags }).mapNotNull { src ->
            val rawUrl = src.attr("src").trim()
                .ifEmpty { src.attr("data-src").trim() }
                .ifEmpty { src.absUrl("src").trim() }
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, rawUrl)
            if (!resolved.startsWith("http")) return@mapNotNull null
            NativeVideoSource(resolved, src.attr("type").trim(), src.attr("size").trim())
        }.distinctBy { it.url }
        if (candidates.isNotEmpty()) candidates.rankedStreams(126)?.let { return it }
        return candidates.map { candidate ->
            val resolved = candidate.url
            val size = candidate.quality
            val type = candidate.declaredType
            val cleanPath = resolved.substringBefore('?').substringBefore('#')
            val isHls = cleanPath.endsWith(".m3u8", ignoreCase = true) ||
                type.contains("mpegurl", ignoreCase = true)
            val height = VideoSiteSupport.parseStreamHeight(size)
                .takeIf { it > 0 }
                ?: VideoSiteSupport.parseStreamHeightFromFilename(cleanPath.substringAfterLast('/'))
            val label = when {
                height > 0 -> "${height}p"
                isHls -> "自动"
                else -> "原画"
            }
            VideoStream(
                quality = label,
                label = label,
                url = resolved,
                isHls = isHls,
                mimeTypeHint = resolveStreamMimeHint(cleanPath, type, isHls),
            )
        }.let { parsed ->
            val used = mutableSetOf<String>()
            parsed.map { stream ->
                if (used.add(stream.label)) {
                    stream
                } else {
                    val suffix = if (stream.isHls) " · HLS" else " · MP4"
                    val label = "${stream.label}$suffix"
                    stream.copy(quality = label, label = label)
                }
            }
        }.ifEmpty {
            extractFallbackScriptStreams(doc)
        }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
    }

    private fun extractFallbackScriptStreams(doc: Document): List<VideoStream> {
        val html = doc.select("script").joinToString("\n") { it.data() }
        val scriptSource = JsExtractor.extractJsStringVar(html, "source")
            ?: sourceLiteralRegex.find(html)?.groupValues?.get(2)?.let { JsExtractor.unescapeJsString(it) }
        if (scriptSource.isNullOrBlank() || !scriptSource.startsWith("http")) return emptyList()
        val cleanScriptPath = scriptSource.substringBefore('?').substringBefore('#')
        val isHls = cleanScriptPath.endsWith(".m3u8", ignoreCase = true)
        return listOf(
            VideoStream(
                quality = if (isHls) "auto" else "原画",
                label = if (isHls) "自动" else "原画",
                url = scriptSource,
                isHls = isHls,
                mimeTypeHint = resolveStreamMimeHint(cleanScriptPath, "", isHls),
            ),
        )
    }

    private fun resolveStreamMimeHint(cleanPath: String, type: String, isHls: Boolean): String? = when {
        isHls -> "application/vnd.apple.mpegurl"
        type.startsWith("video/", ignoreCase = true) -> type.substringBefore(';').trim().lowercase(Locale.ROOT)
        cleanPath.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
        cleanPath.endsWith(".webm", ignoreCase = true) -> "video/webm"
        else -> null
    }

}

