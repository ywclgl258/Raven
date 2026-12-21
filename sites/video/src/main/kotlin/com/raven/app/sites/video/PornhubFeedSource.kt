package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.suspendRunCatching
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.Jsoup

internal fun buildPornhubFeedSource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
    descriptor: SiteDescriptor,
): FeedSource = object : FeedSource {
    private val authorBaseCache = LruCache<String, String>(maxEntries = 128, ttlMs = 30 * 60_000L)
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(language: ComicLanguage, mediaKind: com.raven.app.core.model.MediaKind?): Flow<HomeFeed> {
        val newestRequest = FeedRequest(
            siteId = SiteId.PORNHUB,
            section = "newest",
            sort = FeedSort.NEWEST,
        )
        val viewedRequest = FeedRequest(
            siteId = SiteId.PORNHUB,
            section = "mostviewed",
            sort = FeedSort.VIEWS,
        )
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(newestRequest) },
            loadSecondary = { suspendRunCatching { loadFeed(viewedRequest) }.getOrNull() },
            assemble = { newestPage, viewedPage ->
                VideoSiteSupport.buildHomeFeed(
                    siteId = SiteId.PORNHUB,
                    primaryTitle = "最新",
                    primaryPage = newestPage,
                    primarySeeAll = newestRequest,
                    rankedTitle = "最多播放",
                    rankedPage = viewedPage,
                    rankedSeeAll = viewedRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.PORNHUB)
        val current = request.page.coerceAtLeast(1)
        if (request.scope == SearchScope.AUTHOR && !request.query.isNullOrBlank()) {
            return loadAuthorFeed(request, current)
        }
        val url = PornhubSitePlugin.resolveFeedUrl(request)
        val (response, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.PORNHUB,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = PornhubParser::recognizesPage,
        )
        val native = PublicVideoListing.Pornhub.parse(html, PornhubSitePlugin.BASE_URL)
        val doc by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, url) }
        val items = native?.items ?: PornhubSitePlugin.parseCards(doc, PornhubSitePlugin.BASE_URL)
        if (items.isEmpty() && !PornhubSitePlugin.looksEmpty(doc)) {
            throw SiteException.ParseError("Pornhub 未返回可识别的列表，站点可能已改版或要求登录", siteId = SiteId.PORNHUB)
        }
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = items,
            filters = request.advancedFilters,
            filterDuration = true,
            filterRating = true,
            filterDateRange = true,
        )
        val total = if (native != null) maxOf(current, native.lastPage ?: current) else PornhubSitePlugin.totalPages(doc, current)
        return numberedFeedPage(
            items = filtered,
            page = current,
            lastPage = total,
            title = PornhubSitePlugin.feedTitle(request),
            fromCache = response.fromCache,
        )
    }

    private suspend fun loadAuthorFeed(request: FeedRequest, current: Int): FeedPage {
        val cacheKey = "${request.section?.trim()?.lowercase(Locale.ROOT).orEmpty()}:${request.query?.trim()?.lowercase(Locale.ROOT).orEmpty()}"
        val baseCandidates = PornhubSitePlugin.resolveAuthorCandidateUrls(request, PornhubSitePlugin.BASE_URL)
        val cachedBase = authorBaseCache.get(cacheKey)?.let { appendPageQuery(it, current) }
        val candidates = if (cachedBase != null) listOf(cachedBase) + baseCandidates.filterNot { it == cachedBase } else baseCandidates
        for (candidateUrl in candidates) {
            val (response, html) = try {
                VideoSiteSupport.fetchHtml(
                    http = http,
                    siteId = SiteId.PORNHUB,
                    url = candidateUrl,
                    rateLimitBackoffMs = rateLimitBackoffMs,
                    recognizesPage = PornhubParser::recognizesPage,
                )
            } catch (_: SiteException.NotFound) {
                continue
            } catch (net: SiteException.Network) {
                if (net.message.contains("HTTP 410")) {
                    continue
                }
                throw net
            }
            val native = PublicVideoListing.Pornhub.parse(html, PornhubSitePlugin.BASE_URL)
            val doc by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, candidateUrl) }
            val items = native?.items ?: PornhubSitePlugin.parseCards(doc, PornhubSitePlugin.BASE_URL)
            if (items.isNotEmpty()) {
                authorBaseCache.put(cacheKey, candidateUrl.substringBefore('?'))
                val total = if (native != null) maxOf(current, native.lastPage ?: current) else PornhubSitePlugin.totalPages(doc, current)
                val filtered = VideoSiteSupport.applyLocalFilters(
                    items = items,
                    filters = request.advancedFilters,
                    filterDuration = true,
                    filterRating = true,
                    filterDateRange = true,
                )
                return numberedFeedPage(
                    items = filtered,
                    page = current,
                    lastPage = total,
                    title = PornhubSitePlugin.feedTitle(request),
                    fromCache = response.fromCache,
                )
            }
        }
        return fallbackKeywordSearch(request)
    }

    private suspend fun fallbackKeywordSearch(request: FeedRequest): FeedPage = try {
        loadFeed(request.copy(scope = SearchScope.ALL))
    } catch (_: SiteException.NotFound) {
        emptyAuthorPage(request)
    } catch (_: SiteException.ParseError) {
        emptyAuthorPage(request)
    }

    private fun emptyAuthorPage(request: FeedRequest) = FeedPage(
        items = emptyList(),
        totalPages = 1,
        title = PornhubSitePlugin.feedTitle(request),
    )

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        !request.query.isNullOrBlank() -> if (request.scope == SearchScope.AUTHOR) {
            listOf(FeedSort.NEWEST)
        } else {
            PornhubSitePlugin.SEARCH_SORTS
        }
        !request.category.isNullOrBlank() -> descriptor.feedSorts
        request.section == "featured" -> listOf(FeedSort.TRENDING)
        request.section == "mostviewed" -> listOf(FeedSort.VIEWS)
        request.section == "toprated" -> listOf(FeedSort.RATING)
        request.section == "longest" -> listOf(FeedSort.DURATION)
        else -> descriptor.feedSorts
    }
}

internal fun buildPornhubSearchSource(
    descriptor: SiteDescriptor,
    feedSource: FeedSource,
): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
    )
    override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        if (scope == SearchScope.AUTHOR) listOf(FeedSort.NEWEST) else PornhubSitePlugin.SEARCH_SORTS
}
