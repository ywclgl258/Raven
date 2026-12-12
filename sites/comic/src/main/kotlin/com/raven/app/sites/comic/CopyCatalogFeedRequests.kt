package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeString

/** CopyManga feed/search request builders and paging. */
internal class CopyCatalogFeedRequests(
    private val descriptor: SiteDescriptor,
    private val apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
) {
    private val authorSlugCache = LruCache<String, String>(AUTHOR_CACHE_ENTRIES, AUTHOR_CACHE_TTL_MS)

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
        val authorSlug = if (scope == SearchScope.AUTHOR) resolveAuthorSlug(query) else null
        val results = when {
            scope == SearchScope.AUTHOR -> apiCopyOrHot(
                "comics",
                listOf(
                    "free_type" to "1",
                    "ordering" to ordering,
                    "author" to (authorSlug ?: query),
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

    /**
     * 按作者筛选只认 slug，而列表页给出的 author.path_word 常常就是显示名本身，
     * 直接把它当 `author=` 传会命中 0 条。这里先按名字检索一次，从命中条目里取出该作者的
     * 真实 slug（能取到就缓存，后续分页不再重复检索）。
     */
    private suspend fun resolveAuthorSlug(query: String): String? {
        authorSlugCache.get(query)?.let { return it }
        val results: JsonObject = try {
            apiCopyOrHot("search/comic", authorProbeParams(query))
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            // 解析失败时退回按显示名筛选（通常 0 条），至少留下可排查的痕迹。
            RavenLog.w("Mangacopy", "作者 slug 解析失败：${error.javaClass.simpleName}")
            return null
        }
        val slug = results.safeArray("list").orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(CopyHotParsers::comicObject) }
            .firstNotNullOfOrNull { comic -> matchedAuthorSlug(comic, query) }
            ?: return null
        authorSlugCache.put(query, slug)
        return slug
    }

    /**
     * 同一份检索结果会带出名字相近的其它作者（例如搜「伊緒直道」也返回「咲坂伊绪」），
     * 因此必须按名字精确命中才认这个 slug，否则会筛到别人的作品。
     */
    private fun matchedAuthorSlug(comic: JsonObject, query: String): String? =
        comic.safeArray("author").orEmpty().firstNotNullOfOrNull { element ->
            val author = element as? JsonObject ?: return@firstNotNullOfOrNull null
            if (!author.safeString("name").trim().equals(query.trim(), ignoreCase = true)) return@firstNotNullOfOrNull null
            author.safeString("path_word").takeIf(String::isNotBlank)
        }

    private fun authorProbeParams(query: String): List<Pair<String, String>> = listOf(
        "platform" to "3",
        "q" to query,
        "q_type" to "author",
        "limit" to AUTHOR_PROBE_LIMIT.toString(),
        "offset" to "0",
    )

    private companion object {
        private const val PAGE_SIZE = 30
        private const val AUTHOR_PROBE_LIMIT = 5
        private const val AUTHOR_CACHE_ENTRIES = 64
        private const val AUTHOR_CACHE_TTL_MS = 60 * 60 * 1_000L
    }
}

internal fun parseCopySummaryList(array: JsonArray?, descriptor: SiteDescriptor): List<MediaItem> =
    array.orEmpty().mapNotNull { entry ->
        (entry as? JsonObject)?.let { CopyHotApiSupport.parseComicSummary(it, SiteId.MANGACOPY, descriptor.baseUrl) }
    }
