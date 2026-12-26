package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.pageUriOrNull
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal val AUTHOR_PATH_TYPES: Set<String> = setOf("pornstar", "model", "channels", "users")

internal object PornhubCardParsers {
    private val viewKeyRegex = Regex("^[0-9a-z]{8,24}$", RegexOption.IGNORE_CASE)
    private val hrefViewKeyRegex = Regex("viewkey=([0-9a-z]+)", RegexOption.IGNORE_CASE)

    /**
     * Dual DOM parsing: tries desktop `li.pcVideoListItem` first, then falls back to mobile
     * `li[data-video-vkey]` layout seamlessly.
     */
    fun parseCards(doc: Document, baseUrl: String = PornhubSitePlugin.BASE_URL): List<MediaItem> {
        val scope = resultScope(doc)
        val desktop = scope.select("li.pcVideoListItem, div.pcVideoListItem")
            .mapNotNull { parseDesktopCard(it, baseUrl) }
            .distinctBy { it.id }
        if (desktop.isNotEmpty()) return desktop
        return scope.select("li[data-video-vkey], div[data-video-vkey], li.videoblock, li.playlistRedesign__video")
            .mapNotNull { parseMobileCard(it, baseUrl) }
            .distinctBy { it.id }
    }

    /** Keep listing cards inside the main results container so empty pages do not scrape recommendation shelves. */
    private fun resultScope(doc: Document): Element =
        doc.selectFirst("#videoSearchResult, .searchResults, .search-result, #videoCategorySection, #mostRecentVideoSection, #playListSection.playlistRedesign__list")
            ?: doc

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
        return cardAuthor(name, anchor.attr("href"), baseUrl)
    }

    internal fun cardAuthor(name: String, href: String, baseUrl: String): AuthorRef {
        val absUrl = VideoSiteSupport.resolveAbsolute(baseUrl, href)
        val uri = PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(absUrl)
            ?: UrlSanitizer.parseUriOrNull(absUrl)?.takeIf { absUrl.startsWith(baseUrl.trimEnd('/') + "/") }
        val segments = uri?.let { VideoSiteSupport.pathSegments(it) }.orEmpty()
        val typeSegment = segments.getOrNull(0)?.lowercase(Locale.ROOT)
        val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && typeSegment in AUTHOR_PATH_TYPES }
            ?: name.lowercase(Locale.ROOT)
        val canonicalAuthorUrl = if (typeSegment != null && typeSegment in AUTHOR_PATH_TYPES && segments.size >= 2) {
            "${baseUrl.trimEnd('/')}/$typeSegment/${HtmlUrlCleaner.encodePathSegment(slug)}"
        } else {
            absUrl.takeIf { PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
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
            extra = item.videoLabels {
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
            extra = item.videoLabels {
                if (ratingLabel.isNotBlank()) put("ratingLabel", ratingLabel)
            },
        )
    }
}
