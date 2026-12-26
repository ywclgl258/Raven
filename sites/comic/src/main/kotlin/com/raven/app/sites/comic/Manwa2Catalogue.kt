package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

// -------------------------------------------------------------------------
// Internal API, Redirect Host Resolution & HTML Fallback
// -------------------------------------------------------------------------

internal suspend fun Manwa2SitePlugin.loadCategoryFeed(
    section: String,
    page: Int,
    sort: com.raven.app.core.model.FeedSort,
    tag: String = "",
): FeedPage {
    val (payload, constrained) = checkNotNull(
        RustParsers.request(350, {
            text(section)
            int(if (sort == com.raven.app.core.model.FeedSort.POPULAR) 1 else 0)
            int(page)
            int(Manwa2SitePlugin.PAGE_SIZE)
            text(tag)
        }) {
            val filtered = int() != 0
            text() to filtered
        }
    ) { "Rust op 350 unavailable" }
    val actualHost = resolveActualHost()
    val heading = tag.ifBlank { sectionTitle(section) }
    var postError: Throwable? = null
    val postResult = runCatching {
        val resp = httpClient.postJson(
            url = "https://$actualHost/api/cate",
            jsonBody = payload,
            siteId = SiteId.MANWA2,
            headers = apiHeaders(actualHost),
            followRedirects = false,
        )
        resp.throwIfNotSuccessful(SiteId.MANWA2, descriptor.displayName)
        val body = resp.bodyText()
        parser.rustFeed(body, page, heading, search = false)?.let { return@runCatching it }
        val root = json.parseToJsonElement(body).jsonObject
        val code = root.safeInt("code") ?: 200
        if (code != 200) {
            throw SiteException.ParseError("漫蛙2分类接口返回 $code：${root.safeString("msg")}", siteId = SiteId.MANWA2)
        }
        val data = root.safeObject("data") ?: throw SiteException.ParseError("漫蛙2分类数据为空", siteId = SiteId.MANWA2)
        val list = data.safeArray("list").orEmpty().mapNotNull { (it as? JsonObject)?.let(parser::parseCateComic) }
        val total = data.safeInt("total") ?: list.size
        FeedPage(
            items = list,
            hasMore = page * Manwa2SitePlugin.PAGE_SIZE < total && list.isNotEmpty(),
            nextPage = if (page * Manwa2SitePlugin.PAGE_SIZE < total && list.isNotEmpty()) page + 1 else null,
            totalCount = total,
            title = heading,
        )
    }.onFailure {
        if (it is CancellationException) throw it
        postError = it
    }.getOrNull()

    if (postResult != null) {
        // 带筛选（标签 / 地区 / 状态 / 人气排序）时 `/cate?page=` HTML 兜底无法复现约束，
        // 直接返回 API 结果（哪怕是空页），绝不静默降级成未过滤列表。
        if (postResult.items.isNotEmpty() || constrained) {
            return postResult
        }
    } else if (constrained) {
        throw requireNotNull(postError)
    }

    // HTML fallback: `/cate?page=<N>`
    val request = SiteHttpRequest(
        url = "https://$actualHost/cate?page=$page",
        siteId = SiteId.MANWA2,
        kind = SiteRequestKind.PAGE,
        headers = mapOf("Referer" to "https://$actualHost/"),
    )
    val result = parser.categoryParser(page).fetch(httpClient, request)
    val htmlResp = result.response
    htmlResp.throwIfNotSuccessful(SiteId.MANWA2, descriptor.displayName)
    val (items, hasNext) = parser.parseCateHtml(htmlResp.bodyText(), actualHost, page, result.parsedFrame)
    if (items.isEmpty()) {
        throw SiteException.ParseError("漫蛙2列表结构不可识别", siteId = SiteId.MANWA2)
    }
    return FeedPage(
        items = items,
        hasMore = hasNext,
        nextPage = if (hasNext) page + 1 else null,
        title = heading,
    )
}

internal suspend fun Manwa2SitePlugin.searchComics(query: String, page: Int): FeedPage {
    val actualHost = resolveActualHost()
    val url = ComicUrl.requireParse("https://$actualHost/api/search", siteId = SiteId.MANWA2)
        .addQueryParameter("type", "mh")
        .addQueryParameter("page", page.toString())
        .addQueryParameter("pageSize", Manwa2SitePlugin.SEARCH_PAGE_SIZE.toString())
        .addQueryParameter("keyword", query)
        .toString()
    // code==200 且 data 为 null / 数组 / 缺失都是真实空结果；仅对象形状异常才报结构错误。
    val result = fetchApiPage(url, actualHost, parser = SitePageParser(352))
    val body = result.response.bodyText()
    parser.rustFeed(body, page, query, search = true, frame = result.parsedFrame)?.let { return it }
    val data = parseApiData(body) as? JsonObject
        ?: return FeedPage(items = emptyList(), hasMore = false, nextPage = null, totalCount = 0, title = query)
    val items = data.safeArray("list").orEmpty().mapNotNull { (it as? JsonObject)?.let(parser::parseSearchComic) }
    val total = data.safeInt("total") ?: items.size
    return FeedPage(
        items = items,
        hasMore = page * Manwa2SitePlugin.SEARCH_PAGE_SIZE < total && items.isNotEmpty(),
        nextPage = if (page * Manwa2SitePlugin.SEARCH_PAGE_SIZE < total && items.isNotEmpty()) page + 1 else null,
        totalCount = total,
        title = query,
    )
}

internal suspend fun Manwa2SitePlugin.fetchComicDetail(comicId: String): Manwa2Parser.ComicMeta =
    detailCache.getOrPutSuspend(comicId) {
        val host = resolveActualHost()
        val result = fetchApiPage("https://$host/api/comic/$comicId", host, parser = SitePageParser(385))
        val body = result.response.bodyText()
        parser.rustComicMeta(body, comicId, result.parsedFrame) ?: run {
            val data = parseApiData(body) as? JsonObject
                ?: throw SiteException.ParseError("漫蛙2详情数据格式异常", siteId = SiteId.MANWA2)
            parser.parseComicMeta(data, comicId)
        }
    }

internal suspend fun Manwa2SitePlugin.fetchChapters(
    comicId: String,
    forceRefresh: Boolean = false,
): List<Manwa2Parser.ChapterEntry> {
    if (!forceRefresh) {
        chapterListCache.get(comicId)?.let { return it }
    }
    val host = resolveActualHost()
    val operation = SitePageParser(353)
    val result = fetchApiPage("https://$host/api/comic/$comicId/chapters", host, parser = operation)
    val chapters = operation.decode(result.response.bodyText(), result.parsedFrame) {
        buildList<Manwa2Parser.ChapterEntry> {
            while (hasRemaining()) {
                add(Manwa2Parser.ChapterEntry(
                    id = text().also { require(it.isNotEmpty()) },
                    title = HtmlUrlCleaner.cleanText(text()),
                    sortId = Double.fromBits(long()),
                    dateLabel = text().ifEmpty { null },
                ))
            }
        }
    }
    if (chapters == null) throw SiteException.ParseError("漫蛙2章节列表格式异常", siteId = SiteId.MANWA2)
    if (chapters.isNotEmpty()) {
        chapterListCache.put(comicId, chapters)
    }
    return chapters
}

internal fun Manwa2SitePlugin.sectionTitle(section: String): String =
    FeedTitles.sectionTitle(Manwa2SitePlugin.SECTIONS, section, "最近更新")
