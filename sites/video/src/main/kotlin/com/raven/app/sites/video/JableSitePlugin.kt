package com.raven.app.sites.video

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
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Jable (`jable.vip` primary, `jable.tv` mirror recognition) — MacCMS JAV tube.
 *
 * Uses `JsExtractor.extractBraceObject(html, "player_aaaa")` for HLS extraction and
 * extracts clean video titles from `<title>` `《...》` brackets.
 */
class JableSitePlugin(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = coroutineScope {
            val newRequest = FeedRequest(
                siteId = SiteId.JABLE,
                section = "new",
                sort = FeedSort.NEWEST,
            )
            val hotRequest = FeedRequest(
                siteId = SiteId.JABLE,
                section = "hot",
                sort = FeedSort.POPULAR,
            )
            val newDeferred = async { loadFeed(newRequest) }
            val hotDeferred = async { suspendRunCatching { loadFeed(hotRequest) }.getOrNull() }
            val newPage = newDeferred.await()
            val hotPage = hotDeferred.await()
            VideoSiteSupport.buildHomeFeed(
                siteId = SiteId.JABLE,
                primaryTitle = "最近更新",
                primaryPage = newPage,
                primarySeeAll = newRequest,
                rankedTitle = "最高人气",
                rankedPage = hotPage,
                rankedSeeAll = hotRequest,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.JABLE)
            val url = resolveFeedUrl(request)
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.JABLE,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, url)
            val items = parseCards(doc, BASE_URL)
            if (items.isEmpty() && !looksEmpty(doc)) {
                throw SiteException.ParseError("Jable 未返回可识别的列表，站点可能已改版", siteId = SiteId.JABLE)
            }
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = false,
                filterDateRange = true,
            )
            val current = request.page.coerceAtLeast(1)
            val total = lastPage(doc)
            return numberedFeedPage(
                items = filtered,
                page = current,
                lastPage = total,
                title = feedTitle(request),
                fromCache = response.fromCache,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
            request.section == "hot" -> listOf(FeedSort.POPULAR)
            !request.query.isNullOrBlank() -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.POPULAR)
            else -> listOf(FeedSort.NEWEST)
        }
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG)
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.POPULAR)
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val id = extractVideoId(url)
                ?: throw SiteException.ParseError("无法识别 Jable 作品地址", siteId = SiteId.JABLE)
            val target = "$BASE_URL/vodplay/$id-1-1/"
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.JABLE,
                url = target,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val doc = Jsoup.parse(html, target)
            val streams = extractStreams(html)
            if (streams.isEmpty()) {
                throw SiteException.ParseError("详情页没有播放地址，可能需要 VIP 权限或站点已改版", siteId = SiteId.JABLE)
            }
            return parseDetail(doc, target, BASE_URL, streams)
        }
    }

    override val linkResolver: LinkResolver = JableLinkResolver()

    companion object {
        const val BASE_URL: String = "https://jable.vip"

        val DESCRIPTOR: SiteDescriptor = JableModels.DESCRIPTOR

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String =
            JableRoutes.resolveFeedUrl(request, baseUrl)

        fun feedTitle(request: FeedRequest): String = JableRoutes.feedTitle(request)

        fun extractVideoId(raw: String, baseUrl: String = BASE_URL): String? =
            JableRoutes.extractVideoId(raw, baseUrl)

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            JableParser.parseCards(doc, baseUrl)

        fun extractStreams(html: String): List<VideoStream> = JableStreams.extractStreams(html)

        fun extractTitle(doc: Document, id: String): String = JableDetailParser.extractTitle(doc, id)

        fun parseDetail(
            doc: Document,
            url: String,
            baseUrl: String,
            streams: List<VideoStream>,
        ): VideoDetail = JableDetailParser.parseDetail(doc, url, baseUrl, streams)

        fun looksEmpty(doc: Document): Boolean = JableParser.looksEmpty(doc)

        fun lastPage(doc: Document): Int? = JableParser.lastPage(doc)
    }
}
