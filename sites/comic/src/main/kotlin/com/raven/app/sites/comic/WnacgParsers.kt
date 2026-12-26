package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser

internal data class WnacgCards(val entries: List<MediaItem>, val nextLinks: List<String>, val lastPage: Int?)

private data class CardResponse(val page: WnacgCards?)

internal fun WnacgSitePlugin.cardsParser(base: ComicUrl) = SitePageParser(321) {
    flag(isSearchFeedPath(base.encodedPath))
    flag(WnacgSitePlugin.TAG_PATH_REGEX.matches(base.encodedPath))
    strings(WnacgSitePlugin.EMPTY_STATE_MARKERS)
}

internal fun WnacgSitePlugin.rustCards(body: String, base: ComicUrl, frame: ByteArray? = null): WnacgCards? =
    cardsParser(base).decode(body, frame) {
        val maxPage = int()
        if (maxPage == -1) {
            check(!RustContract.legacyViolation()) { "WNACG 未返回可识别的画廊列表" }
            return@decode CardResponse(null)
        }
        require(maxPage >= 0)
        val lastPage = maxPage.takeIf { it > 0 }
        val count = count(Int.SIZE_BYTES)
        val links = buildList<String> { repeat(count) { add(text()) } }
        val hasRows = hasRemaining()
        val cards = readGalleryCards(this, base)
        CardResponse(WnacgCards(cards, links, lastPage).takeIf { !hasRows || cards.isNotEmpty() })
    }?.page

internal fun WnacgSitePlugin.readGalleryCards(frame: RustParsers.Frame, base: ComicUrl): List<MediaItem> =
    with(frame) {
        buildList<MediaItem> {
            while (hasRemaining()) {
                val href = text()
                val title = text()
                val cover = text()
                val date = text().ifEmpty { null }
                val labels = text()
                val pages = int().takeIf { it >= 0 }
                galleryCard(base, href, title, cover, pages, date, labels)?.let(::add)
            }
        }.distinctBy { it.id }
    }

internal fun WnacgSitePlugin.parseFeed(
    body: String,
    url: String,
    request: FeedRequest,
    heading: String,
    frame: ByteArray? = null,
): FeedPage {
    val base = ComicUrl.requireParse(url, SiteId.WNACG)
    val isSearchPath = isSearchFeedPath(base.encodedPath)
    val currentPage = request.page
    val (entries, nextLinks, lastPage) = rustCards(body, base, frame)
        ?: throw SiteException.ParseError("WNACG 未返回可识别的画廊列表", siteId = SiteId.WNACG)

    val nextPage = if (currentPage < Int.MAX_VALUE) currentPage + 1 else null
    val currentLink = parseFeedLink(url)
    val hasNext = entries.isNotEmpty() && nextPage != null &&
        nextLinks.any { href ->
            val target = base.resolve(href)?.takeIf { isSiteUrl(it) } ?: return@any false
            if (isSearchPath) {
                isSearchFeedPath(target.encodedPath) &&
                    target.queryParameter("p")?.toIntOrNull() == nextPage &&
                    target.queryParameter("q").let { it == null || it == base.queryParameter("q") }
            } else if (currentLink != null) {
                parseFeedLink(target.toString()) == currentLink.copy(page = nextPage)
            } else {
                WnacgSitePlugin.CATALOG_PATH_REGEX.matchEntire(target.encodedPath)
                    ?.groupValues?.get(1)?.toIntOrNull() == nextPage
            }
        }
    val totalPages = lastPage?.let { maxOf(it, if (hasNext) currentPage + 1 else currentPage) }

    return FeedPage(
        items = entries,
        nextPage = if (hasNext) nextPage else null,
        hasMore = hasNext,
        totalPages = totalPages,
        title = heading,
    )
}

private fun WnacgSitePlugin.galleryCard(
    base: ComicUrl,
    href: String,
    rawTitle: String,
    cover: String,
    pageCount: Int?,
    dateLabel: String?,
    labels: String,
): MediaItem? {
    val resolvedHref = base.resolve(href)?.toString() ?: return null
    val canonical = canonicalGalleryUrl(resolvedHref) ?: return null
    val title = HtmlUrlCleaner.cleanText(rawTitle).takeIf { it.isNotBlank() } ?: return null
    return MediaItem(
        siteId = SiteId.WNACG,
        id = extractGalleryId(canonical),
        url = canonical,
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = validateMediaUrl(base, cover, WnacgSitePlugin.COVER_HOSTS, WnacgSitePlugin.COVER_HOST_REGEX).orEmpty(),
        pageCount = pageCount,
        dateLabel = dateLabel,
        extra = buildMap {
            if ("合集" in labels) put("filter.收录", "合集")
            if ("連載中" in labels || "连载中" in labels) put("status", "连载中")
        },
    )
}
