package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent

/**
 * Chapter catalog and reader decoding for the 嬉皮漫畫 plugin.
 */

internal suspend fun HipmhSitePlugin.loadChapters(
    mid: String,
    configMid: String? = null,
    throwOnError: Boolean = false,
): List<ChapterEntry> {
    // 章节 API 只接受 mid 的短前缀（`bTo3MjQ0-...` -> `bTo3MjQ0`）。
    val shortMid = configMid?.takeIf { it.isNotBlank() } ?: mid.substringBefore('-')
    val seen = LinkedHashMap<String, ChapterEntry>()
    var page = 1
    var declaredPages: Int? = null
    while (page <= HipmhSitePlugin.MAX_CHAPTER_PAGES) {
        val before = seen.size
        val data = fetchChapterPage(shortMid, page, seen, throwOnError) ?: break
        data.totalPages.takeIf { it > 0 }?.let { declaredPages = maxOf(declaredPages ?: 0, it) }
        if (seen.size == before) {
            val promised = (declaredPages ?: 0) > 1 || data.total > 0
            if (throwOnError && (promised || data.rawCount > 0)) throw truncatedChapters()
            break
        }
        val hasNext = declaredPages?.let { page < it } ?: (data.rawCount >= HipmhSitePlugin.CHAPTER_PAGE_SIZE)
        if (!hasNext) break
        if (page == HipmhSitePlugin.MAX_CHAPTER_PAGES && throwOnError) throw truncatedChapters()
        page++
    }
    return seen.values.toList()
}

private data class ChapterPageStats(val totalPages: Int, val total: Int, val rawCount: Int)

