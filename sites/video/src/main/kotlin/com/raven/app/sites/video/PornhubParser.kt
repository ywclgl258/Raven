package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML/DOM/JSON parsers for Pornhub (`www.pornhub.com`) feeds, details, streams, and comments.
 */
internal object PornhubParser {
    private val viewKeyRegex = Regex("^[0-9a-z]{8,24}$", RegexOption.IGNORE_CASE)
    private val hrefViewKeyRegex = Regex("viewkey=([0-9a-z]+)", RegexOption.IGNORE_CASE)
    private val mediaDefRegex = Regex(
        """"height"\s*:\s*(\d+)[^\{\}]*?"format"\s*:\s*"(hls|mp4)"[^\{\}]*?"videoUrl"\s*:\s*"(https?:[^"]+)"""",
    )
    private val fallbackM3u8Regex = Regex(""""videoUrl"\s*:\s*"(https?:[^"]+\.m3u8[^"]*)"""")
    private val flashvarDurationRegex = Regex(""""video_duration"\s*:\s*"?(\d+)"?""")
    private val flashvarVttRegex = Regex(""""(?:vtt|thumbsVtt|thumbnailsVtt)"\s*:\s*"(https?:[^"]+\.vtt[^"]*)"""", RegexOption.IGNORE_CASE)
    private val pageParamRegex = Regex("[?&]page=(\\d+)")
    private val AUTHOR_PATH_TYPES: Set<String> = setOf("pornstar", "model", "channels", "users")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Dual DOM parsing: tries desktop `li.pcVideoListItem` first, then falls back to mobile
     * `li[data-video-vkey]` layout seamlessly.
     */
    fun parseCards(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): List<MediaItem> {
        val desktop = doc.select("li.pcVideoListItem, div.pcVideoListItem")
            .mapNotNull { parseDesktopCard(it, baseUrl) }
            .distinctBy { it.id }
        if (desktop.isNotEmpty()) return desktop
        return doc.select("li[data-video-vkey], div[data-video-vkey], li.videoblock")
            .mapNotNull { parseMobileCard(it, baseUrl) }
            .distinctBy { it.id }
    }

    private fun extractCardTitle(item: Element): String {
        val prioritized = item.selectFirst("span.title a[href*=viewkey], div.title a[href*=viewkey]")
        if (prioritized != null) {
            val clean = HtmlUrlCleaner.cleanText(
                prioritized.attr("title").ifBlank { prioritized.text() },
            )
            if (clean.isNotBlank()) return clean
        }
        for (anchor in item.select("a[href*=viewkey]")) {
            val clean = HtmlUrlCleaner.cleanText(
                anchor.attr("title").ifBlank { anchor.text() },
            )
            if (clean.isNotBlank()) return clean
        }
        return ""
    }

    private fun extractCardThumb(item: Element): String? {
        val img = item.selectFirst("img[data-image], img[data-src], img[data-thumb_url], img[data-mediumthumb], img[data-poster], img[src]")
            ?: return null
        return listOf(
            img.attr("data-image"),
            img.attr("data-src"),
            img.attr("data-thumb_url"),
            img.attr("data-mediumthumb"),
            img.attr("data-poster"),
            img.attr("src"),
        ).firstOrNull { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
    }

    private fun extractCardAuthor(item: Element, baseUrl: String): AuthorRef? {
        val anchor = item.selectFirst(".usernameWrap a[href], .videoUploaderBlock a[href]") ?: return null
        val name = HtmlUrlCleaner.cleanText(anchor.text())
        if (name.isBlank()) return null
        val absUrl = VideoSiteSupport.resolveAbsolute(baseUrl, anchor.attr("href"))
        val uri = UrlSanitizer.parseUriOrNull(absUrl)
        val segments = uri?.let { VideoSiteSupport.pathSegments(it) }.orEmpty()
        val typeSegment = segments.getOrNull(0)?.lowercase(Locale.ROOT)
        val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && typeSegment in AUTHOR_PATH_TYPES }
            ?: name.lowercase(Locale.ROOT)
        val canonicalAuthorUrl = if (typeSegment in AUTHOR_PATH_TYPES && segments.size >= 2) {
            "${baseUrl.trimEnd('/')}/$typeSegment/$slug"
        } else {
            absUrl
        }
        return AuthorRef(id = slug, name = name, role = "performer", url = canonicalAuthorUrl)
    }

    private fun parseDesktopCard(item: Element, baseUrl: String): MediaItem? {
        val key = item.attr("data-video-vkey").trim().ifBlank {
            hrefViewKeyRegex.find(item.selectFirst("a[href*=viewkey]")?.attr("href").orEmpty())
                ?.groupValues?.get(1).orEmpty()
        }
        if (key.isBlank()) return null
        val title = extractCardTitle(item)
        if (title.isBlank()) return null
        val thumbRaw = extractCardThumb(item)
        val durationLabel = HtmlUrlCleaner.cleanText(item.selectFirst("var.duration")?.text().orEmpty())
        val viewsLabel = HtmlUrlCleaner.cleanText(item.selectFirst("span.views var")?.text().orEmpty())
        val ratingLabel = HtmlUrlCleaner.cleanText(
            item.selectFirst("div.rating-container div.value, .rating-container .value, .rating")?.text().orEmpty(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(item.selectFirst("var.added, .added")?.text())
        val author = extractCardAuthor(item, baseUrl)
        val preview = item.selectFirst("img[data-mediabook]")?.attr("data-mediabook").orEmpty()
        return MediaItem(
            siteId = SiteId.PORNHUB,
            id = key,
            url = "${baseUrl.trimEnd('/')}/view_video.php?viewkey=$key",
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, thumbRaw),
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(viewsLabel),
            rating = VideoSiteSupport.parseRatingStars(ratingLabel),
            dateLabel = dateLabel,
            author = author,
            previewUrl = VideoSiteSupport.resolveAbsolute(baseUrl, preview).ifBlank { null },
            extra = buildMap {
                if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
            },
        )
    }

    private fun parseMobileCard(item: Element, baseUrl: String): MediaItem? {
        val key = item.attr("data-video-vkey").trim().ifBlank {
            hrefViewKeyRegex.find(item.selectFirst("a[href*=viewkey]")?.attr("href").orEmpty())
                ?.groupValues?.get(1).orEmpty()
        }
        if (!viewKeyRegex.matches(key)) return null
        val title = extractCardTitle(item)
        if (title.isBlank()) return null
        val thumbRaw = extractCardThumb(item)
        val durationLabel = HtmlUrlCleaner.cleanText(
            item.selectFirst("div.duration span.time, span.time, var.duration")?.text().orEmpty(),
        )
        val viewsLabel = HtmlUrlCleaner.cleanText(item.selectFirst("div.views, span.views var")?.text().orEmpty())
            .substringBefore(' ')
        val ratingLabel = HtmlUrlCleaner.cleanText(
            item.selectFirst(".rating-container .value, div.value, .rating")?.text().orEmpty(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(
            item.selectFirst(".added, .uploadDate, var.added")?.text(),
        )
        val author = extractCardAuthor(item, baseUrl)
        val preview = item.selectFirst("[data-webm]")?.attr("data-webm").orEmpty()
        return MediaItem(
            siteId = SiteId.PORNHUB,
            id = key,
            url = "${baseUrl.trimEnd('/')}/view_video.php?viewkey=$key",
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, thumbRaw),
            durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
            views = VideoSiteSupport.parseCount(viewsLabel),
            rating = VideoSiteSupport.parseRatingStars(ratingLabel),
            dateLabel = dateLabel,
            author = author,
            previewUrl = VideoSiteSupport.resolveAbsolute(baseUrl, preview).ifBlank { null },
            extra = buildMap {
                if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
            },
        )
    }

    /**
     * Extracts HLS/MP4 streams from `mediaDefinitions` in `flashvars_<id>` scripts.
     * Supports both structured JSON array parsing (any field order) and non-nested brace regex fallback.
     */
    fun extractStreams(doc: Document): List<VideoStream> {
        val scripts = doc.select("script").map { it.data() }.filter { it.contains("mediaDefinitions") }
        val source = scripts.joinToString("\n").ifBlank { doc.outerHtml() }
        val found = LinkedHashMap<String, VideoStream>()

        // 1. Structured balanced-array JSON parse (handles arbitrary property order)
        var searchFrom = 0
        while (true) {
            val marker = source.indexOf("mediaDefinitions", searchFrom)
            if (marker < 0) break
            val bracketStart = source.indexOf('[', marker)
            if (bracketStart < 0) break
            val arrayText = JsExtractor.extractBalanced(source, bracketStart, '[', ']')
            if (arrayText != null) {
                parseMediaDefinitionsInto(arrayText, found)
            }
            searchFrom = marker + "mediaDefinitions".length
        }

        // 2. Non-nested brace regex fallback (handles non-strict JS object literals)
        for (match in mediaDefRegex.findAll(source)) {
            val height = match.groupValues[1].toIntOrNull() ?: 0
            val format = match.groupValues[2].lowercase()
            val rawUrl = JsExtractor.unescapeJsString(match.groupValues[3]).trim()
            if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) continue
            addMediaDefinitionStream(found, height, format, rawUrl)
        }

        if (found.isNotEmpty()) {
            val allStreams = found.values.toList()
            val directStreams = allStreams.filterNot { isGetMediaEndpoint(it.url) }
            val effective = directStreams.ifEmpty { allStreams }
            return sortStreams(effective)
        }

        return fallbackM3u8Regex.findAll(source)
            .map { m ->
                val url = JsExtractor.unescapeJsString(m.groupValues[1]).trim()
                VideoStream(
                    quality = "auto",
                    label = "自动",
                    url = url,
                    isHls = true,
                    mimeTypeHint = "application/vnd.apple.mpegurl",
                )
            }
            .distinctBy { it.url }
            .toList()
    }

    fun isGetMediaEndpoint(url: String): Boolean =
        url.contains("/video/get_media", ignoreCase = true)

    /**
     * Parses the JSON array returned by `/video/get_media?...` into playable streams.
     */
    fun parseGetMediaJson(jsonText: String): List<VideoStream> {
        val found = LinkedHashMap<String, VideoStream>()
        parseMediaDefinitionsInto(jsonText, found)
        val direct = found.values.filterNot { isGetMediaEndpoint(it.url) }
        return sortStreams(direct)
    }

    private fun parseMediaDefinitionsInto(arrayText: String, target: LinkedHashMap<String, VideoStream>) {
        val arr = runCatching { json.parseToJsonElement(arrayText) as? JsonArray }.getOrNull() ?: return
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val rawUrl = (obj["videoUrl"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) continue
            val declaredFormat = (obj["format"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            val format = when {
                declaredFormat == "hls" || declaredFormat == "mp4" -> declaredFormat
                rawUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) -> "hls"
                else -> "mp4"
            }
            val height = (obj["height"] as? JsonPrimitive)?.intOrNull
                ?: (obj["quality"] as? JsonPrimitive)?.intOrNull
                ?: (obj["quality"] as? JsonPrimitive)?.contentOrNull?.removeSuffix("p")?.toIntOrNull()
                ?: 0
            addMediaDefinitionStream(target, height, format, rawUrl)
        }
    }

    private fun sortStreams(streams: List<VideoStream>): List<VideoStream> =
        streams.sortedWith(
            compareByDescending<VideoStream> { it.isHls }
                .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
        )

    private fun addMediaDefinitionStream(
        target: LinkedHashMap<String, VideoStream>,
        height: Int,
        format: String,
        url: String,
    ) {
        val isMp4 = format == "mp4"
        val label = when {
            isMp4 && height > 0 -> "${height}p MP4"
            isMp4 -> "MP4 原画"
            height > 0 -> "${height}p"
            else -> "自动"
        }
        val quality = when {
            isMp4 && height > 0 -> "${height}p-mp4"
            isMp4 -> "mp4"
            height > 0 -> "${height}p"
            else -> "auto"
        }
        target.putIfAbsent(
            label,
            VideoStream(
                quality = quality,
                label = label,
                url = url,
                isHls = !isMp4,
                mimeTypeHint = if (isMp4) "video/mp4" else "application/vnd.apple.mpegurl",
            ),
        )
    }

    fun extractSeekPreviewVttUrl(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): String? {
        val scripts = doc.select("script").map { it.data() }
        for (script in scripts) {
            val match = flashvarVttRegex.find(script) ?: continue
            val raw = JsExtractor.unescapeJsString(match.groupValues[1]).trim()
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, raw)
            if (resolved.isNotBlank()) return resolved
        }
        return null
    }

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String? = extractSeekPreviewVttUrl(doc, baseUrl),
    ): VideoDetail {
        val key = PornhubSitePlugin.extractViewKey(canonicalUrl) ?: canonicalUrl.substringAfter("viewkey=")
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(
            doc.selectFirst("h1.title span, h1.title")?.text().orEmpty(),
        ).ifBlank {
            HtmlUrlCleaner.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
        }.ifBlank { jsonLd?.title.orEmpty() }
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }
        val durationRaw = doc.selectFirst("meta[property=video:duration], meta[property=og:video:duration]")
            ?.attr("content").orEmpty()
            .ifBlank {
                doc.select("script").firstNotNullOfOrNull { script ->
                    flashvarDurationRegex.find(script.data())?.groupValues?.get(1)
                }.orEmpty()
            }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds

        val views = VideoSiteSupport.parseCount(
            doc.selectFirst("div.views span.count, .views .count, meta[itemprop=interactionCount]")
                ?.let { it.attr("content").ifBlank { it.text() } },
        ) ?: jsonLd?.views
        val rating = VideoSiteSupport.parseRatingStars(
            doc.selectFirst("span.percent, .ratingPercent, .votes-fav-wrap .percent")?.text(),
        )
        val likes = VideoSiteSupport.parseCount(
            doc.selectFirst("span.votesUp, .votesUp")?.text(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("meta[itemprop=uploadDate]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("div.videoInfo, .video-info-row .date, time")?.text()?.takeIf { it.isNotBlank() },
        ) ?: jsonLd?.uploadDate

        val detailScope = doc.select(
            ".video-detailed-info, .video-info-row, .pornstarsWrapper, .categoriesWrapper, .tagsWrapper, .video-action-tab, .userInfo",
        )
        val authors = parseDetailAuthors(detailScope, doc, baseUrl)
        val categories = parseDetailCategories(detailScope, doc, baseUrl)
        val tags = parseDetailTags(detailScope, doc, baseUrl)
        val comments = parseDetailComments(doc, baseUrl)

        val related = parseCards(doc, baseUrl).filter { it.id != key }
        val downloadStreams = streams.filterNot { it.isHls }

        val item = MediaItem(
            siteId = SiteId.PORNHUB,
            id = key,
            url = canonicalUrl,
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "视频 $key" },
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, poster),
            durationSeconds = durationSeconds,
            views = views,
            likes = likes,
            rating = rating,
            dateLabel = dateLabel,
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
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }

    private fun parseDetailAuthors(
        detailScope: org.jsoup.select.Elements,
        doc: Document,
        baseUrl: String,
    ): List<AuthorRef> {
        val authorLinks = detailScope.select(
            "a[href*='/pornstar/'], a[href*='/model/'], a[href*='/channels/'], a[href*='/users/']",
        ).ifEmpty {
            doc.select("a[href*='/pornstar/'], a[href*='/model/'], a[href*='/channels/'], a[href*='/users/']")
        }
        return authorLinks.mapNotNull { a ->
            val rawHref = a.attr("href")
            val absUrl = VideoSiteSupport.resolveAbsolute(baseUrl, rawHref)
            val uri = UrlSanitizer.parseUriOrNull(absUrl) ?: return@mapNotNull null
            val segments = VideoSiteSupport.pathSegments(uri)
            val typeSegment = segments.getOrNull(0)?.lowercase(Locale.ROOT) ?: return@mapNotNull null
            if (typeSegment !in AUTHOR_PATH_TYPES) return@mapNotNull null
            val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (label.isBlank()) return@mapNotNull null
            val avatar = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                a.selectFirst("img")?.let { it.attr("data-src").ifBlank { it.attr("src") } },
            )
            AuthorRef(
                id = slug,
                name = label,
                role = "performer",
                url = "${baseUrl.trimEnd('/')}/$typeSegment/$slug",
                avatarUrl = avatar,
            )
        }.distinctBy { it.id }.take(12)
    }

    private fun parseDetailCategories(
        detailScope: org.jsoup.select.Elements,
        doc: Document,
        baseUrl: String,
    ): List<TagRef> {
        val categoryLinks = detailScope.select("a[href*=categories/], a[href*=video?c=]")
            .ifEmpty { doc.select("a[href*=categories/], a[href*=video?c=]") }
        return categoryLinks.mapNotNull { a ->
            val href = a.attr("href")
            val slug = href.substringAfter("categories/", href.substringAfter("c=", ""))
                .substringBefore('&')
                .substringBefore('?')
                .trimEnd('/')
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (slug.isBlank() || label.isBlank()) return@mapNotNull null
            TagRef(
                slug = slug,
                label = label,
                namespace = "category",
                url = VideoSiteSupport.resolveAbsolute(baseUrl, href),
            )
        }.distinctBy { it.slug }.take(16)
    }

    private fun parseDetailTags(
        detailScope: org.jsoup.select.Elements,
        doc: Document,
        baseUrl: String,
    ): List<TagRef> {
        val tagLinks = detailScope.select("a[href*=tags/]")
            .ifEmpty { doc.select("a[href*=tags/]") }
        return tagLinks.mapNotNull { a ->
            val href = a.attr("href")
            val slug = href.substringAfter("tags/").substringBefore('?').substringBefore('#').trimEnd('/')
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (slug.isBlank() || label.isBlank()) return@mapNotNull null
            TagRef(
                slug = slug,
                label = label,
                url = VideoSiteSupport.resolveAbsolute(baseUrl, href),
            )
        }.distinctBy { it.slug }.take(16)
    }

    private fun parseDetailComments(doc: Document, baseUrl: String): List<CommentItem> =
        doc.select("#cmtContent .commentBlock, .commentBlock").mapIndexedNotNull { idx, block ->
            val author = HtmlUrlCleaner.cleanText(
                block.selectFirst(".usernameLink, .usernameWrap a, .userName")?.text().orEmpty(),
            )
            val body = HtmlUrlCleaner.cleanText(
                block.selectFirst(".commentMessage span, .commentMessage")?.text().orEmpty(),
            )
            if (body.isBlank()) return@mapIndexedNotNull null
            val time = HtmlUrlCleaner.cleanText(block.selectFirst(".date, .commentDate")?.text().orEmpty())
            val avatar = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                block.selectFirst("img.avatar, .avatarTrigger img, img")?.let {
                    it.attr("data-src").ifBlank { it.attr("src") }
                },
            )
            val commentLikes = VideoSiteSupport.parseCount(
                block.selectFirst(".voteTotal, .likes")?.text(),
            )?.toInt()
            CommentItem(
                id = block.attr("data-comment-id").ifBlank { block.id().ifBlank { "phc-$idx" } },
                author = author.ifBlank { "用户" },
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
                likes = commentLikes,
            )
        }.take(100)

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
