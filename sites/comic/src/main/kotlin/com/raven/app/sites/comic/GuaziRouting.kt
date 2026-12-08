package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.HtmlUrlCleaner

/**
 * Feed URL construction, section titles, and URL/id routing for the 瓜子漫画 plugin.
 */
internal class GuaziRouting(
    private val descriptor: SiteDescriptor,
) {

    fun resolveFeedUrl(request: FeedRequest, page: Int, query: String): String {
        val section = request.section?.trim()?.lowercase().orEmpty()
        val sort = sortParam(request.sort)
            ?: if (query.isNotEmpty() || section == "popular") "hits" else "update"
        if (query.isNotEmpty()) {
            // Search must honour the selected sort; the site previously ignored it (fixed hits).
            return "${descriptor.baseUrl}/category.php?keyword=${HtmlUrlCleaner.encodeQueryParam(query)}" +
                "&sort=$sort&page=$page"
        }
        val params = mutableListOf<String>()
        val rawCategory = request.category?.trim()?.lowercase().orEmpty()
        val dimToken = section.takeIf {
            it.startsWith("cid_") || it.startsWith("city_") || it.startsWith("aud_") || it.startsWith("end_")
        } ?: rawCategory
        when {
            dimToken.startsWith("cid_") && dimToken.removePrefix("cid_").let { it.isNotEmpty() && it.all(Char::isDigit) } ->
                params += "cid=${dimToken.removePrefix("cid_")}"
            dimToken.startsWith("city_") && dimToken.removePrefix("city_").let { it.isNotEmpty() && it.all(Char::isDigit) } ->
                params += "city=${dimToken.removePrefix("city_")}"
            dimToken.startsWith("aud_") && dimToken.removePrefix("aud_").let { it.isNotEmpty() && it.all(Char::isDigit) } ->
                params += "audience=${dimToken.removePrefix("aud_")}"
            dimToken.startsWith("end_") && dimToken.removePrefix("end_").let { it.isNotEmpty() && it.all(Char::isDigit) } ->
                params += "is_end=${dimToken.removePrefix("end_")}"
            rawCategory.isNotEmpty() && rawCategory.all(Char::isDigit) ->
                params += "cid=$rawCategory"
        }
        params += "sort=$sort"
        params += "page=$page"
        return "${descriptor.baseUrl}/category.php?" + params.joinToString("&")
    }

    private fun sortParam(sort: FeedSort): String? = when (sort) {
        FeedSort.NEWEST -> "update"
        FeedSort.POPULAR -> "hits"
        FeedSort.TRENDING -> "daily"
        FeedSort.RATING -> "score"
        else -> null
    }

    /**
     * Recognises the site's own zero-result markers. A keyword page with no cards AND no marker is
     * a parser mismatch, not an empty gallery, and must not be shown as "0 条结果".
     */
    fun looksLikeEmptyState(doc: org.jsoup.nodes.Document, html: String): Boolean {
        val text = doc.text()
        return EMPTY_STATE_MARKERS.any { text.contains(it, ignoreCase = true) } ||
            html.contains("未找到相关漫画", ignoreCase = true) ||
            html.contains("没有找到相关结果", ignoreCase = true) ||
            EMPTY_LIST_SELECTOR_REGEX.containsMatchIn(html)
    }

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
private val EMPTY_STATE_MARKERS = listOf(
    "暂无漫画",
    "暂无内容",
    "无结果",
    "没有找到",
    "沒有找到",
    "无相关漫画",
    "Nothing Found",
    "no results",
    "no data",
)

/** Structural empty marker (`<div class="empty-list">`-style nodes). */
private val EMPTY_LIST_SELECTOR_REGEX = Regex("""class=["'][^"']*empty[-_ ]?(list|state|result)""")
