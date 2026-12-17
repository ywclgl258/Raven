package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup

internal fun WnacgSitePlugin.parseFeed(
    body: String,
    url: String,
    request: FeedRequest,
    heading: String,
): FeedPage {
    val base = ComicUrl.requireParse(url, SiteId.WNACG)
    val doc = Jsoup.parse(body, url)
    val entries = parseGalleryCards(doc, base)

    val isSearchPath = isSearchFeedPath(base.encodedPath)
    val isExplicitEmptySearch = (isSearchPath &&
        doc.select("#bodywrap .result > b")
            .any { it.text().replace(",", "").trim().toLongOrNull() == 0L }) ||
        WnacgSitePlugin.EMPTY_STATE_MARKERS.any { body.contains(it, ignoreCase = true) } ||
        (entries.isEmpty() && WnacgSitePlugin.TAG_PATH_REGEX.matches(base.encodedPath) &&
            WnacgSitePlugin.isWnacgPageShell(doc, body))

    if (entries.isEmpty() && !isExplicitEmptySearch) {
        throw SiteException.ParseError("WNACG 未返回可识别的画廊列表", siteId = SiteId.WNACG)
    }

    val currentPage = request.page
    val nextPage = if (currentPage < Int.MAX_VALUE) currentPage + 1 else null
    val currentLink = parseFeedLink(url)
    val hasNext = entries.isNotEmpty() && nextPage != null &&
        doc.select("span.thispage + a[href]").any { anchor ->
            val target = base.resolve(anchor.attr("href"))?.takeIf { isSiteUrl(it) } ?: return@any false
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
    val totalPages = extractPaginatorTotalPages(doc, currentPage, hasNext)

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
        val resolvedHref = base.resolve(link.attr("href"))?.toString() ?: return@mapNotNull null
        val canonical = canonicalGalleryUrl(resolvedHref) ?: return@mapNotNull null
        val title = HtmlUrlCleaner.cleanText(
            link.text().ifBlank { link.attr("title") },
        )
        if (title.isBlank()) return@mapNotNull null
        val coverUrl = extractCoverUrl(base, card.selectFirst("img"))
        val infoText = card.selectFirst(".info_col")?.text().orEmpty()
        val pageCount = WnacgSitePlugin.CARD_COUNT_REGEX.find(infoText)
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val labels = card.selectFirst(".pic_box")?.select(".sr_tags")?.text().orEmpty()
        val dateLabel = WnacgSitePlugin.CARD_DATE_REGEX.find(infoText)?.groupValues?.get(1)
        MediaItem(
            siteId = SiteId.WNACG,
            id = extractGalleryId(canonical),
            url = canonical,
            kind = MediaKind.COMIC,
            title = title,
            coverUrl = coverUrl,
            pageCount = pageCount,
            dateLabel = dateLabel,
            extra = buildMap {
                if ("合集" in labels) put("filter.收录", "合集")
                if ("連載中" in labels || "连载中" in labels) put("status", "连载中")
            },
        )
    }.distinctBy { it.id }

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
