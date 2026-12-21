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
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeoutOrNull

internal fun relamanhuaSeriesSource(plugin: RelamanhuaSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        plugin.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
}

private class RelaHomeShelves(
    val discover: CopyHomeRows?,
    val rankFallback: List<MediaItem>,
)

internal fun relamanhuaFeedSource(plugin: RelamanhuaSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest = FeedRequest(siteId = SiteId.RELAMANHUA, section = "latest", sort = FeedSort.NEWEST)
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(latestRequest) },
            loadSecondary = {
                val discover = optionalShelf("推荐") {
                    plugin.apiDecoded("h5/discoverIndex/freeComic", listOf("platform" to "3", "_update" to "true")) {
                        it.home(plugin.descriptor)
                    }
                }
                val fallback = if (discover?.rankDay.isNullOrEmpty()) {
                    optionalShelf("日榜") { plugin.catalog.browse(FeedRequest(plugin.id, section = "rank_day")).items.take(10) }.orEmpty()
                } else emptyList()
                RelaHomeShelves(discover = discover, rankFallback = fallback)
            },
            assemble = { primary, secondary ->
                val discover = secondary?.discover
                val recs = discover?.recs.orEmpty()
                val rank = discover?.rankDay.orEmpty().ifEmpty { secondary?.rankFallback.orEmpty() }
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
                    shelf("finish", "已完结", discover?.finished.orEmpty())
                }
                HomeFeed(
                    siteId = plugin.id, heroItems = discover?.banners.orEmpty().ifEmpty { recs.take(6) },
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
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return plugin.catalog.search(request)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val pathWord = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.RELAMANHUA)
            return plugin.loadChapterFeed(pathWord)
        }
        return plugin.catalog.browse(request)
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
    override suspend fun search(request: FeedRequest): FeedPage = plugin.catalog.search(request)

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }
}
