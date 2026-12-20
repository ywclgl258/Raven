package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last

internal fun Manwa2SitePlugin.matchesContentHost(host: String): Boolean =
    descriptor.matchesHost(host) || host in mirrorRouter.candidateHosts()

internal fun manwa2SeriesSource(plugin: Manwa2SitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> =
        plugin.loadChapterFeed(seriesId.trim(), forceRefresh = true).items
}

internal fun manwa2FeedSource(plugin: Manwa2SitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> = progressiveHomeFeed(
        concurrent = false,
        loadPrimary = { loadFeed(FeedRequest(siteId = SiteId.MANWA2, section = "latest", page = 1)) },
        loadSecondary = {
            runCatching { loadFeed(FeedRequest(siteId = SiteId.MANWA2, section = "popular", page = 1)) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        },
        assemble = { latest, popular ->
            val sections = buildList {
                if (popular != null && popular.items.isNotEmpty()) {
                    add(
                        FeedSection(
                            id = "popular",
                            title = "人气榜单",
                            items = popular.items,
                            seeAllRequest = FeedRequest(siteId = SiteId.MANWA2, section = "popular"),
                            isRanked = true,
                        ),
                    )
                }
            }
            HomeFeed(
                siteId = SiteId.MANWA2,
                heroItems = popular?.items?.take(6) ?: latest.items.take(6),
                sections = sections,
                primaryFeedPage = latest,
            )
        },
    )

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return if (request.scope == SearchScope.TAG) {
                plugin.loadCategoryFeed(section = "", page = page, sort = request.sort, tag = query)
            } else {
                plugin.searchComics(query, page)
            }
        }
        val section = request.section?.trim()?.lowercase().orEmpty()
        if (section == "chapters") {
            val comicId = request.category?.trim()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("章节请求缺少作品编号", siteId = SiteId.MANWA2)
            return plugin.loadChapterFeed(comicId)
        }
        val effectiveSection = section.takeIf { it.isNotBlank() }
            ?: request.category?.trim()?.lowercase().orEmpty().ifBlank {
                request.advancedFilters.category?.trim()?.lowercase().orEmpty()
            }
        val filterTag = request.advancedFilters.includeTags.firstOrNull()?.trim().orEmpty()
        return plugin.loadCategoryFeed(effectiveSection, page, request.sort, tag = filterTag)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        request.section.equals("chapters", ignoreCase = true) -> emptyList()
        !request.query.isNullOrBlank() -> plugin.searchSource.supportedSearchSorts(request.scope)
        else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
    }
}

internal fun manwa2SearchSource(plugin: Manwa2SitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        val page = request.page.coerceAtLeast(1)
        if (request.scope == SearchScope.TAG) {
            return plugin.loadCategoryFeed(section = "", page = page, sort = request.sort, tag = query)
        }
        if (query.isNotEmpty()) {
            return plugin.searchComics(query, page)
        }
        // 空关键词：CATEGORY / INCLUDE_TAGS 筛选路由到 /api/cate 标签约束，不再抛「关键词不能为空」。
        val tag = request.advancedFilters.category?.trim().orEmpty().ifEmpty {
            request.advancedFilters.includeTags.firstOrNull()?.trim().orEmpty()
        }
        if (tag.isEmpty()) {
            throw SiteException.ParseError("漫蛙2搜索关键词不能为空", siteId = SiteId.MANWA2)
        }
        return plugin.loadCategoryFeed(section = "", page = page, sort = request.sort, tag = tag)
    }

    override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG)

    override val supportedFilters: Set<com.raven.app.core.model.AdvancedFilterField> = setOf(
        com.raven.app.core.model.AdvancedFilterField.INCLUDE_TAGS,
        com.raven.app.core.model.AdvancedFilterField.CATEGORY,
    )

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = when (scope) {
        SearchScope.TAG -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
        else -> listOf(FeedSort.RELEVANCE)
    }
}

internal fun manwa2LinkResolver(plugin: Manwa2SitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.matchesContentHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.matchesContentHost(it.host) } ?: return null
        plugin.parseChapterIds(parsed.toString())?.let { (comicId, chapterId) ->
            return "${plugin.descriptor.baseUrl}/comic/$comicId/$chapterId"
        }
        val comicId = plugin.extractComicId(parsed.toString()) ?: return null
        val base = "${plugin.descriptor.baseUrl}/comic/$comicId"
        return if (parsed.fragment.equals("chapters", ignoreCase = true)) "$base#chapters" else base
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.matchesContentHost(it.host) } ?: return null
        plugin.parseChapterIds(parsed.toString())?.let { (comicId, chapterId) ->
            return ResolvedLink.Gallery(
                siteId = SiteId.MANWA2,
                id = "$comicId:$chapterId",
                canonicalUrl = "${plugin.descriptor.baseUrl}/comic/$comicId/$chapterId",
            )
        }
        val comicId = plugin.extractComicId(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.MANWA2,
                    section = "chapters",
                    category = comicId,
                ),
            )
        }
        return ResolvedLink.Gallery(
            siteId = SiteId.MANWA2,
            id = comicId,
            canonicalUrl = "${plugin.descriptor.baseUrl}/comic/$comicId",
        )
    }
}
