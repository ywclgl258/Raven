package com.raven.app.sites.video
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.common.RustParsers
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
import com.raven.app.core.sitespi.HostRouter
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

private fun RustParsers.Frame.readHanimeListing(): VideoListingPage {
    val current = int().takeIf { it >= 0 }
    val last = int().takeIf { it >= 0 }
    val heading = text().ifBlank { null }
    val cards = PublicVideoListing.Hanime.readCards(this, HanimeSitePlugin.BASE_URL)
    return VideoListingPage(cards, current, last, heading)
}

internal fun rewriteHanimeBackupMediaUrl(url: String, enabled: Boolean): String {
    if (!enabled || url.isBlank()) return url
    val prefix = "https://${HanimeSitePlugin.PRIMARY_MEDIA_CDN_HOST}"
    return if (url.startsWith(prefix, ignoreCase = true)) {
        "https://${HanimeSitePlugin.BACKUP_MEDIA_CDN_HOST}" + url.substring(prefix.length)
    } else {
        url
    }
}

private fun VideoDetail.applyBackupMediaCdn(enabled: Boolean): VideoDetail {
    if (!enabled) return this
    return copy(
        item = item.copy(coverUrl = rewriteHanimeBackupMediaUrl(item.coverUrl, true)),
        streams = streams.map { it.copy(url = rewriteHanimeBackupMediaUrl(it.url, true)) },
        downloadStreams = downloadStreams.map { it.copy(url = rewriteHanimeBackupMediaUrl(it.url, true)) },
        related = related.map { it.copy(coverUrl = rewriteHanimeBackupMediaUrl(it.coverUrl, true)) },
    )
}

internal fun buildHanimeFeedSource(
    http: HttpClientAdapter,
    sessionStore: SiteSessionStore,
    hostRouter: HostRouter,
    rateLimitBackoffMs: Long,
    descriptor: SiteDescriptor,
    useBackupMediaCdn: () -> Boolean = { false },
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
        val parser = SitePageParser(150)
        val (response, html, frame) = if (account == null) {
            VideoSiteHttp.fetchHtmlWithMirror(
                http = http,
                router = hostRouter,
                siteId = SiteId.HANIME1,
                url = url,
                allowCache = true,
                rateLimitBackoffMs = rateLimitBackoffMs,
                recognizesPage = HanimeParser::recognizesPage,
                parser = parser,
            )
        } else {
            VideoSiteHttp.fetch(
                http = account,
                siteId = SiteId.HANIME1,
                request = SiteHttpRequest(
                    url = url, siteId = SiteId.HANIME1, allowCache = false, authEpoch = account.authEpoch,
                ),
                backoff = rateLimitBackoffMs,
                recognizesPage = HanimeParser::recognizesPage,
                parser = null,
            )
        }
        val listing = if (account == null) {
            // Keep header-only pages, including the empty header for unusable public cards.
            parser.decode(html.ifEmpty { " " }, frame) { readHanimeListing() }
        } else {
            account.verifyResponse(url, response, html)
        }
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = listing?.items.orEmpty(),
            filters = request.advancedFilters,
            filterDuration = true,
            filterRating = true,
        )
        val backupCdn = useBackupMediaCdn()
        val mappedItems = if (backupCdn) {
            filtered.map { it.copy(coverUrl = rewriteHanimeBackupMediaUrl(it.coverUrl, true)) }
        } else {
            filtered
        }
        val current = request.page.coerceAtLeast(1)
        account?.requireCurrentSession()
        return numberedFeedPage(
            items = mappedItems,
            page = current,
            lastPage = listing?.lastPage,
            title = listing?.heading,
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

    fun verifyResponse(url: String, response: SiteHttpResponse, html: String): VideoListingPage {
        if (response.fromCache) authRequired()
        val path = sitePath(response.finalUrl) ?: authRequired()
        val listing = RustParsers.request(429, {
            int(8)
            text(html)
            text(url)
            text(path)
        }) {
            val profileId = text()
            val hasAuthForm = flag()
            val isLoginRedirect = flag()
            val challenge = flag()
            if (challenge) {
                throw SiteException.Forbidden(isChallenge = true, message = "站点要求浏览器验证", siteId = SiteId.HANIME1)
            }
            if (isLoginRedirect) store.rejectSession(SiteId.HANIME1, authEpoch)
            // A login modal can coexist with a signed-in header. Only a redirect expires the session.
            if (hasAuthForm && profileId.isEmpty()) {
                throw SiteException.AuthRequired("原站要求登录后访问", siteId = SiteId.HANIME1)
            }
            if (path != sitePath(url) || profileId != userId) authRequired()
            if (!flag()) throw SiteException.ParseError("原站列表中的视频无法解析", siteId = SiteId.HANIME1)
            readHanimeListing()
        }
        if (listing == null) throw SiteException.ParseError("无法解析 Hanime1 账号列表", siteId = SiteId.HANIME1)
        return listing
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
    hostRouter: HostRouter,
    rateLimitBackoffMs: Long,
    descriptor: SiteDescriptor,
    useBackupMediaCdn: () -> Boolean = { false },
): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val target = VideoSiteSupport.resolveAbsolute(HanimeSitePlugin.BASE_URL, url)
            .takeIf { resolved ->
                val parsed = UrlSanitizer.parseUriOrNull(resolved)
                parsed != null && UrlSanitizer.isHttpsUrl(resolved) && descriptor.matchesHost(parsed.host.orEmpty())
            }
            ?: throw SiteException.ParseError("无法识别 Hanime1 视频地址", siteId = SiteId.HANIME1)
        val (_, html, frame) = VideoSiteHttp.fetchHtmlWithMirror(
            http = http,
            router = hostRouter,
            siteId = SiteId.HANIME1,
            url = target,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = HanimeParser::recognizesPage,
            parser = NativePlayerPage.Hanime.parser,
        )
        return NativePlayerPage.Hanime.parse(html, target, HanimeSitePlugin.BASE_URL, frame)
            ?.applyBackupMediaCdn(useBackupMediaCdn())
            ?: throw SiteException.ParseError(
                if (HanimeSitePlugin.videoId(target) == null) "详情页无法识别：缺少视频 ID"
                else "详情页没有播放地址，可能需要登录或站点已改版",
                siteId = SiteId.HANIME1,
            )
    }
}
