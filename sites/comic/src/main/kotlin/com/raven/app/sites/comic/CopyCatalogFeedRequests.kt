package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class CopyCatalogRoute(
    val path: String,
    val title: String,
    val params: List<Pair<String, String>>,
)

internal fun RustParsers.Frame.copyCatalogParams(): List<Pair<String, String>> = buildList {
    while (hasRemaining()) add(text() to text())
}

internal typealias CopyFeedRequest = suspend (String, List<Pair<String, String>>) -> CopyFeedRows

internal data class CopyFeedRows(
    val items: List<MediaItem>, val rowCount: Int?, val total: Int?, val offset: Int?,
)

internal data class CopyHomeRows(
    val banners: List<MediaItem>,
    val recs: List<MediaItem>,
    val rankDay: List<MediaItem>,
    val newest: List<MediaItem>,
    val finished: List<MediaItem>,
    val newestCount: Int = newest.size,
)

internal fun JsonObject.homeRows(descriptor: SiteDescriptor): CopyHomeRows {
    val hot = descriptor.id == SiteId.RELAMANHUA
    val prefix = if (hot) RelamanhuaSitePlugin.WEB_COMIC_PREFIX else "/comic"
    fun shelf(key: String) = parseCopySummaryList(homeList(this, key), descriptor, prefix)
    val banners = if (hot) shelf("banners") else safeArray("banners").orEmpty().mapNotNull {
        val banner = it as? JsonObject ?: return@mapNotNull null
        if ((banner.safeInt("type") ?: 1) != 1) return@mapNotNull null
        val comic = banner.safeObject("comic") ?: return@mapNotNull null
        CopyHotApiSupport.parseComicSummary(comic, descriptor.id, descriptor.baseUrl)
    }
    return CopyHomeRows(
        banners, shelf(if (hot) "recs" else "recComics"), shelf("rankDayComics"),
        if (hot) emptyList() else shelf("newComics"), shelf("finishComics"),
        if (hot) 0 else homeList(this, "newComics").orEmpty().size,
    )
}

internal fun JsonObject.feedRows(descriptor: SiteDescriptor): CopyFeedRows {
    val prefix = if (descriptor.id == SiteId.RELAMANHUA) RelamanhuaSitePlugin.WEB_COMIC_PREFIX else "/comic"
    val rows = safeArray("list")
    return CopyFeedRows(parseCopySummaryList(rows, descriptor, prefix), rows?.size, safeInt("total"), safeInt("offset"))
}

internal fun SiteException.canUseLegacyCatalog() =
    this is SiteException.Network || this is SiteException.ParseError ||
        this is SiteException.NotFound || this is SiteException.TlsError

