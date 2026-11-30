package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Parses the public listing markup recorded in NEXT_PHASE_EXECUTION_PLAN.md §3.1. */
internal object CosersloveParser {
    const val HOST = "coserslove.com"
    const val MEDIA_HOST = "img.coserslove.com"
    const val ORIGIN = "https://$HOST"

    private const val GRID_SELECTOR = "div.masonry-grid"
    private const val CARD_SELECTOR = "$GRID_SELECTOR article.masonry-item"
    private const val ALBUM_LINK_SELECTOR = "a[href^=/album/]"
    private const val PAGINATION_LINK_SELECTOR = "nav[aria-label=Pagination] a[href]"

    private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    private val uuid = Regex(UUID_PATTERN)
    private val albumPath = Regex("/album/($UUID_PATTERN)/?")
    private val coserOnclickPath = Regex("/coser/($UUID_PATTERN)")
    private val coverPath = Regex("/pic/($UUID_PATTERN)/$UUID_PATTERN/md\\.avif")
    private val pagePath = Regex("/page/([1-9][0-9]*)/?")
    private val aspectClassRegex = Regex("\\baspect-\\[(\\d+(?:\\.\\d+)?)/(\\d+(?:\\.\\d+)?)\\]")

    fun isUuid(id: String): Boolean = uuid.matches(id)

    fun pageNumber(path: String): Int? = pagePath.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()

    fun parseListing(
        document: Document,
        descriptor: SiteDescriptor,
        page: Int,
        isHomeArchive: Boolean,
        fromCache: Boolean,
    ): FeedPage {
        val cards = document.select(CARD_SELECTOR)
        val items = cards.mapNotNull { parseCard(it, descriptor) }.distinctBy { it.id }
        if (document.selectFirst(GRID_SELECTOR) == null || (cards.isNotEmpty() && items.isEmpty())) {
            throw SiteException.ParseError("Cosers爱 未返回可识别的图集列表", descriptor.id)
        }
        val totalPages = if (isHomeArchive) {
            document.select(PAGINATION_LINK_SELECTOR)
                .mapNotNull { pagerPage(it.attr("href")) }
                .maxOrNull()
                ?.coerceAtLeast(page)
        } else {
            null
        }
        val nextPage = if (totalPages != null && page < totalPages) page + 1 else null
        return FeedPage(
            items = items,
            nextPage = nextPage,
            hasMore = nextPage != null,
            totalPages = totalPages,
            fromCache = fromCache,
        )
    }

    private fun parseCard(card: Element, descriptor: SiteDescriptor): MediaItem? {
        val albumId = card.select(ALBUM_LINK_SELECTOR).firstNotNullOfOrNull { link ->
            val path = GalleryUrlUtils.parseUri(link.attr("href"))?.rawPath.orEmpty()
            albumPath.matchEntire(path)?.groupValues?.get(1)?.lowercase()
        } ?: return null
        val cover = card.select("img[src]").firstNotNullOfOrNull { image ->
            coverUrl(image.attr("src"), albumId)?.let { image to it }
        }
        val title = HtmlUrlCleaner.cleanText(card.selectFirst("h3")?.text().orEmpty()).ifBlank {
            HtmlUrlCleaner.cleanText(cover?.first?.attr("alt").orEmpty()).ifBlank {
                HtmlUrlCleaner.cleanText(card.selectFirst("img[alt]")?.attr("alt").orEmpty())
            }
        }
        if (title.isBlank()) return null

        val author = extractCardCoser(card)
        val videoCount = extractCardVideoCount(card)
        val pageCount = extractCardPhotoCount(card)
        val aspectRatio = GalleryUrlUtils.extractAspectRatio(cover?.first) ?: extractAspectClassRatio(card)
        val extra = if (videoCount != null) mapOf("videoCount" to videoCount.toString()) else emptyMap()

        return MediaItem(
            siteId = descriptor.id,
            id = albumId,
            url = "$ORIGIN/album/$albumId",
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = cover?.second.orEmpty(),
            coverAspectRatio = aspectRatio,
            pageCount = pageCount,
            author = author,
            extra = extra,
        )
    }

    private fun extractCardCoser(card: Element): AuthorRef? {
        val button = card.selectFirst("button[onclick*=/coser/]") ?: return null
        val coserId = coserOnclickPath.find(button.attr("onclick"))?.groupValues?.get(1)?.lowercase()
            ?: return null
        val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
        if (name.isBlank()) return null
        return AuthorRef(
            id = coserId,
            name = name,
            role = "cosplayer",
            url = "$ORIGIN/coser/$coserId",
        )
    }

    private fun extractCardVideoCount(card: Element): Int? {
        val badge = card.selectFirst("div[class*=group/video]") ?: return null
        return badge.selectFirst("span")?.text()?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun extractCardPhotoCount(card: Element): Int? =
        card.select("span").firstNotNullOfOrNull { span ->
            if (span.closest("div[class*=group/video]") != null) return@firstNotNullOfOrNull null
            if (span.selectFirst("svg") == null) return@firstNotNullOfOrNull null
            span.ownText().trim().toIntOrNull()?.takeIf { it > 0 }
                ?: span.text().trim().toIntOrNull()?.takeIf { it > 0 }
        }

    private fun extractAspectClassRatio(card: Element): Float? {
        for (el in card.select("div[class*=aspect-]")) {
            val match = aspectClassRegex.find(el.className()) ?: continue
            val w = match.groupValues[1].toFloatOrNull() ?: continue
            val h = match.groupValues[2].toFloatOrNull() ?: continue
            if (w > 0f && h > 0f) return w / h
        }
        return null
    }

    private fun coverUrl(raw: String, albumId: String): String? {
        val uri = GalleryUrlUtils.parseUri(raw) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals(MEDIA_HOST, ignoreCase = true) ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)
        ) return null
        val match = coverPath.matchEntire(uri.rawPath.orEmpty()) ?: return null
        if (!match.groupValues[1].equals(albumId, ignoreCase = true)) return null
        return "https://$MEDIA_HOST${uri.rawPath}"
    }

    private fun pagerPage(raw: String): Int? {
        val url = GalleryUrlUtils.resolveAbsoluteUrl(raw, "$ORIGIN/") ?: return null
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals(HOST, ignoreCase = true) ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        return pageNumber(uri.rawPath.orEmpty())
    }
}
