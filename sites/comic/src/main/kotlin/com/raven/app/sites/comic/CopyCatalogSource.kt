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
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.copyAccountSections
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** CopyManga work metadata, chapter lists and browse surfaces shared by both API transports. */
internal class CopyCatalogSource(

    private val descriptor: SiteDescriptor,
    clockMs: () -> Long,
    apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
    private val topics: MangacopyTopics,
    feed: CopyFeedRequest,
    legacyFeed: CopyFeedRequest,
    private val home: suspend () -> CopyHomeRows,
) : FeedSource, SearchSource, SeriesSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)

    private val feeds = CopyCatalogFeedRequests(descriptor, apiCopyOrHot, legacyFeed, feed)
    private val detailApi = CopyCatalogDetailApi(descriptor, clockMs, apiCopyOrHot)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> = flow {
        val latest = FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", sort = FeedSort.NEWEST)
        val homeData = try {
            home()
        } catch (error: SiteException) {
            if (!error.canUseLegacyCatalog()) throw error
            RavenLog.w("Mangacopy", "首页接口不可用，尝试漫画列表 (${error.javaClass.simpleName})")
            val fallback = feeds.legacyLatest(original = error)
            if (fallback.items.isEmpty()) throw error
            emit(HomeFeed(siteId = descriptor.id, primaryFeedPage = fallback, primaryFeedRequest = latest))
            return@flow
        }
        val (banners, recs, rankDay, newest, finished) = homeData
        val sections = buildList {
            fun addShelf(id: String, title: String, items: List<MediaItem>, isRanked: Boolean = false) {
                if (items.isEmpty()) return
                val request = latest.takeIf { it.section == id } ?: FeedRequest(siteId = descriptor.id, section = id)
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
        val content = HomeFeed(
            siteId = descriptor.id, heroItems = banners.ifEmpty { recs.take(6) }, sections = sections,
        )
        if (newest.isNotEmpty()) {
            val preview = FeedPage(
                items = newest, title = "最近更新", nextPage = 2, hasMore = true,
                nextCursor = "update/newest:${homeData.newestCount}",
            )
            emit(content.copy(primaryFeedPage = preview, primaryFeedRequest = latest))
            return@flow
        }

        val hasShelves = banners.isNotEmpty() || sections.isNotEmpty()
        if (hasShelves) emit(content)
        val fallback = try {
            feeds.legacyLatest()
        } catch (error: SiteException) {
            if (!hasShelves || !error.canUseLegacyCatalog()) throw error
            RavenLog.w("Mangacopy", "旧版首页的漫画列表加载失败 (${error.javaClass.simpleName})")
            return@flow
        }
        if (fallback.items.isNotEmpty()) {
            emit(content.copy(primaryFeedPage = fallback, primaryFeedRequest = latest))
        } else if (!hasShelves) {
            throw SiteException.ParseError("拷贝漫画首页结构不可识别", siteId = descriptor.id)
        }
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        if (request.section == "topic") return topics.loadFeed(request)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return feeds.search(request)
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val pathWord = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.MANGACOPY)
            return detailApi.loadChapterFeed(pathWord)
        }

        return feeds.browse(request)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section == "topic" -> emptyList()
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        request.section?.startsWith("rank_") == true || request.section == "recs" -> listOf(FeedSort.POPULAR)
        !request.query.isNullOrBlank() -> supportedSearchSorts(request.scope)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }

    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        return detailApi.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
    }

    override suspend fun search(request: FeedRequest): FeedPage = feeds.search(request)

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
