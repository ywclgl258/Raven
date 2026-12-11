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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeArray

internal fun baozimhSeriesSource(plugin: BaozimhSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        plugin.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
}

internal fun baozimhFeedSource(plugin: BaozimhSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val newRequest = FeedRequest(siteId = SiteId.BAOZIMH, section = "new")
        val newest = runCatching { loadFeed(newRequest) }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
        val popularRequest = FeedRequest(siteId = SiteId.BAOZIMH, section = "popular", sort = FeedSort.POPULAR)
        val popular = loadFeed(popularRequest)
        val newSection = newest?.takeIf { it.items.isNotEmpty() }?.let { page ->
            FeedSection(
                id = "new",
                title = "最新上架",
                items = page.items,
                seeAllRequest = newRequest,
            )
        }
        return HomeFeed(
            siteId = SiteId.BAOZIMH,
            heroItems = popular.items.take(6),
            sections = listOfNotNull(newSection),
            primaryFeedPage = popular,
            primaryFeedRequest = popularRequest,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return plugin.searchComics(query)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val comicId = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.BAOZIMH)
            return plugin.loadChapterFeed(comicId)
        }
        if (section == "new") {
            return plugin.loadNewReleasesFeed()
        }

        var type = "all"
        var region = "all"
        var state = "all"
        val effectiveFilter = section.takeIf {
            it == "ongoing" || it == "completed" || it.startsWith("region_") || it.startsWith("type_")
        } ?: request.category?.trim()?.lowercase().orEmpty().ifBlank {
            request.advancedFilters.category?.trim()?.lowercase().orEmpty()
        }
        when {
            effectiveFilter == "ongoing" -> state = "serial"
            effectiveFilter == "completed" -> state = "pub"
            effectiveFilter.startsWith("region_") -> region = effectiveFilter.removePrefix("region_")
            effectiveFilter.startsWith("type_") -> type = effectiveFilter.removePrefix("type_")
            effectiveFilter.isNotEmpty() -> {
                val matchedType = BaozimhSitePlugin.TYPE_NAME_TO_SLUG[effectiveFilter]
                if (matchedType != null) type = matchedType
            }
        }
        return plugin.withMirror { host ->
            val url = ComicUrl.requireParse("https://$host/api/bzmhq/amp_comic_list", siteId = SiteId.BAOZIMH)
                .addQueryParameter("type", type)
                .addQueryParameter("region", region)
                .addQueryParameter("state", state)
                .addQueryParameter("filter", "*")
                .addQueryParameter("page", page.toString())
                .addQueryParameter("limit", BaozimhSitePlugin.PAGE_SIZE.toString())
                .addQueryParameter("language", "tw")
                .addQueryParameter("__amp_source_origin", "https://$host")
                .toString()
            val resp = plugin.executeTextChecked(url, host, com.raven.app.core.sitespi.SiteRequestKind.API)
            val root = runCatching { plugin.json.parseToJsonElement(resp).jsonObject }.getOrNull()
                ?: throw SiteException.ParseError("包子漫畫列表 JSON 格式异常", siteId = SiteId.BAOZIMH)
            val entries = root.safeArray("items")
                ?: throw SiteException.ParseError("包子漫畫列表缺少条目字段", siteId = SiteId.BAOZIMH)
            val items = entries.mapNotNull { (it as? JsonObject)?.let(plugin.parser::parseAmpComic) }
            if (entries.isNotEmpty() && items.isEmpty()) {
                throw SiteException.ParseError("包子漫畫列表结构变更", siteId = SiteId.BAOZIMH)
            }
            val hasNext = items.isNotEmpty() &&
                (root.safeString("next").isNotBlank() || ("next" !in root && items.size >= BaozimhSitePlugin.PAGE_SIZE))
            FeedPage(
                items = items,
                hasMore = hasNext,
                nextPage = if (hasNext) page + 1 else null,
                title = plugin.sectionTitle(section),
            )
        }
    }

    /**
     * `amp_comic_list` accepts type/region/state/page only — no sort parameter exists, `/search`
     * ignores ordering, and `/list/new` is a fixed newest view. Each entry therefore advertises
     * exactly the ordering its URL implicitly produces, so the UI never offers a no-op choice.
     */
    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        !request.query.isNullOrBlank() -> listOf(FeedSort.RELEVANCE)
        request.section?.trim()?.lowercase() == "new" -> listOf(FeedSort.NEWEST)
        else -> listOf(FeedSort.POPULAR)
    }
}

internal fun baozimhSearchSource(plugin: BaozimhSitePlugin): SearchSource = object : SearchSource {
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) {
            throw SiteException.ParseError("包子漫畫搜索关键词不能为空", siteId = SiteId.BAOZIMH)
        }
        return plugin.searchComics(query)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.RELEVANCE)
}
