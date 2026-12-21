package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.getHtmlPage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent

/**
 * Network operations and search fallback flow for the 嬉皮漫畫 plugin.
 */

internal suspend fun HipmhSitePlugin.searchMangas(query: String, page: Int): FeedPage {
    val dedicatedResult = runCatching {
        val url = hipmhRoute(null, page, query, search = true)
            ?: "${HipmhSitePlugin.API_BASE}/v1/search?q=${encode(query)}&page=$page&page_size=${HipmhSitePlugin.SEARCH_PAGE_SIZE}"
        val body = fetchApi(url)
        parser.rustListing(body, page, query, HipmhParser.Listing.SEARCH)?.let { return@runCatching it }
        val root = json.parseToJsonElement(body).jsonObject
        val data = root.safeObject("data") ?: return@runCatching null
        val rawItems = data.safeArray("data") ?: data.safeArray("items") ?: return@runCatching null
        val items = rawItems.mapNotNull { (it as? JsonObject)?.let(parser::parseSearchMangaSummary) }
        val totalPages = data.safeInt("total_pages")
        val hasMoreFlag = data["has_more"]?.safePrimitiveContent()?.toBooleanStrictOrNull()
        val hasMore = when {
            totalPages != null -> page < totalPages
            hasMoreFlag != null -> hasMoreFlag
            else -> items.size >= HipmhSitePlugin.SEARCH_PAGE_SIZE
        }
        FeedPage(
            items = items,
            nextPage = if (hasMore) page + 1 else null,
            hasMore = hasMore,
            totalCount = data.safeInt("total"),
            totalPages = totalPages,
            title = query,
        )
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()

    if (dedicatedResult != null) return dedicatedResult

    // Fallback to `/v1/mangas?keyword=...`
    val fallbackUrl = buildListUrl(section = null, page = page, query = query)
    val body = fetchApi(fallbackUrl)
    parser.rustListing(body, page, query, HipmhParser.Listing.KEYWORD)?.let { return it }
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        ?: throw SiteException.ParseError("嬉皮漫畫搜索数据格式异常", siteId = SiteId.HIPMH)
    val data = root.safeObject("data")
        ?: throw SiteException.ParseError("嬉皮漫畫搜索数据为空", siteId = SiteId.HIPMH)
    val items = data.safeArray("items").orEmpty().mapNotNull { (it as? JsonObject)?.let(parser::parseMangaSummary) }
    val totalPages = data.safeInt("total_pages") ?: page
    return FeedPage(
        items = items,
        nextPage = if (page < totalPages && items.isNotEmpty()) page + 1 else null,
        hasMore = page < totalPages && items.isNotEmpty(),
        totalCount = data.safeInt("total"),
        totalPages = totalPages,
        title = query,
    )
}

internal suspend fun HipmhSitePlugin.fetchApi(url: String): String {
    val response = try {
        httpClient.getText(
            url = url,
            siteId = SiteId.HIPMH,
            kind = SiteRequestKind.API,
            headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "${descriptor.baseUrl}/",
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "嬉皮漫畫接口请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.HIPMH,
            cause = e,
        )
    }
    response.throwIfNotSuccessful(SiteId.HIPMH, descriptor.displayName)
    return response.bodyText()
}

internal suspend fun HipmhSitePlugin.fetchHtml(url: String, verifyArchive: Boolean = false): String {
    val response = try {
        httpClient.getHtmlPage(
            url = url,
            descriptor = descriptor,
            acceptLanguage = "zh-TW,zh;q=0.9,en;q=0.8",
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "嬉皮漫畫网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.HIPMH,
            cause = e,
        )
    }
    response.throwIfNotSuccessful(SiteId.HIPMH, descriptor.displayName)
    if (verifyArchive && linkResolver.resolve(response.finalUrl) != linkResolver.resolve(url)) {
        throw SiteException.ParseError("嬉皮漫畫跳转到了其他分类", id)
    }
    return response.bodyText()
}
