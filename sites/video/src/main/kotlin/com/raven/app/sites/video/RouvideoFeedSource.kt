package com.raven.app.sites.video

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.Jsoup

/**
 * rou.video feed/home source.
 */
internal class RouvideoFeedSource(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long,
) : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(language: ComicLanguage, mediaKind: com.raven.app.core.model.MediaKind?): Flow<HomeFeed> {
        val homeRequest = FeedRequest(
            siteId = SiteId.ROUVIDEO,
            section = "home",
            sort = FeedSort.NEWEST,
        )
        val allRequest = FeedRequest(
            siteId = SiteId.ROUVIDEO,
            section = "v",
            sort = FeedSort.NEWEST,
        )
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(homeRequest) },
            loadSecondary = { suspendRunCatching { loadFeed(allRequest) }.getOrNull() },
            assemble = { primaryPage, allPage ->
                val sections = buildList {
                    if (primaryPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "home",
                                title = "为你推荐",
                                items = primaryPage.items,
                                seeAllRequest = homeRequest,
                                isRanked = false,
                            ),
                        )
                    }
                    if (allPage != null && allPage.items.isNotEmpty()) {
                        add(
                            FeedSection(
                                id = "all-videos",
                                title = "全部影片",
                                items = allPage.items,
                                seeAllRequest = allRequest,
                                isRanked = false,
                            ),
                        )
                    }
                }
                val heroPool = (primaryPage.items + allPage?.items.orEmpty()).distinctBy { it.id }
                HomeFeed(
                    siteId = SiteId.ROUVIDEO,
                    heroItems = heroPool.take(5),
                    sections = sections,
                    primaryFeedPage = primaryPage,
                    fromCache = primaryPage.fromCache,
                    primaryFeedRequest = homeRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.ROUVIDEO)
        val query = request.query?.trim().orEmpty()
        val url = RouvideoSitePlugin.resolveFeedUrl(request)
        val tagFallbackUrl = query.takeIf {
            request.scope == SearchScope.TAG && it.isNotEmpty() && RouvideoModels.seriesIdOnlyRegex.matches(it)
        }?.let { RouvideoRoutes.resolveTagUrl(it, request.page) }
        val (response, html) = try {
            fetch(url)
        } catch (notFound: SiteException.NotFound) {
            when {
                tagFallbackUrl != null -> try {
                    fetch(tagFallbackUrl)
                } catch (_: SiteException.NotFound) {
                    return emptySearchPage(request)
                }
                query.isNotEmpty() -> return emptySearchPage(request)
                else -> throw notFound
            }
        }
        val native = RouvideoParser.browse(html, url)
        val doc by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, url) }
        val items = native?.items ?: RouvideoSitePlugin.parseCards(doc, RouvideoSitePlugin.BASE_URL)
        if (native == null && items.isEmpty() && !RouvideoSitePlugin.looksEmpty(doc)) {
            throw SiteException.ParseError("rou.video 未返回可识别的列表，站点可能已改版", siteId = SiteId.ROUVIDEO)
        }
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = items,
            filters = request.advancedFilters,
            filterDuration = true,
            filterRating = false,
            filterDateRange = true,
        )
        val current = request.page.coerceAtLeast(1)
        val total = if (native != null) {
            native.pages?.coerceAtLeast(current) ?: RouvideoRoutes.totalPages(url, native.links, current)
        } else RouvideoSitePlugin.totalPages(doc, current)
        return numberedFeedPage(
            items = filtered,
            page = current,
            lastPage = total,
            title = RouvideoSitePlugin.feedTitle(request),
            fromCache = response.fromCache,
        )
    }

    private suspend fun fetch(url: String) = VideoSiteSupport.fetchHtml(
        http = http,
        siteId = SiteId.ROUVIDEO,
        url = url,
        rateLimitBackoffMs = rateLimitBackoffMs,
        recognizesPage = RouvideoRoutes::recognizesPage,
    )

    private fun emptySearchPage(request: FeedRequest) = FeedPage(
        items = emptyList(),
        totalPages = 1,
        title = RouvideoSitePlugin.feedTitle(request),
    )

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = listOf(FeedSort.NEWEST)
}
