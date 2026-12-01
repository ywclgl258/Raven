package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML/DOM/flashvars parsers for Rule34Video (`rule34video.com`) feeds and detail pages.
 */
internal object R34vParser {
    private val videoIdRegex = Regex("/video/(\\d+)/?")
    private val pageOfRegex = Regex("Page\\s+([\\d,]+)\\s+of\\s+([\\d,]+)")
    private val pathPageRegex = Regex("/(\\d+)/?(?:\\?.*)?$")
    private val groupLinkRegex = Regex("/(characters|categories|models|tags|channels)/([^/?#]+)/?")
    private val durationClockRegex = Regex("\\d+:\\d{2}(:\\d{2})?")
    private val downloadQualityRegex = Regex("(\\d{3,4})p?\\.mp4", RegexOption.IGNORE_CASE)
    private val qualityTextRegex = Regex("\\d{3,4}p", RegexOption.IGNORE_CASE)
    private val flashvarFieldRegex = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*:\s*(['"])((?:\\.|(?!\2).)*)\2""")
    private val viewsTextRegex = Regex("([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)\\s*(?:views|次)", RegexOption.IGNORE_CASE)

    private fun Element?.cleanText(): String = HtmlUrlCleaner.cleanText(this?.text().orEmpty())

    private fun extractThumb(img: Element?, baseUrl: String): String {
        if (img == null) return ""
        val raw = listOf(
            img.attr("data-rd-src"),
            img.attr("src"),
            img.attr("data-rd-jpg"),
            img.attr("data-src"),
        ).firstOrNull { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
        return VideoSiteSupport.resolveAbsolute(baseUrl, raw)
    }

    private fun feedScope(doc: Element): Element =
        doc.selectFirst("#custom_list_videos_latest_videos_list_items, .thumbs[id], .thumbs") ?: doc

    fun parseCards(rootContainer: Element, baseUrl: String = R34vSitePlugin.BASE_URL): List<MediaItem> {
        val root = feedScope(rootContainer)
        val elements = root.select("div[data-video-card-id]").ifEmpty { root.select("div.item.thumb") }
        return elements.mapNotNull { item ->
            val anchor = item.selectFirst("a.th, a[href*=/video/]") ?: return@mapNotNull null
            val url = VideoSiteSupport.resolveAbsolute(baseUrl, anchor.attr("href"))
            val id = videoIdRegex.find(url)?.groupValues?.get(1) ?: return@mapNotNull null
            val img = item.selectFirst("img.thumb, img")
            val title = listOf(
                item.selectFirst(".thumb_title").cleanText(),
                HtmlUrlCleaner.cleanText(img?.attr("alt").orEmpty()),
                HtmlUrlCleaner.cleanText(anchor.attr("title")),
            ).firstOrNull { it.isNotBlank() }.orEmpty()
            val durationLabel = item.selectFirst(".time").cleanText()
            val viewsLabel = item.selectFirst(".video-views-count").cleanText()
            val ratingLabel = item.selectFirst(".video-card-meta__rating, .rating").cleanText()
            val dateLabel = VideoSiteSupport.extractDateLabel(
                item.selectFirst(".added, .date, .video-card-meta__date, time")?.text(),
            )
            val badge = item.selectFirst(".futa").cleanText()
            val preview = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                item.selectFirst("[data-preview]")?.attr("data-preview"),
            )
            val badgeTags = if (badge.isNotBlank()) {
                listOf(TagRef(slug = badge.lowercase(), label = badge))
            } else {
                emptyList()
            }
            MediaItem(
                siteId = SiteId.R34V,
                id = id,
                url = url,
                kind = MediaKind.VIDEO,
                title = title.ifBlank { "Video $id" },
                coverUrl = extractThumb(img, baseUrl),
                durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel),
                views = VideoSiteSupport.parseCount(viewsLabel),
                rating = VideoSiteSupport.parseRatingStars(ratingLabel),
                dateLabel = dateLabel,
                previewUrl = preview.ifBlank { null },
                tags = badgeTags,
                extra = buildMap {
                    if (badge.isNotBlank()) put("badge", badge)
                    if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
                },
            )
        }.distinctBy { it.id }
    }

    fun parseFeed(
        html: String,
        request: FeedRequest,
        baseUrl: String = R34vSitePlugin.BASE_URL,
        fromCache: Boolean = false,
    ): FeedPage {
        val doc = Jsoup.parse(html, baseUrl)
        val videos = parseCards(doc, baseUrl)
        if (videos.isEmpty() && doc.selectFirst(".thumbs") == null) {
            throw SiteException.ParseError("列表页结构无法识别，可能触发站点限流或站点已改版，建议切换代理路线/节点后重试", siteId = SiteId.R34V)
        }
        if (videos.isEmpty() && feedScope(doc).select("div.item").isNotEmpty()) {
            throw SiteException.ParseError("列表结构已变化：没有可识别的视频链接", siteId = SiteId.R34V)
        }
        val pager = doc.select("button.page-of, [data-rd-jump], nav.fs-pager button")
            .firstNotNullOfOrNull { pageOfRegex.find(it.text()) }
        val current = pager?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: request.page.coerceAtLeast(1)
        val total = pager?.groupValues?.get(2)?.replace(",", "")?.toIntOrNull()
            ?: doc.select("nav a[data-page], .pagination a, .fs-pager a").mapNotNull { a ->
                a.attr("data-page").toIntOrNull()
                    ?: pathPageRegex.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            }.maxOrNull()
            ?: current
        val safeTotal = total.coerceAtLeast(current)
        val hasMore = current < safeTotal
        return FeedPage(
            items = videos,
            nextPage = if (hasMore) current + 1 else null,
            hasMore = hasMore,
            totalPages = safeTotal,
            title = doc.selectFirst("h1").cleanText().ifBlank { null },
            fromCache = fromCache,
        )
    }

    fun extractFlashvars(scripts: List<String>): Map<String, String> {
        for (script in scripts) {
            val block = JsExtractor.extractBraceObject(script, "flashvars") ?: continue
            val inner = block.removePrefix("{").removeSuffix("}")
            val fields = flashvarFieldRegex.findAll(inner).associate { m ->
                m.groupValues[1] to JsExtractor.unescapeJsString(m.groupValues[3])
            }
            if (fields.isNotEmpty()) return fields
        }
        return emptyMap()
    }

    private data class R34vTaxonomy(
        val tags: List<TagRef>,
        val characters: List<TagRef>,
        val categories: List<TagRef>,
        val authors: List<AuthorRef>,
    )

    fun parseDetail(
        html: String,
        fallbackUrl: String,
        baseUrl: String = R34vSitePlugin.BASE_URL,
    ): VideoDetail {
        val doc = Jsoup.parse(html, baseUrl)
        val fv = extractFlashvars(doc.select("script").map { it.data() })
        val id = fv["video_id"].orEmpty().ifBlank {
            videoIdRegex.find(fallbackUrl)?.groupValues?.get(1).orEmpty()
        }
        if (id.isBlank()) {
            throw SiteException.ParseError("详情页无法识别：缺少视频 ID", siteId = SiteId.R34V)
        }
        val streams = parseDetailStreams(fv, baseUrl)
        if (streams.isEmpty()) {
            throw SiteException.ParseError("详情页没有播放地址，可能触发站点限流、需要登录或站点已改版，建议切换代理路线/节点后重试", siteId = SiteId.R34V)
        }

        val taxonomy = parseDetailTaxonomy(doc, baseUrl)
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val canonical = doc.selectFirst("link[rel=canonical]")?.attr("href").orEmpty()
            .ifBlank { doc.selectFirst("meta[property=og:url]")?.attr("content").orEmpty() }
            .ifBlank { fallbackUrl }
            .let { VideoSiteSupport.resolveAbsolute(baseUrl, it).ifBlank { fallbackUrl } }

        val infoSpans = doc.select("span.item_info").map { it.cleanText() }.filter { it.isNotBlank() }
        val durationLabel = infoSpans.firstOrNull { durationClockRegex.matches(it) }
            ?: fv["video_duration"].orEmpty()
            .ifBlank { doc.selectFirst("meta[itemprop=duration]")?.attr("content").orEmpty() }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel) ?: jsonLd?.durationSeconds

        val views = VideoSiteSupport.parseCount(
            doc.selectFirst(".video-views-count, .views-count, meta[itemprop=interactionCount]")
                ?.let { it.attr("content").ifBlank { it.text() } },
        ) ?: infoSpans.firstNotNullOfOrNull { span ->
            viewsTextRegex.find(span)?.groupValues?.get(1)?.let(VideoSiteSupport::parseCount)
        } ?: jsonLd?.views

        val rating = VideoSiteSupport.parseRatingStars(
            doc.selectFirst(".voters, .rating, .video-card-meta__rating")?.text(),
        )
        val likes = VideoSiteSupport.parseCount(
            doc.selectFirst(".btn_like .count, .likes-count, .fav-count")?.text(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("meta[itemprop=uploadDate]")?.attr("content")
                ?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst(".vp-date, time")?.text()?.takeIf { it.isNotBlank() }
                ?: infoSpans.firstOrNull { !durationClockRegex.matches(it) && VideoSiteSupport.extractDateLabel(it) != null },
        ) ?: jsonLd?.uploadDate

        val seekPreviewVttUrl = listOf("vtt_url", "thumbnails_vtt", "timeline_vtt", "preview_vtt")
            .firstNotNullOfOrNull { key ->
                fv[key]?.takeIf { it.substringBefore('?').endsWith(".vtt", ignoreCase = true) }
            }
            ?.let { VideoSiteSupport.resolveAbsolute(baseUrl, it) }
            ?.ifBlank { null }

        val description = doc.selectFirst(".vp-desc, .js-vp-desc")?.wholeText()?.trim().orEmpty()
            .ifBlank { jsonLd?.description.orEmpty() }
        val relatedContainer = doc.selectFirst("#custom_list_videos_related_videos_items")
        val related = if (relatedContainer != null) {
            parseCards(Jsoup.parse("<div class='thumbs'>${relatedContainer.html()}</div>", baseUrl), baseUrl)
                .filter { it.id != id }
        } else {
            emptyList()
        }

        val comments = parseDetailComments(doc, baseUrl)
        val downloadStreams = parseDownloadStreams(doc, baseUrl)
        val title = doc.selectFirst("h1").cleanText()
            .ifBlank { HtmlUrlCleaner.cleanText(fv["video_title"].orEmpty()) }
            .ifBlank { jsonLd?.title.orEmpty() }
            .ifBlank { "Video $id" }
        val coverUrl = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            fv["preview_url"]?.takeIf { it.isNotBlank() } ?: jsonLd?.thumbnailUrl,
        )

        val item = MediaItem(
            siteId = SiteId.R34V,
            id = id,
            url = canonical,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = coverUrl,
            durationSeconds = durationSeconds,
            views = views,
            likes = likes,
            rating = rating,
            dateLabel = dateLabel,
            author = taxonomy.authors.firstOrNull(),
            tags = taxonomy.tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            downloadStreams = downloadStreams,
            tags = taxonomy.tags,
            authors = taxonomy.authors,
            characters = taxonomy.characters,
            categories = taxonomy.categories,
            comments = comments,
            related = related,
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }

    private fun parseDetailStreams(fv: Map<String, String>, baseUrl: String): List<VideoStream> {
        val streamKeys = listOf("video_url", "video_alt_url", "video_alt_url2", "video_alt_url3", "video_alt_url4")
        return streamKeys.mapNotNull { key ->
            val rawUrl = fv[key]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, rawUrl)
            if (resolved.isBlank()) return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(fv["${key}_text"].orEmpty()).ifBlank { "原画" }
            val isHls = resolved.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            VideoStream(
                quality = label,
                label = label,
                url = resolved,
                isHls = isHls,
                mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
            )
        }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
    }

