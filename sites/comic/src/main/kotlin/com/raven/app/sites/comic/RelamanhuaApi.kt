package com.raven.app.sites.comic

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeArray

internal suspend fun RelamanhuaSitePlugin.loadRankFeed(section: String, page: Int): FeedPage {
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
    val offset = pageOffset(page, RelamanhuaSitePlugin.PAGE_SIZE)
    val results = api(
        path = "ranks",
        query = listOf(
            "type" to "1",
            "date_type" to dateType,
            "audience_type" to "male",
            "limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString(),
            "offset" to offset.toString(),
            "platform" to "3",
        ),
    )
    val items = parseSummaryList(results.safeArray("list"))
    val total = results.safeInt("total") ?: items.size
    return offsetFeedPage(items, page, offset, total, title, stopOnEmpty = true)
}

internal suspend fun RelamanhuaSitePlugin.searchComics(
    query: String,
    page: Int,
    scope: SearchScope,
    sort: FeedSort = FeedSort.DEFAULT,
): FeedPage {
    val offset = pageOffset(page, RelamanhuaSitePlugin.PAGE_SIZE)
    val ordering = if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"
    val resolvedTheme = if (scope == SearchScope.TAG) CopyHotApiSupport.resolveThemeSlug(query) else null
    val results = when {
        scope == SearchScope.AUTHOR -> api(
            path = "comics",
            query = listOf(
                "free_type" to "1",
                "ordering" to ordering,
                "author" to query,
                "limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString(),
                "offset" to offset.toString(),
            ),
        )
        resolvedTheme != null -> api(
            path = "comics",
            query = listOf(
                "free_type" to "1",
                "ordering" to ordering,
                "theme" to resolvedTheme,
                "limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString(),
                "offset" to offset.toString(),
            ),
        )
        else -> api(
            path = "search/comic",
            query = listOf(
                "platform" to "3",
                "q" to query,
                "q_type" to "",
                "free_type" to "1",
                "limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString(),
                "offset" to offset.toString(),
            ),
        )
    }
    val items = parseSummaryList(results.safeArray("list"))
    val total = results.safeInt("total") ?: 0
    val resolvedOffset = results.safeInt("offset")?.toLong() ?: offset
    return offsetFeedPage(items, page, resolvedOffset, total, query)
}

internal suspend fun RelamanhuaSitePlugin.fetchComments(comicUuid: String): List<CommentItem> =
    runCatching {
        val results = api(
            path = "comments",
            query = listOf(
                "comic_id" to comicUuid,
                "limit" to "20",
                "offset" to "0",
                "platform" to "3",
            ),
        )
        CopyHotApiSupport.parseComments(results)
    }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())

internal fun RelamanhuaSitePlugin.parseSummaryList(array: JsonArray?): List<MediaItem> =
    array.orEmpty().mapNotNull { el ->
        (el as? JsonObject)?.let {
            CopyHotApiSupport.parseComicSummary(
                it,
                SiteId.RELAMANHUA,
                descriptor.baseUrl,
                RelamanhuaSitePlugin.WEB_COMIC_PREFIX,
            )
        }
    }

internal suspend fun RelamanhuaSitePlugin.fetchComicDetailResults(pathWord: String): JsonObject =
    detailCache.getOrPutSuspend(pathWord) {
        api("comic2/$pathWord", listOf("platform" to "3"))
    }

internal suspend fun RelamanhuaSitePlugin.loadChapters(
    pathWord: String,
    groups: JsonObject?,
    forceRefresh: Boolean = false,
): List<CopyHotApiSupport.ChapterEntry> {
    if (!forceRefresh) {
        chapterListCache.get(pathWord)?.let { return it }
    }
    val chapters = loadCopyHotChapters(descriptor, groups) { groupPath, offset, limit ->
        api(
            "comic/$pathWord/group/$groupPath/chapters",
            listOf(
                "limit" to limit.toString(),
                "offset" to offset.toString(),
            ),
        )
    }
    if (chapters.isNotEmpty()) {
        chapterListCache.put(pathWord, chapters)
    }
    return chapters
}
