package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.HtmlUrlCleaner

internal val guaziRanks = mapOf(
    "rank_today" to ("period=today" to "今日人气"),
    "rank_week" to ("period=week" to "本周人气"),
    "rank_month" to ("period=month" to "本月人气"),
    "rank_all" to ("" to "总人气"),
    "rank_fav" to ("type=fav" to "收藏榜"),
    "rank_new" to ("type=new" to "新作榜"),
    "rank_sale" to ("type=sale" to "畅销榜"),
)

internal fun guaziRankSections() = guaziRanks.map { (id, rank) ->
    SiteSectionSpec(id, rank.second, groupTitle = "排行榜")
}

/**
 * Feed URL construction, section titles, and URL/id routing for the 瓜子漫画 plugin.
 */
internal class GuaziRouting(
    private val descriptor: SiteDescriptor,
) {

    fun resolveFeedUrl(request: FeedRequest, page: Int, query: String): String {
        val section = request.section?.trim()?.lowercase().orEmpty()
        RustParsers.request(388, {
            int(page)
            text(section)
            text(request.category.orEmpty())
            text(query)
            text(request.sort.name)
            val rank = guaziRanks[section]
            flag(rank != null)
            if (rank != null) text(rank.first)
        }) { feedRoute(ComicUrl.requireParse(descriptor.baseUrl, descriptor.id)) }?.let { return it }
        guaziRanks[section]?.let { (param, _) ->
            if (page != 1 || query.isNotEmpty() || !request.category.isNullOrBlank()) {
                throw SiteException.Unsupported("瓜子漫画榜单仅支持完整列表", descriptor.id)
            }
            return "${descriptor.baseUrl}/top.php" + if (param.isEmpty()) "" else "?$param"
        }
        val sort = sorts[request.sort]
            ?: if (query.isNotEmpty() || section == "popular") "hits" else "update"
        if (query.isNotEmpty()) {
            // Search must honour the selected sort; the site previously ignored it (fixed hits).
            return "${descriptor.baseUrl}/category.php?keyword=${HtmlUrlCleaner.encodeQueryParam(query)}" +
                "&sort=$sort&page=$page"
        }
        val rawCategory = request.category?.trim()?.lowercase().orEmpty()
        val token = section.takeIf { it.substringBefore('_') in dimensions } ?: rawCategory
        val parameter = dimensions[token.substringBefore('_', "cid")]
        val value = token.substringAfter('_', token).takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        val dimension = if (parameter != null && value != null) "$parameter=$value&" else ""
        return "${descriptor.baseUrl}/category.php?${dimension}sort=$sort&page=$page"
    }

    /**
     * 服务端分页链接可能省略或附加默认参数（`sort=update`、`cid=0` 等），因此只对比两侧
     * 显式可比较的键：共同键必须等值，但单侧新增/缺失的默认参数不能截断分页。
     */
    fun hasNextPage(doc: org.jsoup.nodes.Document, url: String, page: Int): Boolean =
        hasNextPage(doc.select("a[href]").asSequence().map { it.absUrl("href") }, url, page)

    fun hasNextPage(links: Sequence<String>, url: String, page: Int): Boolean {
        val current = ComicUrl.parse(url) ?: return false
        val filters = current.queryParams.filterNot { it.first == "page" }.toMap()
        return links.any { link ->
            val next = ComicUrl.parseStrictHttps(link) ?: return@any false
            next.host == current.host && next.encodedPath == current.encodedPath &&
                next.queryParameter("page")?.toIntOrNull() == page + 1 &&
                filtersCompatible(filters, next.queryParams.filterNot { it.first == "page" }.toMap())
        }
    }

    private fun filtersCompatible(left: Map<String, String>, right: Map<String, String>): Boolean =
        (left.keys + right.keys).all { key ->
            val a = left[key]
            val b = right[key]
            if (a != null && b != null) {
                a == b
            } else {
                val present = a ?: b ?: ""
                present.isEmpty() || present == "0" || (key == "sort" && present == "update")
            }
        }

    private val dimensions = mapOf("tid" to "tid", "cid" to "cid", "city" to "city", "aud" to "audience", "end" to "is_end")

    private val sorts = mapOf(
        FeedSort.NEWEST to "update",
        FeedSort.POPULAR to "hits",
        FeedSort.TRENDING to "daily",
        FeedSort.RATING to "score",
    )

    fun parseFeedUrl(url: ComicUrl): FeedRequest? {
        if (url.encodedPath == "/top.php") {
            val rank = guaziRanks.entries.find { it.value.first == url.rawQuery.orEmpty() } ?: return null
            return FeedRequest(descriptor.id, section = rank.key)
        }
        val filters = dimensions.flatMap { (prefix, key) ->
            url.queryParameters(key).map { value -> prefix to value }
        }
        val terms = (url.queryParameters("keyword") + url.queryParameters("q")).filter(String::isNotBlank)
        if (terms.size + filters.size != 1) return null
        val page = (url.queryParameter("page") ?: "1").toIntOrNull()?.takeIf { it > 0 } ?: return null
        val section = filters.singleOrNull()?.let { (prefix, value) ->
            if (value.isEmpty() || !value.all(Char::isDigit)) return null
            "${prefix}_$value"
        }
        val sort = url.queryParameter("sort")?.lowercase()
        return FeedRequest(
            siteId = descriptor.id,
            query = terms.singleOrNull(),
            section = section,
            category = section,
            sort = sorts.entries.firstOrNull { it.value == sort }?.key ?: FeedSort.DEFAULT,
            page = page,
        )
    }

    /**
     * Recognises the site's own zero-result markers. A keyword page with no cards AND no marker is
     * a parser mismatch, not an empty gallery, and must not be shown as "0 条结果".
     */
    fun looksLikeEmptyState(doc: org.jsoup.nodes.Document, html: String): Boolean {
        val text = doc.text()
        return guaziEmptyStateMarkers.any { text.contains(it, ignoreCase = true) } || hasEmptyMarkup(html)
    }

    fun hasEmptyMarkup(html: String): Boolean =
        html.contains("未找到相关漫画", ignoreCase = true) ||
            html.contains("没有找到相关结果", ignoreCase = true) ||
            EMPTY_LIST_SELECTOR_REGEX.containsMatchIn(html)

    fun sectionTitle(section: String?): String =
        FeedTitles.sectionTitle(GuazimanhuaSitePlugin.SECTIONS, section, "最近更新", ignoreCase = true)

    fun isChapterUrl(url: String): Boolean =
        ComicUrl.parse(url)?.encodedPath?.endsWith("/chapter.php") == true

    fun extractComicId(url: String): String? {
        if (isChapterUrl(url)) return null
        val parsed = ComicUrl.parse(url) ?: return null
        parsed.queryParameter("id")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.let { return it }
        return parsed.pathSegments.lastOrNull()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    fun parseChapterPageIdentity(pageUrl: String): ChapterPageIdentity? {
        val parsed = ComicUrl.parse(pageUrl) ?: return null
        val chapterId = parsed.queryParameter("id")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        return ChapterPageIdentity(chapterId, pageIndex)
    }

    data class ChapterPageIdentity(val chapterId: String, val pageIndex: Int)
}

/** Feed-level empty-state markers (site copy when a category/search has no comics). */
internal val guaziEmptyStateMarkers = listOf(
    "暂无漫画",
    "暂无内容",
    "暂无数据",
    "空空如也",
    "无结果",
    "没有找到",
    "沒有找到",
    "没有相关",
    "沒有相關",
    "无相关漫画",
    "Nothing Found",
    "no results",
    "no data",
)

/** Structural empty marker (`<div class="empty-list">`-style nodes). */
private val EMPTY_LIST_SELECTOR_REGEX = Regex("""class=["'][^"']*empty[-_ ]?(list|state|result)""")