private suspend fun HipmhSitePlugin.fetchChapterPage(
    shortMid: String,
    page: Int,
    seen: MutableMap<String, ChapterEntry>,
    throwOnError: Boolean,
): ChapterPageStats? {
    val body = try {
        fetchApi(
            "${HipmhSitePlugin.API_BASE}/v1/manga/chapters?mid=${encode(shortMid)}" +
                "&page=$page&per_page=${HipmhSitePlugin.CHAPTER_PAGE_SIZE}&order=asc",
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: SiteException) {
        if (throwOnError) throw error
        return null
    }
    RustParsers.request(306, {
        int(page)
        text(body)
    }) {
        val stats = ChapterPageStats(int(), int(), int())
        val entries = buildList {
            while (hasRemaining()) add(ChapterEntry(text(), HtmlUrlCleaner.cleanText(text())))
        }
        require(entries.size <= stats.rawCount)
        stats to entries
    }?.let { (stats, entries) ->
        entries.forEach { seen.putIfAbsent(it.hid, it) }
        return stats
    }
    val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    val data = root?.safeObject("data")
    val status = root?.safeInt("code")
    val number = data?.safeInt("page")
    if (data == null || status != null && status != 200 || number != null && number != page) {
        if (throwOnError) throw truncatedChapters()
        return null
    }
    val items = data.safeArray("items")
    if (items == null) {
        if (throwOnError) throw truncatedChapters()
        return null
    }
    collectChapterItems(items, seen, throwOnError)
    return ChapterPageStats(data.safeInt("total_pages") ?: 0, data.safeInt("total") ?: 0, items.size)
}

private fun collectChapterItems(
    items: List<JsonElement>,
    seen: MutableMap<String, ChapterEntry>,
    strict: Boolean,
) {
    items.forEach { element ->
        val obj = element as? JsonObject
        val hid = obj?.safeString("hid")
        if (hid.isNullOrBlank()) {
            if (strict) throw truncatedChapters()
            return@forEach
        }
        val title = HtmlUrlCleaner.cleanText(obj.safeString("title").ifBlank { "章节" })
        seen.putIfAbsent(hid, ChapterEntry(hid, title))
    }
}

private fun truncatedChapters() =
    SiteException.TruncatedCatalog("嬉皮漫畫章节目录未能完整加载，请重试", siteId = SiteId.HIPMH)

internal suspend fun HipmhSitePlugin.loadChapterFeed(mid: String): FeedPage {
    val chapters = loadChapters(mid, throwOnError = true)
    val items = chapters.map { chapter ->
        MediaItem(
            siteId = SiteId.HIPMH,
            id = chapter.hid,
            url = "${HipmhSitePlugin.READER_BASE}/chapter/${chapter.hid}",
            kind = MediaKind.SERIAL_COMIC,
            title = chapter.title,
            extra = mapOf("comicId" to mid, "mid" to mid, "chapterHid" to chapter.hid),
        )
    }
    return FeedPage(items = items, title = "全部章节")
}

internal suspend fun HipmhSitePlugin.loadChapterDetail(hid: String, altLine: Boolean): GalleryDetail {
    val data = loadChapterData(hid, forceReload = false)
    val pages = buildPages(hid, data, altLine)
    val title = listOf(data.mangaTitle, data.chapterTitle)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { "章节 $hid" }
    val mid = if (data.mangaId.isNotBlank() && data.mangaSlug.isNotBlank()) {
        parser.encodeBase64Url("m:${data.mangaId}") + "-" + data.mangaSlug
    } else {
        ""
    }
    return GalleryDetail(
        item = MediaItem(
            siteId = SiteId.HIPMH,
            id = hid,
            url = "${HipmhSitePlugin.READER_BASE}/chapter/$hid",
            kind = MediaKind.SERIAL_COMIC,
            title = title,
            pageCount = pages.size,
            extra = buildMap {
                put("chapterHid", hid)
                if (mid.isNotBlank()) put("comicId", mid)
            },
        ),
        pageCount = pages.size.coerceAtLeast(1),
        pages = pages,
        chaptersUrl = mid.takeIf { it.isNotBlank() }
            ?.let { "${descriptor.baseUrl}/works/$it#chapters" },
    )
}

internal suspend fun HipmhSitePlugin.loadChapterPages(
    frontendHid: String,
    forceReload: Boolean,
    altLine: Boolean,
): List<GalleryPage> {
    val data = loadChapterData(frontendHid, forceReload = forceReload)
    return buildPages(frontendHid, data, altLine)
}

internal fun HipmhSitePlugin.buildPages(frontendHid: String, data: ChapterData, altLine: Boolean): List<GalleryPage> =
    data.imageUrls.mapIndexed { index, rawUrl ->
        val resolvedUrl = if (altLine) parser.swapReadingLineHost(rawUrl) else rawUrl
        val pageBase = "${HipmhSitePlugin.READER_BASE}/chapter/$frontendHid"
        val pageUrl = if (altLine) "$pageBase?altLine=1#${index + 1}" else "$pageBase#${index + 1}"
        GalleryPage(
            index = index + 1,
            pageUrl = pageUrl,
            imageUrl = resolvedUrl,
        )
    }

internal suspend fun HipmhSitePlugin.loadChapterData(frontendHid: String, forceReload: Boolean): ChapterData {
    if (frontendHid.isBlank()) return ChapterData("", "", emptyList())
    if (!forceReload) {
        chapterCache.get(frontendHid)?.let { return it }
    }
    val apiHid = parser.buildApiHid(frontendHid)
        ?: throw SiteException.ParseError("嬉皮漫畫章节编号无法解析", siteId = SiteId.HIPMH)
    val body = fetchApi("${HipmhSitePlugin.API_BASE}/v2/chapter?hid=${encode(apiHid)}")
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        ?: throw SiteException.ParseError("嬉皮漫畫章节数据格式异常", siteId = SiteId.HIPMH)
    val data = root.safeObject("data")
        ?: throw SiteException.ParseError("嬉皮漫畫章节数据为空", siteId = SiteId.HIPMH)
    val mangaTitle = data.safeString("manga_title")
    val chapterTitle = data.safeString("chapter_title")
    val mangaId = data.safeString("manga_id")
    val mangaSlug = data.safeString("manga_slug")
    val images = when (val raw = data["images"]) {
        is JsonArray -> raw.mapNotNull { it.safePrimitiveContent() }.toMutableList()
        is JsonPrimitive -> {
            val rawText = raw.safePrimitiveContent().orEmpty()
            if (rawText.isBlank()) return ChapterData(mangaTitle, chapterTitle, emptyList())
            parser.decodeImages(rawText).toMutableList()
        }
        else -> return ChapterData(mangaTitle, chapterTitle, emptyList())
    }
    val orderId = data.safeLong("order_id") ?: -1L
    val sid = data.safeLong("sid") ?: -1L
    if (images.isNotEmpty() && orderId >= 0 && sid >= 0) {
        parser.decoyIndex(images.size, orderId, sid)?.let { idx -> if (idx in images.indices) images.removeAt(idx) }
    }
    val line = data.safeInt("line") ?: 1
    val base = when (line) {
        2 -> "https://hip-cf-1.s3imgs.top"
        9 -> "https://hip-tx-s1.s3imgs.top"
        else -> "https://hip-tx-1.s3imgs.top"
    }
    val resolvedUrls = images.map { path ->
        when {
            path.startsWith("http") -> path
            path.startsWith("/") -> base + path
            else -> "$base/$path"
        }
    }
    val result = ChapterData(mangaTitle, chapterTitle, resolvedUrls, mangaId, mangaSlug)
    if (resolvedUrls.isNotEmpty()) {
        chapterCache.put(frontendHid, result)
    }
    return result
}
