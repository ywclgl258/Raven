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
    private val searchFlow = CopyHotSearchFlow(
        pageSize = PAGE_SIZE,
        api = apiCopyOrHot,
        parseList = { array -> parseCopySummaryList(array, descriptor) },
    )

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
        val rawList = results.safeArray("list")
        val items = parseCopySummaryList(rawList, descriptor)
        // 空数组是真实空页（末页 / 作者名下无作品 / 冷门题材）；list 键缺失或条目形状全变才是结构变化。
        if (rawList == null || (items.isEmpty() && rawList.isNotEmpty())) {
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
        val dateType = section.removePrefix("rank_")
        val title = copyHotRankTitles.getValue(section)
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
    ): FeedPage = searchFlow.search(query, page, scope, sort)

    private companion object {
        private const val PAGE_SIZE = 30
    }
}

internal fun parseCopySummaryList(array: JsonArray?, descriptor: SiteDescriptor): List<MediaItem> =
    array.orEmpty().mapNotNull { entry ->
        (entry as? JsonObject)?.let { CopyHotApiSupport.parseComicSummary(it, SiteId.MANGACOPY, descriptor.baseUrl) }
    }
