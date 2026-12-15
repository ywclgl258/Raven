package com.raven.app.sites.comic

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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray

internal fun relamanhuaSeriesSource(plugin: RelamanhuaSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        plugin.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
}

internal fun relamanhuaFeedSource(plugin: RelamanhuaSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val latestRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "latest", sort = FeedSort.NEWEST)
        val discover = runCatching {
            plugin.api("h5/discoverIndex/freeComic", listOf("platform" to "3", "_update" to "true"))
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()

        if (discover != null) {
            val banners = discover.safeArray("banners").orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val comic = obj.safeObject("comic") ?: return@mapNotNull null
                CopyHotApiSupport.parseComicSummary(
                    comic,
                    SiteId.RELAMANHUA,
                    plugin.descriptor.baseUrl,
                    RelamanhuaSitePlugin.WEB_COMIC_PREFIX,
                )
            }
            val recs = plugin.parseSummaryList(discover.safeObject("recs")?.safeArray("list"))
            val rankDay = plugin.parseSummaryList(discover.safeObject("rankDayComics")?.safeArray("list"))
            val finished = plugin.parseSummaryList(discover.safeObject("finishComics")?.safeArray("list"))
            val primary = loadFeed(latestRequest)
            val sections = buildList {
                if (recs.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "recs",
                            title = "站点推荐",
                            subtitle = "阅读权限以当前章节为准",
                            items = recs,
                            seeAllRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "recs"),
                        ),
                    )
                }
                if (rankDay.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "rank_day",
                            title = "日榜热门",
                            subtitle = "查看全部为男频榜",
                            items = rankDay,
                            seeAllRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "rank_day"),
                            isRanked = true,
                        ),
                    )
                }
                if (finished.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "finish",
                            title = "已完结",
                            items = finished,
                            seeAllRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "finish"),
                        ),
                    )
                }
            }
            return HomeFeed(
                siteId = SiteId.RELAMANHUA,
                heroItems = banners.ifEmpty { recs.take(6) },
                sections = sections,
                primaryFeedPage = primary,
                primaryFeedRequest = latestRequest,
            )
        }
        return HomeFeed(
            siteId = SiteId.RELAMANHUA,
            primaryFeedPage = loadFeed(latestRequest),
            primaryFeedRequest = latestRequest,
        )
    }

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
        val items = plugin.parseSummaryList(results.safeArray("list"))
        if (items.isEmpty()) {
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
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) {
            throw SiteException.ParseError("热辣漫画搜索关键词不能为空", siteId = SiteId.RELAMANHUA)
        }
        return plugin.searchComics(query, request.page.coerceAtLeast(1), request.scope, request.sort)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }
}
