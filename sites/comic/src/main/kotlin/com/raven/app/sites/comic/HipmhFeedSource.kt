package com.raven.app.sites.comic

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
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray

/**
 * Feed, search, and chapter-list sources for the 嬉皮漫畫 plugin.
 */
internal class HipmhFeedSource(
    private val site: HipmhSitePlugin,
) : FeedSource, SearchSource, SeriesSource {

    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        site.loadChapterFeed(seriesId.trim()).items

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val popular = runCatching {
            loadFeed(FeedRequest(siteId = SiteId.HIPMH, section = "popular", page = 1))
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        val latest = loadFeed(FeedRequest(siteId = SiteId.HIPMH, section = "latest", page = 1))
        val sections = buildList {
            if (popular != null && popular.items.isNotEmpty()) {
                add(
                    FeedSection(
                        id = "popular",
                        title = "人氣榜",
                        items = popular.items,
                        seeAllRequest = FeedRequest(siteId = SiteId.HIPMH, section = "popular"),
                        isRanked = true,
                    ),
                )
            }
        }
        return HomeFeed(
            siteId = SiteId.HIPMH,
            heroItems = popular?.items?.take(6) ?: latest.items.take(6),
            sections = sections,
            primaryFeedPage = latest,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return site.searchMangas(query, page)
        }
        if (request.section.equals("chapters", ignoreCase = true)) {
            val mid = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.HIPMH)
            return site.loadChapterFeed(mid)
        }
        val effectiveSection = request.section?.takeIf { it.isNotBlank() } ?: request.category
        val url = buildListUrl(effectiveSection, page, query = "", sort = request.sort)
        val body = site.fetchApi(url)
        val root = runCatching { site.json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("嬉皮漫畫列表数据格式异常", siteId = SiteId.HIPMH)
        val data = root.safeObject("data")
            ?: throw SiteException.ParseError("嬉皮漫畫列表数据为空", siteId = SiteId.HIPMH)
        val items = data.safeArray("items").orEmpty().mapNotNull { element ->
            (element as? JsonObject)?.let(site.parser::parseMangaSummary)
        }
        if (items.isEmpty()) {
            throw SiteException.ParseError("嬉皮漫畫列表结构不可识别", siteId = SiteId.HIPMH)
        }
        val totalPages = data.safeInt("total_pages") ?: page
        return FeedPage(
            items = items,
            nextPage = if (page < totalPages) page + 1 else null,
            hasMore = page < totalPages,
            totalCount = data.safeInt("total"),
            totalPages = totalPages,
            title = sectionTitle(effectiveSection),
        )
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        // `/v1/search` and `/v1/mangas?keyword=` accept no sort parameter: relevance only.
        !request.query.isNullOrBlank() -> listOf(FeedSort.RELEVANCE)
        else -> sortsForSection(request.section)
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) {
            throw SiteException.ParseError("嬉皮漫畫搜索关键词不能为空", siteId = SiteId.HIPMH)
        }
        return site.searchMangas(query, request.page.coerceAtLeast(1))
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.RELEVANCE)
}
