package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.rejectSession
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

private val pageParamRegex = Regex("[?&]page=(\\d+)")

internal fun buildHanimeFeedSource(
    http: HttpClientAdapter,
    sessionStore: SiteSessionStore,
    rateLimitBackoffMs: Long,
    descriptor: SiteDescriptor,
): FeedSource = object : FeedSource {
    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

    override fun homeUpdates(language: ComicLanguage, mediaKind: com.raven.app.core.model.MediaKind?): Flow<HomeFeed> {
        val recentRequest = FeedRequest(
            siteId = SiteId.HANIME1,
            section = "recent",
            sort = FeedSort.DEFAULT,
        )
        val todayRequest = FeedRequest(
            siteId = SiteId.HANIME1,
            section = "today",
            sort = FeedSort.POPULAR,
        )
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(recentRequest) },
            loadSecondary = { suspendRunCatching { loadFeed(todayRequest) }.getOrNull() },
            assemble = { recentPage, todayPage ->
                VideoSiteSupport.buildHomeFeed(
                    siteId = SiteId.HANIME1,
                    primaryTitle = "最新上市",
                    primaryPage = recentPage,
                    primarySeeAll = recentRequest,
                    rankedTitle = "本日排行",
                    rankedPage = todayPage,
                    rankedSeeAll = todayRequest,
                )
            },
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.HANIME1)
        val section = request.section?.trim()
        val account = if (descriptor.sections.any { it.id == section && it.requiresAuth }) {
            HanimePrivatePage(http, sessionStore)
        } else null
        val url = HanimeSitePlugin.resolveFeedUrl(request, accountUserId = account?.userId)
        val (response, html) = VideoSiteSupport.fetchHtml(
            http = account ?: http,
            siteId = SiteId.HANIME1,
            url = url,
            allowCache = account == null,
            authEpoch = account?.authEpoch,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = HanimeParser::recognizesPage,
        )
        val native = if (account == null) PublicVideoListing.Hanime.parse(html, HanimeSitePlugin.BASE_URL) else null
        val doc by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, url) }
        account?.verifyResponse(url, response, doc)
        val cards = native?.items ?: HanimeParser.parseCards(doc, accountList = account != null)
        // Absolute links in an account list can carry private playlist parameters.
        val rawCards = if (account == null) cards else cards.map { it.copy(url = "${HanimeSitePlugin.BASE_URL}/watch?v=${it.id}") }
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = rawCards,
            filters = request.advancedFilters,
            filterDuration = true,
            filterRating = true,
        )
        val current = request.page.coerceAtLeast(1)
        val lastPage = if (native != null) native.lastPage else doc.select("ul.pagination a[href*=page]").mapNotNull { anchor ->
            pageParamRegex.find(anchor.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
        val heading = if (native != null) native.heading else HtmlUrlCleaner.cleanText(
            doc.selectFirst("h1, .horizontal-row-title h3")?.text().orEmpty(),
        ).ifBlank { null }
        account?.requireCurrentSession()
        return numberedFeedPage(
            items = filtered,
            page = current,
            lastPage = lastPage,
            title = heading,
            fromCache = response.fromCache,
        )
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = when {
        !request.query.isNullOrBlank() -> HanimeSitePlugin.SEARCH_SORTS
        request.section in setOf("my_likes", "my_saves", "my_subscriptions") -> listOf(FeedSort.NEWEST)
        request.section in setOf("today", "week", "month", "watching") -> listOf(FeedSort.POPULAR)
        request.section == "liked" -> listOf(FeedSort.LIKES)
        request.section.isNullOrBlank() || request.section == "recent" -> descriptor.feedSorts
        else -> listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.DURATION)
    }
}

private class HanimePrivatePage(
    private val http: HttpClientAdapter,
    private val store: SiteSessionStore,
) : HttpClientAdapter by http {
    // Pin before looking up the UID. A switch must never pair A's URL with B's cookies.
    val authEpoch = store.authEpoch(SiteId.HANIME1)
    val userId = store.getSecret(SiteId.HANIME1, HanimeAuthProvider.HANIME_USER_ID_KEY)
        ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: authRequired()

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        // VideoSiteHttp can retry after a 429; check again after its backoff.
        requireCurrentSession()
        val response = http.execute(request)
        if (response.code == 401 && !response.fromCache && !VideoSiteSupport.isChallengeResponse(response, response.bodyText()) &&
            sitePath(response.finalUrl) == sitePath(request.url)
        ) {
            store.rejectSession(SiteId.HANIME1, authEpoch)
        }
        // An error response can also delete the last cookie, before normal HTTP error mapping.
        if (!response.isSuccessful) requireCurrentSession()
        return response
    }

    fun requireCurrentSession() {
        if (!HanimeAuthProvider.hasLocalSession(store) ||
            store.getSecret(SiteId.HANIME1, HanimeAuthProvider.HANIME_USER_ID_KEY) != userId ||
            store.authEpoch(SiteId.HANIME1) != authEpoch
        ) {
            authRequired()
        }
    }

    fun verifyResponse(url: String, response: SiteHttpResponse, doc: Document) {
        // The cookie summary can outlive the actual cookie. Author links are not login evidence.
        if (!response.fromCache && sitePath(response.finalUrl) == "/login") {
            store.rejectSession(SiteId.HANIME1, authEpoch)
        }
        if (response.fromCache || sitePath(response.finalUrl) != sitePath(url) ||
            HanimeRoutes.extractUserId(doc) != userId
        ) {
            authRequired()
        }
    }

    private fun sitePath(url: String): String? = UrlSanitizer.parseUriOrNull(url)
        ?.takeIf { UrlSanitizer.isHttpsUrl(url) && HanimeSitePlugin.DESCRIPTOR.matchesHost(it.host.orEmpty()) }
        ?.rawPath?.trimEnd('/')

    private fun authRequired(): Nothing =
        throw SiteException.AuthRequired("无法确认 Hanime1 登录账号，请重新登录", siteId = SiteId.HANIME1)
}

internal fun buildHanimeSearchSource(
    descriptor: SiteDescriptor,
    feedSource: FeedSource,
): SearchSource = object : SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
    override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
    override val supportedScopes: Set<SearchScope> = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
    )
    override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
    override val supportsExcludeTags: Boolean = false
    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> = HanimeSitePlugin.SEARCH_SORTS
}

internal fun buildHanimeVideoSource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
    descriptor: SiteDescriptor,
): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val target = VideoSiteSupport.resolveAbsolute(HanimeSitePlugin.BASE_URL, url)
            .takeIf { resolved ->
                val parsed = UrlSanitizer.parseUriOrNull(resolved)
                parsed != null && UrlSanitizer.isHttpsUrl(resolved) && descriptor.matchesHost(parsed.host.orEmpty())
            }
            ?: throw SiteException.ParseError("无法识别 Hanime1 视频地址", siteId = SiteId.HANIME1)
        val (_, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.HANIME1,
            url = target,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = HanimeParser::recognizesPage,
        )
        return NativePlayerPage.Hanime.parse(html, target, HanimeSitePlugin.BASE_URL)
            ?: throw SiteException.ParseError(
                if (HanimeSitePlugin.videoId(target) == null) "详情页无法识别：缺少视频 ID"
                else "详情页没有播放地址，可能需要登录或站点已改版",
                siteId = SiteId.HANIME1,
            )
    }
}
