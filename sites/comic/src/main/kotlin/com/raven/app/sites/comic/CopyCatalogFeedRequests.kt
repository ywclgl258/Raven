package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray

/** CopyManga feed/search request builders and paging. */
internal class CopyCatalogFeedRequests(
    private val descriptor: SiteDescriptor,
    private val apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
) {
    suspend fun loadComicsFeed(
        page: Int,
        ordering: String,
        theme: String?,
        top: String?,
        title: String,
    ): FeedPage {
        val requestedOffset = pageOffset(page, PAGE_SIZE)
        val params = buildList {
            add("free_type" to "1")
            add("ordering" to ordering)
            add("limit" to PAGE_SIZE.toString())
            add("offset" to requestedOffset.toString())
            add("platform" to "3")
            if (!theme.isNullOrBlank()) add("theme" to theme)
            if (!top.isNullOrBlank()) add("top" to top)
        }
        val results = apiCopyOrHot("comics", params)
        val items = parseCopySummaryList(results.safeArray("list"), descriptor)
        if (items.isEmpty()) {
            throw SiteException.ParseError(
                "拷贝漫画列表结构不可识别",
                siteId = SiteId.MANGACOPY,
            )
        }
        val total = results.safeInt("total") ?: 0
        val offset = results.safeInt("offset")?.toLong() ?: requestedOffset
        return offsetFeedPage(items, page, offset, total, title)
    }

    suspend fun loadRecsFeed(page: Int): FeedPage {
        val offset = pageOffset(page, PAGE_SIZE)
        val results = apiCopyOrHot(
            "recs",
            listOf(
                "pos" to "3200102",
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "platform" to "3",
            ),
        )
        val items = parseCopySummaryList(results.safeArray("list"), descriptor)
        val total = results.safeInt("total") ?: items.size
        return offsetFeedPage(items, page, offset, total, "推荐漫画", stopOnEmpty = true)
    }

    suspend fun loadRankFeed(section: String, page: Int): FeedPage {
        val dateType = when (section) {
            "rank_week" -> "week"
            "rank_month" -> "month"
            "rank_total" -> "total"
            else -> "day"
        }
        val title = when (dateType) {
            "week" -> "周榜"
            "month" -> "月榜"
            "total" -> "总榜"
            else -> "日榜"
        }
        val offset = pageOffset(page, PAGE_SIZE)
        val results = apiCopyOrHot(
            "ranks",
            listOf(
                "type" to "1",
                "date_type" to dateType,
                "audience_type" to "male",
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "platform" to "3",
            ),
        )
        val items = parseCopySummaryList(results.safeArray("list"), descriptor)
        val total = results.safeInt("total") ?: items.size
        return offsetFeedPage(items, page, offset, total, title, stopOnEmpty = true)
    }

    suspend fun searchComics(
        query: String,
        page: Int,
        scope: SearchScope,
        sort: FeedSort = FeedSort.DEFAULT,
    ): FeedPage {
        val offset = pageOffset(page, PAGE_SIZE)
        val ordering = if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"
        val resolvedTheme = if (scope == SearchScope.TAG) CopyHotApiSupport.resolveThemeSlug(query) else null
        val results = when {
            scope == SearchScope.AUTHOR -> apiCopyOrHot(
                "comics",
                listOf(
                    "free_type" to "1",
                    "ordering" to ordering,
                    "author" to query,
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                    "platform" to "3",
                ),
            )
            resolvedTheme != null -> apiCopyOrHot(
                "comics",
                listOf(
                    "free_type" to "1",
                    "ordering" to ordering,
                    "theme" to resolvedTheme,
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                    "platform" to "3",
                ),
            )
            else -> apiCopyOrHot(
                "search/comic",
                listOf(
                    "platform" to "3",
                    "q" to query,
                    "q_type" to "",
                    "free_type" to "1",
                    "limit" to PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                ),
            )
        }
        val items = parseCopySummaryList(results.safeArray("list"), descriptor)
        val total = results.safeInt("total") ?: 0
        val resolvedOffset = results.safeInt("offset")?.toLong() ?: offset
        return offsetFeedPage(items, page, resolvedOffset, total, query)
    }

    private companion object {
        private const val PAGE_SIZE = 30
    }
}

internal fun parseCopySummaryList(array: JsonArray?, descriptor: SiteDescriptor): List<MediaItem> =
    array.orEmpty().mapNotNull { entry ->
        (entry as? JsonObject)?.let { CopyHotApiSupport.parseComicSummary(it, SiteId.MANGACOPY, descriptor.baseUrl) }
    }
