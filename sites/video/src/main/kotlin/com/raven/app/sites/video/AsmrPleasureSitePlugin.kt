package com.raven.app.sites.video

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import java.io.IOException

class AsmrPleasureSitePlugin(private val http: HttpClientAdapter) :
    SitePlugin, FeedSource, VideoSource, SearchSource, LinkResolver {
    override val descriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val videoSource: VideoSource = this
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = FREE_SECTION.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, FREE_SECTION.title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val json = fetch(
            "$API/videos?page=$page&per_page=$PAGE_SIZE&vip_filter=free",
            SiteRequestKind.API,
            AsmrPleasureParser::isApiHost,
        )
        val catalog = AsmrPleasureParser.catalog(json)
        return numberedFeedPage(catalog.items, page, catalog.totalPages, FREE_SECTION.title)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.RELEVANCE)

    /** The public API's `search` filter is the site's own keyword search; it needs no account. */
    override suspend fun search(request: FeedRequest): FeedPage {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty()) return FeedPage(items = emptyList(), title = SEARCH_TITLE)
        if (request.scope != SearchScope.ALL) {
            throw SiteException.Unsupported("ASMRPleasure 仅支持关键词搜索", id)
        }
        val page = request.page.coerceAtLeast(1)
        val keyword = HtmlUrlCleaner.encodeQueryParam(query)
        val json = fetch(
            "$API/videos?page=$page&per_page=$PAGE_SIZE&vip_filter=free&search=$keyword",
            SiteRequestKind.API,
            AsmrPleasureParser::isApiHost,
        )
        val catalog = AsmrPleasureParser.catalog(json)
        return numberedFeedPage(catalog.items, page, catalog.totalPages, "$SEARCH_TITLE：$query")
    }

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = AsmrPleasureParser.videoLink(url)
            ?: throw SiteException.ParseError("无法识别 ASMRPleasure 视频地址", id)
        val slug = link.canonicalUrl.substringAfterLast('/')
        val json = fetch("$API/video/$slug?_auth=0", SiteRequestKind.API, AsmrPleasureParser::isApiHost)
        val detail = AsmrPleasureParser.detail(json, link)
        val playerPage = fetch(detail.embedUrl, SiteRequestKind.PAGE, AsmrPleasureParser::isPlayerHost)
        return AsmrPleasureParser.videoDetail(detail, playerPage)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> "${AsmrPleasureParser.ORIGIN}/videos?filter=free"
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        AsmrPleasureParser.videoLink(url)?.let { return it }
        val uri = AsmrPleasureParser.siteUri(url) ?: return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        if (path.isNotEmpty() && path != "/videos") return null
        val filter = VideoSiteSupport.queryParam(uri, "filter")
        if (filter != null && filter != "free") return null
        return ResolvedLink.Feed(FeedRequest(id, section = FREE_SECTION.id))
    }

    private suspend fun fetch(url: String, kind: SiteRequestKind, allowHost: (String) -> Boolean): String {
        val first = request(url, kind)
        val redirect = first.header("Location")
        val response = if (first.code in 300..399 && redirect != null) {
            val target = VideoSiteSupport.resolveAbsolute(url, redirect)
            if (!allowHost(target)) {
                throw SiteException.ParseError("ASMRPleasure 页面跳转到了站外", id)
            }
            request(target, kind)
        } else {
            first
        }
        if (!allowHost(response.finalUrl.ifBlank { url })) {
            throw SiteException.ParseError("ASMRPleasure 页面跳转到了站外", id)
        }
        return VideoSiteSupport.ensureSuccess(response, id)
    }

    private suspend fun request(url: String, kind: SiteRequestKind) = try {
        http.execute(
            SiteHttpRequest(
                url = url,
                siteId = id,
                kind = kind,
                headers = buildMap {
                    put("Referer", "${AsmrPleasureParser.ORIGIN}/")
                    if (kind == SiteRequestKind.API) put("Accept", "application/json")
                },
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                sessionScope = RequestSessionScope.ISOLATED,
            ),
        )
    } catch (error: IOException) {
        throw SiteException.Network("ASMRPleasure 请求失败", id, error)
    }

    companion object {
        private const val PAGE_SIZE = 30
        private const val SEARCH_TITLE = "搜索"
        private const val API = "https://${AsmrPleasureParser.API_HOST}/wp-json/asmr/v1"
        private val FREE_SECTION = SiteSectionSpec("free", "免费视频", mediaKind = MediaKind.VIDEO, defaultSort = FeedSort.DEFAULT)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.ASMRPLEASURE,
            displayName = "ASMRPleasure",
            primaryKind = MediaKind.VIDEO,
            defaultHost = AsmrPleasureParser.HOST,
            capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH),
            feedSorts = listOf(FeedSort.DEFAULT),
            searchScopes = listOf(SearchScope.ALL),
            sections = listOf(FREE_SECTION),
            networkProfile = SiteNetworkProfile(
                apiHosts = setOf(AsmrPleasureParser.API_HOST),
                mediaDomains = AsmrPleasureParser.PLAYER_DOMAINS.toSet(),
            ),
        )
    }
}
