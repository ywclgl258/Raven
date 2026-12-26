package com.raven.app.sites.comic

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Feed, search, and chapter-list sources for the 嬉皮漫畫 plugin.
 */
internal class HipmhFeedSource(
    private val site: HipmhSitePlugin,
) : FeedSource, SearchSource, SeriesSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)


    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        site.loadChapterFeed(seriesId.trim()).items

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> = progressiveHomeFeed(
        concurrent = false,
        loadPrimary = { loadFeed(FeedRequest(siteId = SiteId.HIPMH, section = "latest", page = 1)) },
        loadSecondary = {
            runCatching { loadFeed(FeedRequest(siteId = SiteId.HIPMH, section = "popular", page = 1)) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        },
        assemble = { latest, popular ->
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
            HomeFeed(
                siteId = SiteId.HIPMH,
                heroItems = popular?.items?.take(6) ?: latest.items.take(6),
                sections = sections,
                primaryFeedPage = latest,
            )
        },
    )

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (request.section in hipArchives) return loadArchive(request.copy(page = page))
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
        return loadList(url, page, sectionTitle(effectiveSection))
    }

    private suspend fun loadArchive(request: FeedRequest): FeedPage {
        val url = site.archiveUrl(request) ?: throw SiteException.Unsupported("嬉皮漫畫分类地址无效", site.id)
        val kind = request.section ?: throw SiteException.Unsupported("嬉皮漫畫分类地址无效", site.id)
        val page = request.page
        val result = site.fetchHtml(url, site.parser.archiveParser(url, kind, page), verifyArchive = true)
        return when (val archive = site.parser.parseArchive(result.response.bodyText(), url, kind, page, result.parsedFrame)) {
            is HipmhParser.Archive.Author -> {
                if (archive.items.isEmpty()) return numberedFeedPage(emptyList(), page, null, request.query)
                val total = archive.links.mapNotNull {
                    val link = site.linkResolver.resolve(it) as? ResolvedLink.Feed
                    link?.request?.takeIf { it.section == kind && it.query == request.query }?.page
                }.maxOrNull()
                numberedFeedPage(archive.items, page, total, request.query)
            }
            is HipmhParser.Archive.Api -> {
                val api = hipmhRoute(kind, page, query = "", archiveId = archive.id)
                    ?: "${HipmhSitePlugin.API_BASE}/v1/mangas?$kind=${archive.id}&page=$page&per_page=${HipmhSitePlugin.PAGE_SIZE}"
                loadList(api, page, archive.title.ifBlank { request.query.orEmpty() })
            }
        }
    }

    private suspend fun loadList(url: String, page: Int, title: String): FeedPage {
        val result = site.fetchApiPage(url, HipmhParser.Listing.CATALOG.parser)
        val body = result.response.bodyText()
        site.parser.rustListing(body, page, title, HipmhParser.Listing.CATALOG, result.parsedFrame)?.let { return it }
        val root = runCatching { site.json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("嬉皮漫畫列表数据格式异常", siteId = SiteId.HIPMH)
        val data = root.safeObject("data")
            ?: throw SiteException.ParseError("嬉皮漫畫列表数据为空", siteId = SiteId.HIPMH)
        val entries = data.safeArray("items") ?: throw SiteException.ParseError("嬉皮漫畫未返回作品列表", site.id)
        if ((data.safeInt("page") ?: page) != page) throw SiteException.ParseError("嬉皮漫畫返回的页码不符", site.id)
        if (entries.isEmpty()) return FeedPage(emptyList(), title = title)
        val items = entries.mapNotNull { element ->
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
            title = title,
        )
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section in hipArchives || request.section.equals("chapters", ignoreCase = true) -> emptyList()
        // `/v1/search` and `/v1/mangas?keyword=` accept no sort parameter: relevance only.
        !request.query.isNullOrBlank() -> listOf(FeedSort.RELEVANCE)
        else -> sortsForSection(request.section)
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) {
            throw SiteException.ParseError("嬉皮漫畫搜索关键词不能为空", siteId = SiteId.HIPMH)
        }
        return loadFeed(request)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.RELEVANCE)
}
