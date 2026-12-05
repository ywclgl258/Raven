package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Listing cards and pagination for CosersLove. */
internal object CosersloveListingParser {

    fun parseListing(
        document: Document,
        descriptor: SiteDescriptor,
        page: Int,
        expectedBasePath: String,
        fromCache: Boolean,
        allowEmptyMainSearch: Boolean = false,
        title: String? = null,
    ): FeedPage {
        val grid = document.selectFirst(CosersloveSite.GRID_SELECTOR)
        val primaryCards = if (grid != null) document.select(CosersloveSite.CARD_SELECTOR) else emptyList()
        val cards = if (primaryCards.isNotEmpty()) primaryCards else document.select(CosersloveSite.FALLBACK_CARD_SELECTOR)
        val items = cards.mapNotNull { parseCard(it, descriptor) }.distinctBy { it.id }

        val validContainer = grid != null || items.isNotEmpty() ||
            (allowEmptyMainSearch && CosersloveSite.looksLikeEmptyListing(document))
        if (!validContainer || (cards.isNotEmpty() && items.isEmpty())) {
            throw SiteException.ParseError("Cosers爱 未返回可识别的图集列表", descriptor.id)
        }

        val totalPages = parseTotalPages(document, expectedBasePath, page)
        val nextPage = if (totalPages != null && page < totalPages) page + 1 else null
        return FeedPage(
            items = items,
            nextPage = nextPage,
            hasMore = nextPage != null,
            totalPages = totalPages,
            title = title,
            fromCache = fromCache,
        )
    }

    fun parseCard(card: Element, descriptor: SiteDescriptor): MediaItem? {
        val albumId = card.select(CosersloveSite.ALBUM_LINK_SELECTOR).firstNotNullOfOrNull { link ->
            val path = GalleryUrlUtils.parseUri(link.attr("href"))?.rawPath.orEmpty()
            CosersloveSite.extractAlbumIdFromPath(path)
        } ?: return null
        val cover = card.select("img").firstNotNullOfOrNull { image ->
            val src = image.attr("src").ifBlank { image.attr("data-src") }
            CosersloveSite.normalizeAlbumPicUrl(src, albumId)?.let { image to it.url }
        }
        val title = HtmlUrlCleaner.cleanText(card.selectFirst("h3, h2")?.text().orEmpty()).ifBlank {
            HtmlUrlCleaner.cleanText(cover?.first?.attr("alt").orEmpty()).ifBlank {
                HtmlUrlCleaner.cleanText(card.selectFirst("img[alt]")?.attr("alt").orEmpty())
            }
        }
        if (title.isBlank()) return null

        val videoCount = extractCardVideoCount(card)
        val extra = if (videoCount != null) mapOf("videoCount" to videoCount.toString()) else emptyMap()
        return MediaItem(
            siteId = descriptor.id,
            id = albumId,
            url = "${CosersloveSite.ORIGIN}/album/$albumId",
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = cover?.second.orEmpty(),
            coverAspectRatio = GalleryUrlUtils.extractAspectRatio(cover?.first) ?: extractAspectClassRatio(card),
            pageCount = extractCardPhotoCount(card),
            author = extractCardCoser(card),
            extra = extra,
        )
    }

    private fun extractCardCoser(card: Element): AuthorRef? {
        val button = card.selectFirst("button[onclick*=/coser/]")
        if (button != null) {
            val coserId = CosersloveSite.coserOnclickPathRegex.find(button.attr("onclick"))
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
            if (coserId != null && name.isNotBlank()) return author(coserId, name)
        }
        val anchor = card.selectFirst("a[href*=/coser/]") ?: return null
        val coserId = CosersloveSite.coserOnclickPathRegex.find(anchor.attr("href"))
            ?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: return null
        val name = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("@").trim()
        if (name.isBlank()) return null
        return author(coserId, name)
    }

    private fun author(coserId: String, name: String) = AuthorRef(
        id = coserId,
        name = name,
        role = "cosplayer",
        url = "${CosersloveSite.ORIGIN}/coser/$coserId",
    )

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
            val match = CosersloveSite.aspectClassRegex.find(el.className()) ?: continue
            val w = match.groupValues[1].toFloatOrNull() ?: continue
            val h = match.groupValues[2].toFloatOrNull() ?: continue
            if (w > 0f && h > 0f) return w / h
        }
        return null
    }

    private fun parseTotalPages(
        document: Document,
        expectedBasePath: String,
        currentPage: Int,
    ): Int? {
        val maxPage = document.select(CosersloveSite.PAGINATION_LINK_SELECTOR)
            .mapNotNull { pagerPage(it.attr("href"), expectedBasePath) }
            .maxOrNull()
            ?: return null
        return maxPage.coerceAtLeast(currentPage)
    }

    private fun pagerPage(raw: String, expectedBasePath: String): Int? {
        val url = GalleryUrlUtils.resolveAbsoluteUrl(raw, "${CosersloveSite.ORIGIN}/") ?: return null
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(CosersloveSite.HOST, ignoreCase = true) ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        val normalizedExpected = expectedBasePath.removeSuffix("/").ifEmpty { "/" }
        val rawPath = uri.rawPath.orEmpty()
        if (normalizedExpected == "/") return CosersloveSite.pageNumber(rawPath)
        val normalizedPath = rawPath.removeSuffix("/")
        val (base, pathPage) = CosersloveSite.splitTrailingPage(normalizedPath)
        if (base.equals(normalizedExpected, ignoreCase = true) && pathPage != null) return pathPage
        if (normalizedPath.equals(normalizedExpected, ignoreCase = true)) {
            return GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.takeIf { it > 0 }
        }
        return null
    }
}