    private fun parseDetailTaxonomy(doc: Document, baseUrl: String): R34vTaxonomy {
        val tags = mutableListOf<TagRef>()
        val characters = mutableListOf<TagRef>()
        val categories = mutableListOf<TagRef>()
        val authors = mutableListOf<AuthorRef>()

        val headingNames = mapOf(
            "characters" to "characters",
            "categories" to "categories",
            "channel" to "channels",
            "channels" to "channels",
            "artists" to "artists",
            "artist" to "artists",
            "tags" to "tags",
        )
        for (heading in doc.select(".vp-group__title")) {
            val bucket = headingNames[heading.text().lowercase().trim()] ?: continue
            var next = heading.nextElementSibling()
            while (next != null && !next.hasClass("vp-group__title")) {
                val links = next.select("a[href]").toMutableList()
                if (next.tagName() == "a") links.add(next)
                for (a in links) {
                    val m = groupLinkRegex.find(a.attr("href")) ?: continue
                    addTaxonomyLink(bucket, m.groupValues[2], a, baseUrl, tags, characters, categories, authors)
                }
                next = next.nextElementSibling()
            }
        }

        if (tags.isEmpty() && categories.isEmpty() && authors.isEmpty() && characters.isEmpty()) {
            populateFallbackTaxonomy(doc, baseUrl, tags, categories, authors)
        }
        return R34vTaxonomy(tags = tags, characters = characters, categories = categories, authors = authors)
    }