internal class CopyCatalogFeedRequests(
    private val descriptor: SiteDescriptor,
    api: suspend (String, List<Pair<String, String>>) -> JsonObject,
    private val legacyFeed: CopyFeedRequest? = null,
    private val feed: CopyFeedRequest,
) {
    private val hot = descriptor.id == SiteId.RELAMANHUA
    private val pageSize = if (hot) PAGE_SIZE else 21
    private val search = CopyHotSearchFlow(
        pageSize = PAGE_SIZE,
        api = api,
        feed = feed,
    )

    suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) return search.search(query, request.page.coerceAtLeast(1), request.scope, request.sort)
        val theme = CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
            ?: throw SiteException.ParseError("${descriptor.displayName}搜索关键词不能为空", siteId = descriptor.id)
        return browse(request, theme)
    }

    suspend fun browse(request: FeedRequest, themeSearch: String? = null): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val section = if (themeSearch != null) "" else request.section?.trim()?.lowercase().orEmpty()
        val theme = themeSearch ?: section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
            ?: CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
        val cursor = request.cursor?.takeIf { !hot && page > 1 }
        val start = cursor?.substringAfter(':', "")?.toIntOrNull()?.takeIf { it > 0 }
        val legacy = section == "latest" && theme == null && request.sort != FeedSort.POPULAR &&
            start != null && cursor.substringBefore(':') == "comics"
        val defaultOffset = pageOffset(page, pageSize)
        val route = route(
            if (legacy) "" else section, if (legacy) FeedSort.NEWEST else request.sort, theme,
            start?.toLong() ?: defaultOffset, themeSearch != null,
        )
        if (start != null && cursor.substringBefore(':') != route.path) {
            return browse(request.copy(cursor = null), themeSearch)
        }
        val offset = start?.toLong() ?: defaultOffset
        try {
            return load(route, page, offset, feed, themeSearch != null)
        } catch (error: SiteException) {
            if (route.path != "update/newest" || !error.canUseLegacyCatalog()) throw error
            RavenLog.w("Mangacopy", "最新更新接口不可用，改用按更新时间排序的漫画列表 (${error.javaClass.simpleName})")
            return legacyLatest(page, offset, error)
        }
    }

    suspend fun legacyLatest(page: Int = 1, offset: Long = 0, original: SiteException? = null): FeedPage {
        val route = route("", FeedSort.NEWEST, null, offset, false)
        return try {
            load(route, page, offset, requireNotNull(legacyFeed), false)
        } catch (error: SiteException) {
            if (original == null || original === error || !error.canUseLegacyCatalog()) throw error
            if (error is SiteException.NotFound || original !is SiteException.NotFound && error !is SiteException.ParseError) {
                original.addSuppressed(error)
                throw original
            }
            error.addSuppressed(original)
            throw error
        }
    }

    private suspend fun load(
        route: CopyCatalogRoute, page: Int, offset: Long, fetch: CopyFeedRequest, themeSearch: Boolean,
    ): FeedPage {
        val result = fetch(route.path, route.params)
        val items = result.items
        val catalog = route.path == "comics"
        val malformed = result.rowCount == null || (result.rowCount > 0 && items.isEmpty())
        if (malformed && (!hot || catalog && !themeSearch)) {
            throw SiteException.ParseError("${descriptor.displayName}列表结构不可识别", siteId = descriptor.id)
        }
        if (hot) {
            val total = result.total ?: if (catalog) 0 else items.size
            val actualOffset = if (catalog) result.offset?.toLong() ?: offset else offset
            return offsetFeedPage(items, page, actualOffset, total, route.title, stopOnEmpty = !catalog)
        }
        val actual = result.offset?.toLong() ?: offset
        val rows = result.rowCount ?: items.size
        val total = result.total ?: 0
        val next = RustParsers.request(335, {
            int(page)
            long(offset)
            long(actual)
            int(rows)
            int(items.size)
            int(total)
        }) { long() } ?: when {
            items.isEmpty() -> 0L
            actual != offset || rows < items.size -> -1L
            page < Int.MAX_VALUE && offset + rows < total -> offset + rows
            else -> 0L
        }
        if (next < 0) {
            throw SiteException.ParseError("拷贝漫画列表分页位置异常", siteId = descriptor.id)
        }
        val more = next > 0
        return FeedPage(
            items = items, title = route.title, totalCount = result.total, hasMore = more,
            nextPage = if (more) page + 1 else null,
            nextCursor = if (more) "${route.path}:$next" else null,
        )
    }

    private fun route(
        section: String, sort: FeedSort, theme: String?, offset: Long, themeSearch: Boolean,
    ): CopyCatalogRoute {
        val themeName = CopyHotApiSupport.THEMES.firstOrNull { it.first == theme }?.second ?: theme
        val ranking = copyHotRankTitles[section]
        val popular = section == "popular" || sort == FeedSort.POPULAR ||
            (!hot && sort == FeedSort.DEFAULT && section != "latest" && section != "finish")
        RustParsers.request(380, {
            flag(hot)
            text(section)
            flag(popular)
            int(pageSize)
            long(offset)
            flag(theme != null)
            if (theme != null) text(theme)
            text(themeName.orEmpty())
            text(ranking.orEmpty())
            flag(themeSearch)
        }) {
            val path = text().also { require(it == "comics" || it == "recs" || it == "ranks" || it == "update/newest") }
            CopyCatalogRoute(path, text(), copyCatalogParams())
        }?.let { return it }

        val size = pageSize.toString()
        val start = offset.toString()
        val paging = listOf("limit" to size, "offset" to start)
        val platform = "platform" to "3"
        if (!hot && section == "latest" && !popular && theme == null) {
            return CopyCatalogRoute("update/newest", "最近更新", listOf("date" to "") + paging + platform)
        }
        if (section == "recs") {
            return if (hot) {
                CopyCatalogRoute("recs", "推荐", listOf("pos" to "2201202", "free_type" to "1") + paging)
            } else {
                CopyCatalogRoute("recs", "推荐漫画", listOf("pos" to "3200102") + paging + platform)
            }
        }
        if (ranking != null) {
            val params = listOf("type" to "1", "date_type" to section.removePrefix("rank_"), "audience_type" to "male")
            return CopyCatalogRoute("ranks", ranking, params + paging + platform)
        }
        val title = when {
            section == "finish" -> "已完结"
            themeName != null -> themeName
            popular -> "人气"
            else -> "最近更新"
        }
        val params = buildList {
            add("free_type" to "1")
            if (!hot) addAll(paging)
            add("ordering" to if (popular) "-popular" else "-datetime_updated")
            if (hot && themeSearch && theme != null) add("theme" to theme)
            if (hot) addAll(paging)
            if (!hot || themeSearch) add(platform)
            if (theme != null && (if (hot) !themeSearch else theme.isNotBlank())) add("theme" to theme)
            if (section == "finish") add("top" to "finish")
        }
        return CopyCatalogRoute("comics", title, params)
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

internal fun parseCopySummaryList(
    array: JsonArray?,
    descriptor: SiteDescriptor,
    prefix: String = "/comic",
): List<MediaItem> {
    if (array.isNullOrEmpty()) return emptyList()
    return CopyHotParsers.nativeSummaries(array, descriptor.id, descriptor.baseUrl, prefix)
        ?: array.mapNotNull { entry ->
            (entry as? JsonObject)?.let {
                CopyHotApiSupport.parseComicSummary(it, descriptor.id, descriptor.baseUrl, prefix)
            }
        }
}
