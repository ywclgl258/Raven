package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup

internal data class WnacgCards(val entries: List<MediaItem>, val nextLinks: List<String>, val lastPage: Int?)

internal fun WnacgSitePlugin.rustCards(body: String, base: ComicUrl): WnacgCards? =
    RustParsers.request(321, {
        flag(isSearchFeedPath(base.encodedPath))
        flag(WnacgSitePlugin.TAG_PATH_REGEX.matches(base.encodedPath))
        strings(WnacgSitePlugin.EMPTY_STATE_MARKERS)
        text(body)
    }) {
        val lastPage = int().takeIf { it > 0 }
        val count = count(Int.SIZE_BYTES)
        val links = buildList { repeat(count) { add(text()) } }
        val hasRows = hasRemaining()
        val cards = readGalleryCards(this, base)
        WnacgCards(cards, links, lastPage).takeIf { !hasRows || cards.isNotEmpty() }
    }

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
): FeedPage {
    val base = ComicUrl.requireParse(url, SiteId.WNACG)
    val isSearchPath = isSearchFeedPath(base.encodedPath)
    val currentPage = request.page
    val (entries, nextLinks, lastPage) = rustCards(body, base) ?: run {
        val doc = Jsoup.parse(body, url)
        val cards = parseGalleryCards(doc, base)
        if (cards.isEmpty()) {
            val hits = if (isSearchPath) doc.select("#bodywrap .result > b")
                .firstNotNullOfOrNull { it.text().replace(",", "").trim().toLongOrNull() } else null
            val visible = doc.body().text()
            val isExplicitEmptySearch = hits == 0L ||
                WnacgSitePlugin.EMPTY_STATE_MARKERS.any { visible.contains(it) } ||
                (WnacgSitePlugin.TAG_PATH_REGEX.matches(base.encodedPath) &&
                    doc.selectFirst("#bodywrap .paginator, #bodywrap .gallary_wrap") != null)
            if (!isExplicitEmptySearch || (hits != null && hits != 0L) || doc.selectFirst(".gallary_item") != null) {
                throw SiteException.ParseError("WNACG 未返回可识别的画廊列表", siteId = SiteId.WNACG)
            }
        }
        val links = doc.select("span.thispage + a[href]").map { it.attr("href") }
        WnacgCards(cards, links, extractPaginatorTotalPages(doc, currentPage, hasNext = false))
    }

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

internal fun WnacgSitePlugin.parseGalleryCards(doc: org.jsoup.nodes.Document, base: ComicUrl): List<MediaItem> =
    doc.select(".gallary_item").mapNotNull { card ->
        val link = card.selectFirst(".title > a[href]") ?: return@mapNotNull null
        val title = link.text().ifBlank { link.attr("title") }
        val cover = card.selectFirst("img")?.attr("src").orEmpty()
        val infoText = card.selectFirst(".info_col")?.text().orEmpty()
        val pageCount = WnacgSitePlugin.CARD_COUNT_REGEX.find(infoText)
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val labels = card.selectFirst(".pic_box")?.select(".sr_tags")?.text().orEmpty()
        val dateLabel = WnacgSitePlugin.CARD_DATE_REGEX.find(infoText)?.groupValues?.get(1)
        galleryCard(base, link.attr("href"), title, cover, pageCount, dateLabel, labels)
    }.distinctBy { it.id }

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

internal fun WnacgSitePlugin.extractPaginatorTotalPages(
    doc: org.jsoup.nodes.Document,
    currentPage: Int,
    hasNext: Boolean,
): Int? {
    val nums = doc.select(".paginator a, .paginator span.thispage")
        .mapNotNull { it.text().trim().toIntOrNull() }
        .filter { it > 0 }
    val maxNum = nums.maxOrNull() ?: return null
    return maxOf(maxNum, if (hasNext) currentPage + 1 else currentPage)
}
