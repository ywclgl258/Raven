package com.raven.app.sites.video

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.nodes.Document

/**
 * MissAV (`missav.ws` / `missav.media`) — JAV tube with `.ws` / `.media` mirror failover
 * via [MirrorLeaseRouter] and single-pass [com.raven.app.core.sitespi.Base62Packer] HLS playlist extraction.
 */
class MissavSitePlugin @JvmOverloads constructor(
    private val http: HttpClientAdapter,
    clockMs: () -> Long = System::currentTimeMillis,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val hostRouter: HostRouter = MirrorLeaseRouter(
        hosts = descriptor.allHosts,
        clockMs = clockMs,
    )

    private val recombeeSearch = MissavRecombeeSearch(http, clockMs)

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

        override fun homeUpdates(language: ComicLanguage, mediaKind: com.raven.app.core.model.MediaKind?): Flow<HomeFeed> {
            val newRequest = FeedRequest(
                siteId = SiteId.MISSAV,
                section = "new",
                sort = FeedSort.NEWEST,
            )
            val popularRequest = FeedRequest(
                siteId = SiteId.MISSAV,
                section = "popular",
                sort = FeedSort.POPULAR,
            )
            return progressiveHomeFeed(
                concurrent = true,
                loadPrimary = { loadFeed(newRequest) },
                loadSecondary = { suspendRunCatching { loadFeed(popularRequest) }.getOrNull() },
                assemble = { newPage, popularPage ->
                    VideoSiteSupport.buildHomeFeed(
                        siteId = SiteId.MISSAV,
                        primaryTitle = "最近更新",
                        primaryPage = newPage,
                        primarySeeAll = newRequest,
                        rankedTitle = "人气排行",
                        rankedPage = popularPage,
                        rankedSeeAll = popularRequest,
                    )
                },
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.MISSAV)
            val url = resolveFeedUrl(request)
            val parser = SitePageParser(151)
            val (response, html, frame) = try {
                VideoSiteHttp.fetchHtmlWithMirror(
                    http = http,
                    parser = parser,
                    router = hostRouter,
                    siteId = SiteId.MISSAV,
                    url = url,
                    rateLimitBackoffMs = rateLimitBackoffMs,
                    recognizesPage = MissavParser::recognizesPage,
                )
            } catch (notFound: SiteException.NotFound) {
                val searchQuery = request.query?.trim().orEmpty()
                if (searchQuery.isNotEmpty() && request.scope in setOf(SearchScope.TAG, SearchScope.AUTHOR)) {
                    return loadFeed(request.copy(scope = SearchScope.ALL))
                }
                if (searchQuery.isNotEmpty()) {
                    return FeedPage(items = emptyList(), totalPages = 1, title = feedTitle(request))
                }
                throw notFound
            }
            val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, BASE_URL)
            val mirrors = hostRouter.candidateHosts()
            // PublicVideoListing.parse drops header-only frames, including Recombee searches.
            val listing = parser.decode(html, frame) {
                val page = int().takeIf { it >= 0 }
                val last = int().takeIf { it >= 0 }
                val heading = text().ifBlank { null }
                val hasCards = hasRemaining()
                val cards = PublicVideoListing.Missav.readCards(this, assetOrigin, mirrors)
                if (hasCards && cards.isEmpty() && !MissavRecombeeSearch.isRecombeeSearchPage(html)) {
                    throw SiteException.ParseError("MissAV 列表没有可识别的视频链接", siteId = SiteId.MISSAV)
                }
                VideoListingPage(cards, page, last, heading)
            }
            if (listing == null) throw SiteException.ParseError("MissAV 未返回可识别的列表，站点可能已改版", siteId = SiteId.MISSAV)
            val items = listing.items
            val query = request.query?.trim().orEmpty()
            if (items.isEmpty() && query.isNotEmpty() && MissavRecombeeSearch.isRecombeeSearchPage(html)) {
                val recombee = recombeeSearch.searchPage(
                    query = query,
                    page = request.page.coerceAtLeast(1),
                    html = html,
                    assetOrigin = assetOrigin,
                    mirrors = hostRouter.candidateHosts(),
                )
                val filtered = VideoSiteSupport.applyLocalFilters(
                    items = recombee.items,
                    filters = request.advancedFilters,
                    filterDuration = true,
                    filterRating = false,
                    filterDateRange = true,
                )
                val current = request.page.coerceAtLeast(1)
                val hasMore = recombee.hasMore
                return FeedPage(
                    items = filtered,
                    nextPage = if (hasMore) current + 1 else null,
                    hasMore = hasMore,
                    totalPages = null,
                    title = feedTitle(request),
                    fromCache = false,
                )
            }
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = false,
                filterDateRange = true,
            )
            val current = request.page.coerceAtLeast(1)
            return numberedFeedPage(
                items = filtered,
                page = current,
                lastPage = listing.lastPage,
                title = feedTitle(request),
                fromCache = response.fromCache,
            )
        }
        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            !request.query.isNullOrBlank() -> if (request.scope == SearchScope.ALL) {
                listOf(FeedSort.RELEVANCE) + viewSorts
            } else {
                viewSorts
            }
            !request.category.isNullOrBlank() -> viewSorts
            request.section in setOf("popular", "today-hot", "weekly-hot", "monthly-hot") -> listOf(FeedSort.POPULAR)
            else -> viewSorts
        }
        private val viewSorts = listOf(
            FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK,
            FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR,
        )
    }
    override val searchSource: SearchSource = object : SearchSource {
        override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT, strictAllTermsAnd = true)
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
        )
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            if (scope == SearchScope.ALL) listOf(
                FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY,
                FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR,
            ) else listOf(
                FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK,
                FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR,
            )
    }
    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val canonicalUrl = canonicalVideoUrl(url, mirrors = hostRouter.candidateHosts())
                ?: throw SiteException.ParseError("无法识别 MissAV 作品地址", siteId = SiteId.MISSAV)
            val (response, html) = VideoSiteSupport.fetchHtmlWithMirror(
                http = http,
                router = hostRouter,
                siteId = SiteId.MISSAV,
                url = canonicalUrl,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, BASE_URL)
            val (streams, vttUrl) = extractStreamsAndVtt(html, assetOrigin)
            if (streams.isEmpty()) {
                throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.MISSAV)
            }
            return MissavDetailParser.parseNative(html, canonicalUrl, assetOrigin, streams, vttUrl)
                ?: throw SiteException.ParseError("无法解析 MissAV 详情页", siteId = SiteId.MISSAV)
        }
    }
    override val directorySource: DirectorySource = MissavDirectorySource(http, hostRouter, rateLimitBackoffMs)
    override val linkResolver: LinkResolver = MissavLinkResolver(hostRouter)
    companion object {
        const val BASE_URL: String = "https://missav.ws"
        val DESCRIPTOR: SiteDescriptor = MissavModels.DESCRIPTOR

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String =
            MissavRoutes.resolveFeedUrl(request, baseUrl)

        fun feedTitle(request: FeedRequest): String = MissavRoutes.feedTitle(request)

        fun canonicalVideoUrl(
            raw: String,
            baseUrl: String = BASE_URL,
            mirrors: List<String> = emptyList(),
        ): String? = MissavRoutes.canonicalVideoUrl(raw, baseUrl, mirrors)

        fun parseCards(
            doc: Document,
            assetOrigin: String = BASE_URL,
            mirrors: List<String> = emptyList(),
        ): List<MediaItem> = MissavParser.parseCards(doc, assetOrigin, mirrors)

        fun looksEmpty(doc: Document): Boolean = MissavParser.looksEmpty(doc)

        fun lastPage(doc: Document): Int? = MissavParser.lastPage(doc)

        fun extractStreams(html: String): List<VideoStream> = MissavStreams.extractStreams(html)

        fun extractStreamsAndVtt(
            html: String,
            assetOrigin: String = BASE_URL,
        ): Pair<List<VideoStream>, String?> = MissavStreams.extractStreamsAndVtt(html, assetOrigin)

        fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            assetOrigin: String,
            streams: List<VideoStream>,
            seekPreviewVttUrl: String? = null,
        ): VideoDetail = MissavDetailParser.parseDetail(
            doc,
            canonicalUrl,
            assetOrigin,
            streams,
            seekPreviewVttUrl,
        )
    }
}
