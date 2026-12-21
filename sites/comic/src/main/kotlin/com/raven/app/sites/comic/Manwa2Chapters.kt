package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray

internal suspend fun Manwa2SitePlugin.loadChapterFeed(comicId: String, forceRefresh: Boolean = false): FeedPage {
    val chapters = fetchChapters(comicId, forceRefresh = forceRefresh)
    val items = chapters.map { ch ->
        MediaItem(
            siteId = SiteId.MANWA2,
            id = "$comicId:${ch.id}",
            url = "${descriptor.baseUrl}/comic/$comicId/${ch.id}",
            kind = MediaKind.SERIAL_COMIC,
            title = ch.title,
            dateLabel = ch.dateLabel,
            extra = mapOf("comicId" to comicId, "chapterId" to ch.id),
        )
    }
    return FeedPage(items = items, title = "全部章节")
}

internal suspend fun Manwa2SitePlugin.loadChapterDetail(
    comicId: String,
    chapterId: String,
    rawUrl: String,
): GalleryDetail = coroutineScope {
    val metaDeferred = async {
        runCatching { fetchComicDetail(comicId) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
    }
    val chaptersDeferred = async {
        runCatching { fetchChapters(comicId) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptyList())
    }
    val imagesDeferred = async { loadChapterImages(chapterId, forceReload = false) }
    val images = imagesDeferred.await()
    val meta = metaDeferred.await()
    val chapters = chaptersDeferred.await()
    val ch = chapters.firstOrNull { it.id == chapterId }
    val cdnIdx = parseCdnIndex(rawUrl)
    val pages = images.mapIndexed { index, rawImg ->
        GalleryPage(
            index = index + 1,
            pageUrl = pageAddress(comicId, chapterId, index + 1, cdnIdx),
            imageUrl = rewriteImageHost(rawImg, cdnIdx),
        )
    }
    val title = listOfNotNull(meta?.title, ch?.title ?: "章节 $chapterId")
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    GalleryDetail(
        item = MediaItem(
            siteId = SiteId.MANWA2,
            id = "$comicId:$chapterId",
            url = "${descriptor.baseUrl}/comic/$comicId/$chapterId",
            kind = MediaKind.SERIAL_COMIC,
            title = title,
            coverUrl = meta?.coverUrl.orEmpty(),
            pageCount = pages.size,
            author = meta?.authors?.firstOrNull(),
            tags = meta?.tags.orEmpty(),
            extra = mapOf(
                "comicId" to comicId,
                "chapterId" to chapterId,
                "chapterName" to (ch?.title ?: chapterId),
            ),
        ),
        description = meta?.description.orEmpty(),
        pageCount = pages.size.coerceAtLeast(1),
        pages = pages,
        tags = meta?.tags.orEmpty(),
        authors = meta?.authors.orEmpty(),
        chaptersUrl = "${descriptor.baseUrl}/comic/$comicId#chapters",
    )
}

internal suspend fun Manwa2SitePlugin.loadChapterImages(chapterId: String, forceReload: Boolean): List<String> {
    if (chapterId.isBlank()) return emptyList()
    if (!forceReload) {
        chapterImageCache.get(chapterId)?.let { return it }
    }
    val host = resolveActualHost()
    val collected = mutableListOf<String>()
    var page = 1
    var totalPages = 1
    var emptyRetries = 0
    while (page <= totalPages && page <= Manwa2SitePlugin.MAX_IMAGE_PAGES) {
        val url = "https://$host/api/comic/image/$chapterId?page=$page&page_size=${Manwa2SitePlugin.IMAGE_PAGE_SIZE}"
        val body = fetchApiBody(url, host, allowCache = false)
        val (declaredPages, imgs) = parseImagePage(body)
        totalPages = maxOf(totalPages, declaredPages)
        if (imgs.isEmpty()) {
            if (emptyRetries < Manwa2SitePlugin.MAX_EMPTY_PAGE_RETRIES) {
                emptyRetries++
                continue
            }
            throw SiteException.ParseError("漫蛙2章节第 $page 页图片缺失，章节不完整", siteId = SiteId.MANWA2)
        }
        emptyRetries = 0
        collected += imgs
        page++
    }
    // Hitting the hard page ceiling with additional upstream pages is a protective exit, never
    // a complete chapter — refuse to cache it so the next attempt can fetch the full set.
    if (page <= totalPages && page > Manwa2SitePlugin.MAX_IMAGE_PAGES) {
        throw SiteException.ParseError(
            "漫蛙2章节页数超过上限 ${Manwa2SitePlugin.MAX_IMAGE_PAGES}（声明 $totalPages 页），章节不完整，请重试",
            siteId = SiteId.MANWA2,
        )
    }
    chapterImageCache.put(chapterId, collected)
    return collected
}

private fun Manwa2SitePlugin.parseImagePage(body: String): Pair<Int, List<String>> {
    RustParsers.parseText(386, body) {
        int() to buildList { while (hasRemaining()) add(text().also { require(it.isNotBlank()) }) }
    }?.let { return it }
    val data = parseApiData(body) as? JsonObject
        ?: throw SiteException.ParseError("漫蛙2章节图页格式异常", siteId = SiteId.MANWA2)
    val declaredPages = data.safeObject("pagination")?.safeInt("totalPages") ?: 1
    val entries = data.safeArray("images").orEmpty()
    val urls = entries.mapNotNull { entry ->
        (entry as? JsonObject)?.safeString("url")?.takeIf { it.isNotBlank() }
    }
    return declaredPages to urls.takeIf { it.size == entries.size }.orEmpty()
}

internal fun Manwa2SitePlugin.pageAddress(comicId: String, chapterId: String, pageIndex: Int, cdnIdx: Int): String {
    val base = "${descriptor.baseUrl}/comic/$comicId/$chapterId"
    return if (cdnIdx > 0) "$base?cdn=$cdnIdx#$pageIndex" else "$base#$pageIndex"
}

internal fun Manwa2SitePlugin.parseCdnIndex(url: String): Int =
    ComicUrl.parse(url)?.queryParameter("cdn")?.toIntOrNull()?.coerceIn(0, Manwa2SitePlugin.CDN_HOSTS.lastIndex) ?: 0

internal fun Manwa2SitePlugin.parseChapterIds(url: String): Pair<String, String>? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    val idx = segments.indexOf("comic")
    if (idx >= 0 && idx + 2 < segments.size) {
        val comicId = segments[idx + 1].takeIf { it.isNotBlank() && it != "image" } ?: return null
        val chapterId = segments[idx + 2].takeIf { it.isNotBlank() && it != "chapters" } ?: return null
        return comicId to chapterId
    }
    return null
}
