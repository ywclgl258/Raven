package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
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
    private val genreParamRegex = Regex("[?&]genre=([^&#]+)")
    private val sourceLiteralRegex = Regex("""const\s+source\s*=\s*(['"])([^'"]+)\1""")
    private val whitespaceRegex = Regex("\\s+")

    fun parseCards(doc: Document, baseUrl: String = HanimeSitePlugin.BASE_URL): List<MediaItem> =
        doc.select("div.video-item-container")
            .mapNotNull { parseCard(it, baseUrl) }
            .distinctBy { it.id }

    fun parseCard(card: Element, baseUrl: String): MediaItem? {
        // Filter out ad containers by requiring a `watch?v=` link.
        val link = card.selectFirst("a.video-link[href*=watch]") ?: return null
        val rawHref = link.attr("href").ifBlank { link.absUrl("href") }
        val id = HanimeSitePlugin.videoId(rawHref) ?: return null
        val title = HtmlUrlCleaner.cleanText(
            card.selectFirst(".title")?.text().orEmpty().ifBlank { card.attr("title") },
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
                id = slugify(name),
                name = name,
                role = "brand",
                url = "${baseUrl.trimEnd('/')}/search?brands[]=${HtmlUrlCleaner.encodeQueryParam(name)}",
            )
        }
        val dateLabel = VideoSiteSupport.extractDateLabel(
            card.selectFirst(".card-mobile-date, .upload-date, time")?.text(),
        )
        val url = if (rawHref.startsWith("http://") || rawHref.startsWith("https://")) {
            rawHref
        } else {
            "${baseUrl.trimEnd('/')}/watch?v=$id"
        }
        return MediaItem(
            siteId = SiteId.HANIME1,
            id = id,
            url = url,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, thumbRaw),
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(viewsLabel),
            rating = VideoSiteSupport.parseRatingStars(ratingLabel),
            dateLabel = dateLabel,
            author = author,
            extra = buildMap {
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

        val sourceTags = doc.select("video#player source[src], video source[src]")
        val directVideoTags = if (sourceTags.isEmpty()) {
            doc.select("video#player[src], video[src]")
        } else {
            emptyList()
        }
        val streams = (sourceTags.ifEmpty { directVideoTags }).mapNotNull { src ->
            val rawUrl = src.attr("src").ifBlank { src.absUrl("src") }.trim()
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, rawUrl)
            if (!resolved.startsWith("http")) return@mapNotNull null
            val size = src.attr("size").trim()
            val type = src.attr("type").trim()
            val cleanPath = resolved.substringBefore('?').substringBefore('#')
            val isHls = cleanPath.endsWith(".m3u8", ignoreCase = true) ||
                type.contains("mpegurl", ignoreCase = true)
            // `size` may be 1080, 1920x1080, or the 2K/4K aliases; fall back to explicit resolution
            // tokens in the filename only (never misread numeric video IDs like 9001.mp4 as height).
            val height = VideoSiteSupport.parseStreamHeight(size)
                .takeIf { it > 0 }
                ?: VideoSiteSupport.parseStreamHeightFromFilename(cleanPath.substringAfterLast('/'))
            val label = when {
                height > 0 -> "${height}p"
                isHls -> "自动"
                else -> "原画"
            }
            val resolvedMimeHint = when {
                isHls -> "application/vnd.apple.mpegurl"
                type.startsWith("video/", ignoreCase = true) -> type.substringBefore(';').trim().lowercase(Locale.ROOT)
                cleanPath.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
                cleanPath.endsWith(".webm", ignoreCase = true) -> "video/webm"
                else -> null
            }
            VideoStream(
                quality = label,
                label = label,
                url = resolved,
                isHls = isHls,
                mimeTypeHint = resolvedMimeHint,
            )
        }.distinctBy { it.url }.let { parsed ->
            // Two sources at the same tier (e.g. 1080p HLS + 1080p MP4) must stay selectable.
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
            val html = doc.outerHtml()
            val scriptSource = JsExtractor.extractJsStringVar(html, "source")
                ?: sourceLiteralRegex.find(html)?.groupValues?.get(2)?.let { JsExtractor.unescapeJsString(it) }
            if (!scriptSource.isNullOrBlank() && scriptSource.startsWith("http")) {
                val cleanScriptPath = scriptSource.substringBefore('?').substringBefore('#')
                val isHls = cleanScriptPath.endsWith(".m3u8", ignoreCase = true)
                val scriptMimeHint = when {
                    isHls -> "application/vnd.apple.mpegurl"
                    cleanScriptPath.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
                    cleanScriptPath.endsWith(".webm", ignoreCase = true) -> "video/webm"
                    else -> null
                }
                listOf(
                    VideoStream(
                        quality = if (isHls) "auto" else "原画",
                        label = if (isHls) "自动" else "原画",
                        url = scriptSource,
                        isHls = isHls,
                        mimeTypeHint = scriptMimeHint,
                    ),
                )
            } else {
                emptyList()
            }
        }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }

        if (streams.isEmpty()) {
            throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.HANIME1)
        }

        val jsonLd = VideoSiteSupport.extractJsonLdVideoMetadata(doc)

        val heading = HtmlUrlCleaner.cleanText(
            doc.getElementById("shareBtn-title")?.text().orEmpty()
                .ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
                .ifBlank { jsonLd?.title.orEmpty() },
        )
        val poster = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            doc.selectFirst("video#player")?.attr("poster")
                ?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: jsonLd?.thumbnailUrl,
        )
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

        val tags = doc.select("div.single-video-tag > a")
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .distinct()
            .map { tag ->
                TagRef(
                    slug = slugify(tag),
                    label = tag,
                    url = "${baseUrl.trimEnd('/')}/search?tags[]=${HtmlUrlCleaner.encodeQueryParam(tag)}",
                )
            }

        val categories = doc.select("a[href*='genre=']").mapNotNull { anchor ->
            val rawHref = anchor.attr("href")
            val rawGenre = genreParamRegex.find(rawHref)?.groupValues?.get(1) ?: return@mapNotNull null
            val decoded = HtmlUrlCleaner.cleanText(HtmlUrlCleaner.decodeUrlComponent(rawGenre))
            if (decoded.isBlank() || decoded !in HanimeSitePlugin.genreKeys) return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(anchor.text()).ifBlank { decoded }
            TagRef(
                slug = decoded,
                label = label,
                namespace = "category",
                url = "${baseUrl.trimEnd('/')}/search?genre=${HtmlUrlCleaner.encodeQueryParam(decoded)}",
            )
        }.distinctBy { it.slug }

        val artistEl = doc.getElementById("video-artist-name")
        val artistName = HtmlUrlCleaner.cleanText(artistEl?.text().orEmpty())
        val artistAvatar = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            doc.selectFirst("img#video-artist-avatar, .video-artist-avatar img")?.attr("src"),
        )
        val authors = if (artistName.isNotBlank()) {
            val artistUrl = VideoSiteSupport.resolveAbsolute(baseUrl, artistEl?.attr("href"))
                .ifBlank { "${baseUrl.trimEnd('/')}/search?brands[]=${HtmlUrlCleaner.encodeQueryParam(artistName)}" }
            listOf(
                AuthorRef(
                    id = slugify(artistName),
                    name = artistName,
                    role = "brand",
                    url = artistUrl,
                    avatarUrl = artistAvatar,
                ),
            )
        } else {
            emptyList()
        }

        val captionEl = doc.selectFirst("div[class^=video-caption-text]")
        val description = HtmlUrlCleaner.cleanText(
            captionEl?.ownText().orEmpty().ifBlank { captionEl?.text().orEmpty() },
        ).ifBlank { jsonLd?.description.orEmpty() }

        val related = doc.getElementById("related-tabcontent")
            ?.select("div.video-item-container")
            .orEmpty()
            .mapNotNull { parseCard(it, baseUrl) }
            .filter { it.id != id }
            .distinctBy { it.id }

        val comments = parseComments(doc, baseUrl)
        val durationRaw = doc.selectFirst("meta[property=og:video:duration]")?.attr("content").orEmpty()
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds
        val downloadStreams = streams.filterNot { it.isHls }

        val item = MediaItem(
            siteId = SiteId.HANIME1,
            id = id,
            url = fallbackUrl,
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
            categories = categories,
            comments = comments,
            related = related,
        )
    }

    private fun parseComments(doc: Document, baseUrl: String): List<CommentItem> {
        val commentEls = doc.select(
            "#comment-tabcontent .comment-item, #comment-tabcontent .video-comment, .comment-index-text, .comment-list .comment",
        )
        return commentEls.mapIndexedNotNull { idx, el ->
            val author = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-author, .author, .username, a[href*=channel]")?.text().orEmpty(),
            )
            val body = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-body, .comment-text, .content, p")?.text().orEmpty(),
            )
            if (body.isBlank()) return@mapIndexedNotNull null
            val time = HtmlUrlCleaner.cleanText(
                el.selectFirst(".comment-date, .date, time, .timestamp")?.text().orEmpty(),
            )
            val avatar = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                el.selectFirst("img.avatar, .comment-avatar img, img")?.attr("src"),
            )
            val likes = VideoSiteSupport.parseCount(
                el.selectFirst(".comment-likes, .like-count, .likes")?.text(),
            )?.toInt()
            CommentItem(
                id = el.attr("data-comment-id").ifBlank { "hc-$idx" },
                author = author.ifBlank { "用户" },
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
                likes = likes,
            )
        }.take(100)
    }

    private fun slugify(text: String): String =
        text.lowercase(Locale.ROOT).replace(whitespaceRegex, "-")
}