    private fun addTaxonomyLink(
        bucket: String,
        slug: String,
        anchor: Element,
        baseUrl: String,
        tags: MutableList<TagRef>,
        characters: MutableList<TagRef>,
        categories: MutableList<TagRef>,
        authors: MutableList<AuthorRef>,
    ) {
        val label = anchor.cleanText().ifBlank { slug.replace('-', ' ') }
        val resolved = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            anchor.attr("href").replace("/characters/", "/tags/"),
        )
        when (bucket) {
            "characters" -> if (characters.none { it.slug == slug }) {
                characters.add(TagRef(slug = slug, label = label, namespace = "character", url = resolved))
            }
            "categories" -> if (categories.none { it.slug == slug }) {
                categories.add(TagRef(slug = slug, label = label, namespace = "category", url = resolved))
            }
            "channels" -> if (categories.none { it.slug == slug && it.namespace == "channel" }) {
                categories.add(TagRef(slug = slug, label = label, namespace = "channel", url = resolved))
            }
            "artists" -> if (authors.none { it.id == slug }) {
                authors.add(AuthorRef(id = slug, name = label, role = "artist", url = resolved))
            }
            "tags" -> if (tags.none { it.slug == slug }) {
                tags.add(TagRef(slug = slug, label = label, url = resolved))
            }
        }
    }

    private fun populateFallbackTaxonomy(
        doc: Document,
        baseUrl: String,
        tags: MutableList<TagRef>,
        categories: MutableList<TagRef>,
        authors: MutableList<AuthorRef>,
    ) {
        for (a in doc.select("[data-suggest-type=tag] a[href*=/tags/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && tags.none { it.slug == slug }) {
                tags.add(
                    TagRef(
                        slug = slug,
                        label = a.cleanText().ifBlank { slug },
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
        for (a in doc.select("[data-suggest-type=category] a[href*=/categories/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && categories.none { it.slug == slug }) {
                categories.add(
                    TagRef(
                        slug = slug,
                        label = a.cleanText().ifBlank { slug },
                        namespace = "category",
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
        for (a in doc.select("[data-suggest-type=model] a[href*=/models/]")) {
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isNotBlank() && authors.none { it.id == slug }) {
                authors.add(
                    AuthorRef(
                        id = slug,
                        name = a.cleanText().ifBlank { slug },
                        role = "artist",
                        url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    ),
                )
            }
        }
    }

    private fun parseDetailComments(doc: Document, baseUrl: String): List<CommentItem> =
        doc.select("#tab_comments .comment_item, #tab_comments .comment-item, #tab_comments .comment")
            .mapIndexedNotNull { idx, item ->
                val author = item.selectFirst("a[href*=/members/], .comment_author, .author").cleanText()
                val body = item.selectFirst(".comment_text, .comment-text, .text, .message").cleanText()
                if (author.isBlank() || body.isBlank()) return@mapIndexedNotNull null
                val timestamp = item.selectFirst(".comment_date, .date, time").cleanText()
                val avatar = extractThumb(item.selectFirst("img.avatar, .comment_avatar img, img"), baseUrl)
                val commentLikes = VideoSiteSupport.parseCount(
                    item.selectFirst(".comment_likes, .rating, .likes")?.text(),
                )?.toInt()
                CommentItem(
                    id = item.attr("data-comment-id").ifBlank { "c-$idx" },
                    author = author,
                    body = body,
                    timestampLabel = timestamp,
                    avatarUrl = avatar,
                    likes = commentLikes,
                )
            }.take(100)

    private fun parseDownloadStreams(doc: Document, baseUrl: String): List<VideoStream> =
        doc.select("a[href*=download=true]").mapNotNull { a ->
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href"))
            if (resolved.isBlank()) return@mapNotNull null
            val label = downloadQualityRegex.find(a.attr("href"))?.groupValues?.get(1)?.let { "${it}p" }
                ?: qualityTextRegex.find(a.text())?.value
                ?: "原画"
            VideoStream(
                quality = label,
                label = label,
                url = resolved,
                isHls = false,
                mimeTypeHint = "video/mp4",
            )
        }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
}
