package com.raven.app.sites.comic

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
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.copyAccountSections
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** CopyManga work metadata, chapter lists and browse surfaces shared by both API transports. */
internal class CopyCatalogSource(

    private val descriptor: SiteDescriptor,
    clockMs: () -> Long,
    private val apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
) : FeedSource, SearchSource, SeriesSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)

    private val feeds = CopyCatalogFeedRequests(descriptor, apiCopyOrHot)
    private val detailApi = CopyCatalogDetailApi(descriptor, clockMs, apiCopyOrHot)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        val latestRequest = FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", sort = FeedSort.NEWEST)
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(latestRequest) },
            loadSecondary = {
                runCatching { apiCopyOrHot("h5/homeIndex2", listOf("platform" to "3")) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            },
            assemble = { primary, homeData ->
                if (homeData == null) {
                    HomeFeed(
                        siteId = SiteId.MANGACOPY,
                        primaryFeedPage = primary,
                        primaryFeedRequest = latestRequest,
                    )
                } else {
                    val banners = homeData.safeArray("banners").orEmpty().mapNotNull { el ->
                        val obj = el as? JsonObject ?: return@mapNotNull null
                        val comic = obj.safeObject("comic") ?: return@mapNotNull null
                        CopyHotApiSupport.parseComicSummary(comic, SiteId.MANGACOPY, descriptor.baseUrl)
                    }
                    val recs = parseCopySummaryList(homeList(homeData, "recComics"), descriptor)
                    val rankDay = parseCopySummaryList(homeList(homeData, "rankDayComics"), descriptor)
                    val newest = parseCopySummaryList(homeList(homeData, "newComics"), descriptor)
                    val finished = parseCopySummaryList(homeList(homeData, "finishComics"), descriptor)

                    val sections = buildList {
                        fun addShelf(id: String, title: String, items: List<MediaItem>, isRanked: Boolean = false) {
                            if (items.isEmpty()) return
                            val request = latestRequest.takeIf { it.section == id }
                                ?: FeedRequest(siteId = SiteId.MANGACOPY, section = id)
                            add(
                                FeedSection(
                                    id = id, title = title, items = items, seeAllRequest = request, isRanked = isRanked,
                                    subtitle = if (isRanked) "查看全部为男频榜" else "",
                                ),
                            )
                        }
                        addShelf("recs", "推荐漫画", recs)
                        addShelf("rank_day", "日榜热门", rankDay, isRanked = true)
                        addShelf("latest", "最近更新", newest)
                        addShelf("finish", "已完结", finished)
                    }
                    HomeFeed(
                        siteId = SiteId.MANGACOPY,
                        heroItems = banners.ifEmpty { recs.take(6) },
                        sections = sections,
                        primaryFeedPage = primary,
                        primaryFeedRequest = latestRequest,
                    )
                }
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return feeds.searchComics(query, page, request.scope, request.sort)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val pathWord = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.MANGACOPY)
            return detailApi.loadChapterFeed(pathWord)
        }

        return when (section) {
            "recs" -> feeds.loadRecsFeed(page)
            in copyHotRankTitles -> feeds.loadRankFeed(section, page)
            "finish" -> feeds.loadComicsFeed(
                page = page,
                ordering = if (request.sort == FeedSort.POPULAR) "-popular" else "-datetime_updated",
                theme = CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category),
                top = "finish",
                title = "已完结",
            )
            else -> {
                val theme = section.removePrefix("theme_").takeIf { section.startsWith("theme_") }
                    ?: CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
                val ordering = if (section == "popular" || request.sort == FeedSort.POPULAR) {
                    "-popular"
                } else {
                    "-datetime_updated"
                }
                val title = when {
                    theme != null -> CopyHotApiSupport.THEMES.firstOrNull { it.first == theme }?.second ?: theme
                    ordering == "-popular" -> "人气"
                    else -> "最近更新"
                }
                feeds.loadComicsFeed(
                    page = page,
                    ordering = ordering,
                    theme = theme,
                    top = null,
                    title = title,
                )
            }
        }
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        request.section?.startsWith("rank_") == true || request.section == "recs" -> listOf(FeedSort.POPULAR)
        !request.query.isNullOrBlank() -> supportedSearchSorts(request.scope)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }

    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        return detailApi.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        val page = request.page.coerceAtLeast(1)
        if (query.isEmpty()) {
            // 空关键词 + 分类筛选：路由到题材列表 `/api/v3/comics?theme=`，让 CATEGORY 过滤真正生效。
            val theme = CopyHotApiSupport.resolveThemeSlug(request.category ?: request.advancedFilters.category)
                ?: throw SiteException.ParseError("拷贝漫画搜索关键词不能为空", siteId = SiteId.MANGACOPY)
            val ordering = if (request.sort == FeedSort.POPULAR) "-popular" else "-datetime_updated"
            val title = CopyHotApiSupport.THEMES.firstOrNull { it.first == theme }?.second ?: theme
            return feeds.loadComicsFeed(page, ordering, theme, top = null, title = title)
        }
        return feeds.searchComics(query, page, request.scope, request.sort)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR)

    override val supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.CATEGORY)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.AUTHOR, SearchScope.TAG -> listOf(FeedSort.POPULAR, FeedSort.NEWEST)
        else -> listOf(FeedSort.RELEVANCE)
    }

    suspend fun fetchComicDetailResults(pathWord: String): JsonObject = detailApi.fetchComicDetailResults(pathWord)

    suspend fun loadChapters(
        pathWord: String,
        groups: JsonObject?,
        forceRefresh: Boolean = false,
    ): List<CopyHotApiSupport.ChapterEntry> = detailApi.loadChapters(pathWord, groups, forceRefresh)
}

/**
 * 首页楼层取值。上游 h5/homeIndex2 同时存在两种形状：分页对象 {list: [...]} 与直接数组 [...]
 * （2026-12 起 newComics / hotComics 已是数组），两种都必须能取到条目。
 */
internal fun homeList(homeData: JsonObject, key: String): JsonArray? =
    homeData[key] as? JsonArray ?: homeData.safeObject(key)?.safeArray("list")

internal val copyHotRankTitles = mapOf(
    "rank_day" to "日榜 · 男频",
    "rank_week" to "周榜 · 男频",
    "rank_month" to "月榜 · 男频",
    "rank_total" to "总榜 · 男频",
)

internal fun buildCopyHotCatalogSections(themes: List<Pair<String, String>>): List<SiteSectionSpec> = buildList {
    add(SiteSectionSpec("latest", "最近更新", defaultSort = FeedSort.NEWEST))
    add(SiteSectionSpec("popular", "人气", defaultSort = FeedSort.POPULAR))
    add(SiteSectionSpec("recs", "推荐", defaultSort = FeedSort.POPULAR))
    add(SiteSectionSpec("finish", "已完结", defaultSort = FeedSort.NEWEST))
    addAll(copyAccountSections)
    copyHotRankTitles.forEach { (id, title) ->
        add(SiteSectionSpec(id, title, defaultSort = FeedSort.POPULAR, groupTitle = "排行榜"))
    }
    themes.forEach { (slug, title) ->
        val id = "theme_$slug"
        add(SiteSectionSpec(id, title, category = id, groupTitle = "题材"))
    }
}
