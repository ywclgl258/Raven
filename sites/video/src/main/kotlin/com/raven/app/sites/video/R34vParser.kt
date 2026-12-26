package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.SitePageParser
import org.jsoup.nodes.Element

internal fun Element?.r34vCleanText(): String = HtmlUrlCleaner.cleanText(this?.text().orEmpty())

/**
 * Pure HTML/DOM/flashvars parsers for Rule34Video (`rule34video.com`) feeds.
 */
internal object R34vParser {
    private val emptyMarkers = listOf(
        "no videos found", "no results", "nothing found", "沒有找到", "没有找到", "找不到", "暫無", "暂无",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(118, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("data-video-card-id", ignoreCase = true) ||
            html.contains("class=\"thumbs", ignoreCase = true) ||
            html.contains("list-videos", ignoreCase = true) ||
            html.contains("empty-content", ignoreCase = true) ||
            html.contains("custom_list_videos", ignoreCase = true) ||
            html.contains("list_categories_", ignoreCase = true) ||
            html.contains("list_tags_", ignoreCase = true) ||
            html.contains("list_models_", ignoreCase = true) ||
            html.contains("list_channels_", ignoreCase = true) ||
            html.contains("cs-row", ignoreCase = true) ||
            html.contains("Top Artists", ignoreCase = true) ||
            html.contains("fs-pager", ignoreCase = true) ||
            html.contains("page-of", ignoreCase = true) ||
            html.contains("/top-characters/", ignoreCase = true) ||
            html.contains("/top-model/", ignoreCase = true) ||
            html.contains("/models/", ignoreCase = true) ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun extractThumb(img: Element?, baseUrl: String): String {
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
            val id = R34vModels.videoIdRegex.find(url)?.groupValues?.get(1) ?: return@mapNotNull null
            val img = item.selectFirst("img.thumb, img")
            val title = listOf(
                item.selectFirst(".thumb_title").r34vCleanText(),
                HtmlUrlCleaner.cleanText(img?.attr("alt").orEmpty()),
                HtmlUrlCleaner.cleanText(anchor.attr("title")),
            ).firstOrNull { it.isNotBlank() }.orEmpty()
            val durationLabel = item.selectFirst(".time").r34vCleanText()
            val viewsLabel = item.selectFirst(".video-views-count").r34vCleanText()
            val ratingLabel = item.selectFirst(".video-card-meta__rating, .rating").r34vCleanText()
            val dateLabel = VideoSiteSupport.extractDateLabel(
                item.selectFirst(".added, .date, .video-card-meta__date, time")?.text(),
            )
            val badge = item.selectFirst(".futa").r34vCleanText()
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
                extra = item.videoLabels {
                    if (badge.isNotBlank()) putVideoBadge(badge)
                    if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
                },
            )
        }.distinctBy { it.id }
    }

    val feedParser = SitePageParser(152)

    fun parseFeed(
        html: String,
        request: FeedRequest,
        baseUrl: String = R34vSitePlugin.BASE_URL,
        fromCache: Boolean = false,
        frame: ByteArray? = null,
    ): FeedPage {
        val page = parseNativeFeed(html, baseUrl, frame)
        val current = page.page ?: request.page.coerceAtLeast(1)
        val total = if (request.isR34vRecommendation) 1 else maxOf(current, page.lastPage ?: current)
        return FeedPage(
            items = page.items,
            nextPage = (current + 1).takeIf { current < total },
            hasMore = current < total,
            totalPages = total,
            title = page.heading,
            fromCache = fromCache,
        )
    }

    private fun parseNativeFeed(html: String, baseUrl: String, frame: ByteArray?): VideoListingPage {
        // The shared listing decoder discards header-only frames.
        val page = feedParser.decode(html, frame) {
            val current = int().takeIf { it >= 0 }
            val last = int().takeIf { it >= 0 }
            val heading = text().ifBlank { null }
            val hasCards = hasRemaining()
            val items = PublicVideoListing.R34v.readCards(this, baseUrl)
            if (hasCards && items.isEmpty()) {
                throw SiteException.ParseError("列表结构已变化：没有可识别的视频链接", siteId = SiteId.R34V)
            }
            VideoListingPage(items, current, last, heading)
        }
        if (page == null) throw SiteException.ParseError(
            "列表页结构无法识别，可能触发站点限流或站点已改版，建议切换代理路线/节点后重试",
            siteId = SiteId.R34V,
        )
        return page
    }

    fun extractFlashvars(scripts: List<String>): Map<String, String> {
        for (script in scripts) {
            val block = JsExtractor.extractBraceObject(script, "flashvars") ?: continue
            val inner = block.removePrefix("{").removeSuffix("}")
            if (inner.isEmpty()) continue
            val fields = checkNotNull(RustParsers.parseText(112, inner) {
                buildMap<String, String> {
                    while (hasRemaining()) put(text(), JsExtractor.unescapeJsString(text()))
                }
            }) { "Rust op 112 unavailable" }
            if (fields.isNotEmpty()) return fields
        }
        return emptyMap()
    }

    fun parseDetail(
        html: String,
        fallbackUrl: String,
        baseUrl: String = R34vSitePlugin.BASE_URL,
    ): VideoDetail = R34vDetailParser.parseDetail(html, fallbackUrl, baseUrl)
}
