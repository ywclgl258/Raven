package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

internal fun relamanhuaSeriesSource(plugin: RelamanhuaSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        plugin.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
}

private class RelaHomeShelves(
    val discover: JsonObject,
    val rankFallback: List<MediaItem>,
)

internal fun relamanhuaFeedSource(plugin: RelamanhuaSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "latest", sort = FeedSort.NEWEST)
        fun items(discover: JsonObject, field: String) = plugin.parseSummaryList(homeList(discover, field))
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(latestRequest) },
            loadSecondary = {
                val discover = optionalShelf("推荐") {
                    plugin.api("h5/discoverIndex/freeComic", listOf("platform" to "3", "_update" to "true"))
                } ?: JsonObject(emptyMap())
                val fallback = if (items(discover, "rankDayComics").isEmpty()) {
                    optionalShelf("日榜") { plugin.loadRankFeed("rank_day", 1).items.take(10) }.orEmpty()
                } else emptyList()
                RelaHomeShelves(discover = discover, rankFallback = fallback)
            },
            assemble = { primary, secondary ->
                val discover = secondary?.discover ?: JsonObject(emptyMap())
                val recs = items(discover, "recs")
                val rank = items(discover, "rankDayComics").ifEmpty { secondary?.rankFallback.orEmpty() }
                val shelves = buildList {
                    fun shelf(id: String, title: String, items: List<MediaItem>, subtitle: String = "") {
                        if (items.isEmpty()) return
                        add(FeedSection(
                            id = id, title = title, subtitle = subtitle, items = items,
                            seeAllRequest = FeedRequest(siteId = plugin.id, section = id),
                            isRanked = id in copyHotRankTitles,
                        ))
                    }
                    shelf("recs", "站点推荐", recs, "阅读权限以当前章节为准")
                    shelf("rank_day", "日榜热门", rank, "查看全部为男频榜")
                    shelf("finish", "已完结", items(discover, "finishComics"))
                }
                HomeFeed(
                    siteId = plugin.id, heroItems = items(discover, "banners").ifEmpty { recs.take(6) },
                    sections = shelves, primaryFeedPage = primary, primaryFeedRequest = latestRequest,
                )
            },
        )
    }

    private suspend fun <T> optionalShelf(label: String, fetch: suspend () -> T): T? =
        suspendRunCatching { withTimeoutOrNull(3_000) { fetch() } }
            .onFailure {
                if (it is SiteException.Cancelled) throw it
                RavenLog.w("Relamanhua", "$label 加载失败 (${it.javaClass.simpleName})")
            }.getOrNull()

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return plugin.searchComics(query, page, request.scope, request.sort)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val pathWord = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.RELAMANHUA)
            return plugin.loadChapterFeed(pathWord)
        }
        if (section == "recs") {
            val offset = pageOffset(page, RelamanhuaSitePlugin.PAGE_SIZE)
            val results = plugin.api(
                path = "recs",
                query = listOf(
                    "pos" to "2201202",
                    "free_type" to "1",
                    "limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString(),
                    "offset" to offset.toString(),
                ),
            )
            val items = plugin.parseSummaryList(results.safeArray("list"))
            val total = results.safeInt("total") ?: items.size
            return offsetFeedPage(items, page, offset, total, "推荐", stopOnEmpty = true)
        }
        if (section in copyHotRankTitles) {
            return plugin.loadRankFeed(section, page)
        }

        val isFinish = section == "finish"
        val theme = section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
            ?: CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
        val ordering = if (section == "popular" || request.sort == FeedSort.POPULAR) {
            "-popular"
        } else {
            "-datetime_updated"
        }
        val offset = pageOffset(page, RelamanhuaSitePlugin.PAGE_SIZE)
        val params = buildList {
            add("free_type" to "1")
            add("ordering" to ordering)
            add("limit" to RelamanhuaSitePlugin.PAGE_SIZE.toString())
            add("offset" to offset.toString())
            if (theme != null) add("theme" to theme)
            if (isFinish) add("top" to "finish")
        }
        val results = plugin.api("comics", params)
        val rawList = results.safeArray("list")
        val items = plugin.parseSummaryList(rawList)
        // 空数组是真实空页（末页 / 冷门题材）；list 键缺失或条目形状全变才是结构变化。
        if (rawList == null || (items.isEmpty() && rawList.isNotEmpty())) {
            throw SiteException.ParseError("热辣漫画列表结构不可识别", siteId = SiteId.RELAMANHUA)
        }
        val total = results.safeInt("total") ?: 0
        val resolvedOffset = results.safeInt("offset")?.toLong() ?: offset
        val title = when {
            isFinish -> "已完结"
            theme != null -> CopyHotApiSupport.THEMES.firstOrNull { it.first == theme }?.second ?: theme
            ordering == "-popular" -> "人气"
            else -> "最近更新"
        }
        return offsetFeedPage(items, page, resolvedOffset, total, title)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        request.section?.startsWith("rank_") == true || request.section == "recs" -> listOf(FeedSort.POPULAR)
        !request.query.isNullOrBlank() -> plugin.searchSource.supportedSearchSorts(request.scope)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }
}

internal fun relamanhuaSearchSource(plugin: RelamanhuaSitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        val page = request.page.coerceAtLeast(1)
        if (query.isEmpty()) {
            // 空关键词 + 分类筛选：路由到题材列表 `/api/v3/comics?theme=`，让 CATEGORY 过滤真正生效。
            val theme = CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
                ?: throw SiteException.ParseError("热辣漫画搜索关键词不能为空", siteId = SiteId.RELAMANHUA)
            return plugin.loadThemeFeed(theme, page, request.sort)
        }
        return plugin.searchComics(query, page, request.scope, request.sort)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }
}
