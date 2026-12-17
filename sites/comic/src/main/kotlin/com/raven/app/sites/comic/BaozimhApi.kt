package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup

internal suspend fun BaozimhSitePlugin.loadNewReleasesFeed(): FeedPage = withMirror { host ->
    val html = executeTextChecked("https://$host/list/new", host, SiteRequestKind.PAGE)
    val doc = Jsoup.parse(html, "https://$host")
    val items = parser.parseCardElements(doc, host)
    if (items.isEmpty()) {
        throw SiteException.ParseError("包子漫畫最新上架列表为空", siteId = SiteId.BAOZIMH)
    }
    FeedPage(items = items, hasMore = false, nextPage = null, title = "最新上架")
}

internal suspend fun BaozimhSitePlugin.loadCategoryList(slug: String): FeedPage = withMirror { host ->
    val html = executeTextChecked("https://$host/list/$slug", host, SiteRequestKind.PAGE)
    val doc = Jsoup.parse(html, "https://$host")
    val items = parser.parseCardElements(doc, host)
    FeedPage(
        items = items,
        hasMore = false,
        nextPage = null,
        title = BaozimhFilters.label(slug).ifBlank { slug },
    )
}

internal suspend fun BaozimhSitePlugin.searchComics(query: String): FeedPage = withMirror { host ->
    val url = ComicUrl.requireParse("https://$host/search", siteId = SiteId.BAOZIMH)
        .addQueryParameter("q", query)
        .toString()
    val html = executeTextChecked(url, host, SiteRequestKind.PAGE)
    val doc = Jsoup.parse(html, "https://$host")
    val items = parser.parseCardElements(doc, host)
    FeedPage(items = items, hasMore = false, nextPage = null, title = query)
}

internal suspend fun BaozimhSitePlugin.fetchComicDetail(
    comicId: String,
    forceRefresh: Boolean = false,
): BaozimhParser.ParsedComicDetail {
    if (!forceRefresh) {
        detailCache.get(comicId)?.let { return it }
    }
    val parsed = withMirror { host ->
        val url = "https://$host/comic/$comicId"
        val html = executeTextChecked(url, host, SiteRequestKind.PAGE)
        val doc = Jsoup.parse(html, url)
        parser.parseComicDetail(doc, comicId, host)
    }
    detailCache.put(comicId, parsed)
    return parsed
}

internal suspend fun BaozimhSitePlugin.loadChapterFeed(comicId: String, forceRefresh: Boolean = false): FeedPage {
    val detail = fetchComicDetail(comicId, forceRefresh = forceRefresh)
    val items = detail.chapters.map { ch ->
        MediaItem(
            siteId = SiteId.BAOZIMH,
            id = "$comicId:${ch.slot}",
            url = "${descriptor.baseUrl}/comic/chapter/$comicId/${ch.slot}.html",
            kind = MediaKind.SERIAL_COMIC,
            title = ch.name,
            extra = mapOf("comicId" to comicId, "chapterSlot" to ch.slot),
        )
    }
    return FeedPage(items = items, title = "全部章节")
}

internal suspend fun BaozimhSitePlugin.loadChapterDetail(
    comicId: String,
    slot: String,
    rawUrl: String,
): GalleryDetail {
    val comicMeta = runCatching { fetchComicDetail(comicId) }
        .onFailure { if (it is CancellationException) throw it }
        .getOrNull()
    val ch = comicMeta?.chapters?.firstOrNull { it.slot == slot }
    val cdnIdx = parseCdnIndex(rawUrl)
    val pages = loadChapterPages(comicId, slot, cdnIdx)
    val title = listOfNotNull(comicMeta?.title, ch?.name ?: slot)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    return GalleryDetail(
        item = MediaItem(
            siteId = SiteId.BAOZIMH,
            id = "$comicId:$slot",
            url = "${descriptor.baseUrl}/comic/chapter/$comicId/$slot.html",
            kind = MediaKind.SERIAL_COMIC,
            title = title,
            coverUrl = comicMeta?.coverUrl.orEmpty(),
            pageCount = pages.size,
            author = comicMeta?.authors?.firstOrNull(),
            tags = comicMeta?.tags.orEmpty(),
            extra = mapOf(
                "comicId" to comicId,
                "chapterSlot" to slot,
                "chapterName" to (ch?.name ?: slot),
            ),
        ),
        description = comicMeta?.description.orEmpty(),
        pageCount = pages.size.coerceAtLeast(1),
        pages = pages,
        tags = comicMeta?.tags.orEmpty(),
        authors = comicMeta?.authors.orEmpty(),
        chaptersUrl = "${descriptor.baseUrl}/comic/$comicId#chapters",
    )
}
