package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import kotlinx.coroutines.CancellationException
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal fun hitomiFeedSource(plugin: HitomiSitePlugin): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(
        language: ComicLanguage,
        mediaKind: com.raven.app.core.model.MediaKind?,
    ): Flow<HomeFeed> {
        suspend fun ranking(section: String): FeedSection {
            val request = FeedRequest(SiteId.HITOMI, section = section, sort = FeedSort.POPULAR, language = language)
            val period = if (section == "popular_today") "日榜" else "年榜"
            val result = suspendRunCatching { plugin.executeFeed(request, previewSize = 6) }
            val items = result.getOrNull()?.items.orEmpty()
            return FeedSection(
                id = section,
                title = plugin.feedHeading(request),
                subtitle = when {
                    result.isFailure -> "${period}暂不可用"
                    items.isEmpty() -> "${period}暂无作品"
                    else -> ""
                },
                items = items,
                seeAllRequest = request,
                isRanked = true,
            )
        }
        return flow {
            val request = FeedRequest(siteId = SiteId.HITOMI, section = "latest", language = language)
            val page = plugin.executeFeed(request) { preview ->
                val latest = FeedSection("latest", plugin.feedHeading(request), items = preview.items, seeAllRequest = request)
                emit(HomeFeed(SiteId.HITOMI, sections = listOf(latest), primaryFeedRequest = request))
            }
            val primary = HomeFeed(SiteId.HITOMI, primaryFeedPage = page, primaryFeedRequest = request)
            emit(primary)
            val daily = ranking("popular_today")
            val ranked = if (daily.items.isNotEmpty()) daily else {
                val yearly = ranking("popular")
                if (yearly.items.isNotEmpty()) yearly.copy(subtitle = daily.subtitle)
                else daily.copy(subtitle = "${daily.subtitle}，${yearly.subtitle}")
            }
            emit(primary.copy(heroItems = ranked.items.take(6), sections = listOf(ranked)))
        }
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage = plugin.executeFeed(request)

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        if (plugin.isPopularSection(request)) listOf(FeedSort.POPULAR)
        else listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR)
}

internal fun hitomiSearchSource(plugin: HitomiSitePlugin): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override suspend fun search(request: FeedRequest): FeedPage {
        val excludeTags = if (supportsExcludeTags(request.scope)) request.advancedFilters.excludeTags else emptyList()
        return plugin.executeFeed(request, excludeTags)
    }

    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
        SearchScope.CHARACTER,
    )

    override val supportedFilters: Set<com.raven.app.core.model.AdvancedFilterField> = HitomiSitePlugin.SUPPORTED_FILTERS

    override val supportsExcludeTags: Boolean = true

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.POPULAR)
}

internal fun hitomiGallerySource(plugin: HitomiSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
        val id = plugin.extractGalleryId(url) ?: plugin.extractPageIdentity(url)?.first
            ?: throw SiteException.ParseError("无法识别 Hitomi 画廊地址：$url", siteId = SiteId.HITOMI)
        val infoDeferred = async { plugin.fetchGalleryInfo(id, forceRefresh = false) }
        val routingDeferred = async { plugin.fetchRouting(forceRefresh = false) }
        val info = infoDeferred.await()
        val routing = routingDeferred.await()
        val relatedIds = plugin.parser.extractRelatedIds(info, selfId = id, limit = HitomiSitePlugin.MAX_RELATED_ITEMS)
        val related = if (relatedIds.isNotEmpty()) {
            val permits = Semaphore(HitomiSitePlugin.CONCURRENT_METADATA_PERMITS)
            relatedIds.map { relatedId ->
                async {
                    permits.withPermit {
                        runCatching {
                            plugin.parseGallerySummary(
                                plugin.fetchGalleryInfo(relatedId.toString(), forceRefresh = false),
                                routing,
                            )
                        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        } else {
            emptyList()
        }
        plugin.parser.parseGalleryDetail(info, routing, related)
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.HITOMI)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        return resolvePageImage(
            pageUrl = "${plugin.descriptor.baseUrl}/reader/${detail.item.id}.html#$pageIndex",
            preferOriginal = false,
            forceReload = forceReload,
        )
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val (id, page) = plugin.extractPageIdentity(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Hitomi 页码：$pageUrl", siteId = SiteId.HITOMI)
        val reloadQuery = ComicUrl.parse(pageUrl)?.queryParameter("reload") == "1"
        val refresh = forceReload || reloadQuery
        val info = plugin.fetchGalleryInfo(id, forceRefresh = refresh)
        val routing = plugin.fetchRouting(forceRefresh = refresh)
        return plugin.parsePageImage(info, page, routing)
    }
}

internal fun hitomiLinkResolver(plugin: HitomiSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        plugin.extractGalleryId(url)?.let { id ->
            return "${plugin.descriptor.baseUrl}/galleries/$id.html"
        }
        plugin.extractPageIdentity(url)?.let { (id, page) ->
            return "${plugin.descriptor.baseUrl}/reader/$id.html#$page"
        }
        return ComicUrl.parseStrictHttps("${plugin.descriptor.baseUrl}${parsed.encodedPath}")
            ?.withQuery(parsed.queryParams)
            ?.withFragment(null)
            ?.toString()
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        plugin.extractGalleryId(url)?.let { id ->
            return ResolvedLink.Gallery(
                siteId = SiteId.HITOMI,
                id = id,
                canonicalUrl = "${plugin.descriptor.baseUrl}/galleries/$id.html",
            )
        }
        plugin.extractPageIdentity(url)?.let { (id, page) ->
            return ResolvedLink.Gallery(
                siteId = SiteId.HITOMI,
                id = id,
                canonicalUrl = "${plugin.descriptor.baseUrl}/reader/$id.html#$page",
                pageIndex = page,
            )
        }
        parsed.queryParameter("query")?.takeIf { it.isNotBlank() }?.let { query ->
            return ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.HITOMI, query = query, scope = SearchScope.ALL),
            )
        }
        plugin.parser.resolveFacetLink(parsed)?.let { return ResolvedLink.Feed(it) }
        return null
    }
}
