package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.readAccount
import com.raven.app.core.sitespi.rejectSession
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import org.jsoup.nodes.Element

/**
 * Rule34Video (`rule34video.com`) — Kernel Video Sharing (KVS) SSR video tube.
 */
class R34vSitePlugin @JvmOverloads constructor(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val rateLimitBackoffMs: Long = 30_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override suspend fun workFeatures() = VideoSiteSupport.embeddedDiscussion

    override val pacingPolicy: SitePacingPolicy = SitePacingPolicy(
        paceMediaRequests = true,
        rateLimitCooldownMs = rateLimitBackoffMs.takeIf { it > 0L } ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS,
    )

    private suspend fun loadAccountPage(request: FeedRequest, url: String): FeedPage = sessionStore.readAccount(id) { epoch ->
        if (!authProvider.currentAuthState().isAuthenticated) throw SiteException.AuthRequired(siteId = id)
        val response = http.getText(url, siteId = id, allowCache = false, authEpoch = epoch)
        if (response.fromCache) throw SiteException.ParseError("请刷新原站账号列表", id)
        val html = try {
            VideoSiteSupport.ensureSuccess(response, id, checkChallenge = true)
        } catch (error: SiteException.AuthRequired) {
            if (VideoSiteSupport.isChallengeResponse(response, response.bodyText())) throw SiteException.Forbidden(true, siteId = id)
            if (response.finalUrl == url) sessionStore.rejectSession(id, epoch)
            throw error
        }
        val loggedIn = html.hasR34vLogout()
        val guestHome = response.finalUrl == "$BASE_URL/" && html.contains("id=\"login\"")
        val loginForm = response.finalUrl == url && html.contains("id=\"login_username\"")
        if (!loggedIn && (guestHome || loginForm || response.finalUrl == "$BASE_URL/login/")) {
            sessionStore.rejectSession(id, epoch)
        }
        if (response.finalUrl != url) throw SiteException.ParseError("原站账号页发生跳转，请重新验证", id)
        if (!loggedIn) throw SiteException.ParseError("原站未返回登录标识，请重新验证", id)
        parseFeed(html, request, baseUrl = url, fromCache = false)
    }

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

        override fun homeUpdates(language: ComicLanguage, mediaKind: com.raven.app.core.model.MediaKind?): Flow<HomeFeed> {
            // R34V rate-limits bursty parallel page requests; keep the two home sections sequential.
            val latestRequest = FeedRequest(
                siteId = SiteId.R34V,
                section = "latest",
                sort = FeedSort.NEWEST,
            )
            val popularRequest = FeedRequest(
                siteId = SiteId.R34V,
                section = "popular",
                sort = FeedSort.VIEWS_WEEK,
            )
            return progressiveHomeFeed(
                concurrent = false,
                loadPrimary = { loadFeed(latestRequest) },
                loadSecondary = { suspendRunCatching { loadFeed(popularRequest) }.getOrNull() },
                assemble = { latestPage, popularPage ->
                    VideoSiteSupport.buildHomeFeed(
                        siteId = SiteId.R34V,
                        primaryTitle = "最新更新",
                        primaryPage = latestPage,
                        primarySeeAll = latestRequest,
                        rankedTitle = "本周热门",
                        rankedPage = popularPage,
                        rankedSeeAll = popularRequest,
                    )
                },
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.R34V)
            if (request.isR34vRecommendation && request.page > 1) return FeedPage(emptyList(), totalPages = 1)
            val url = resolveFeedUrl(request)
            if (request.section?.trim() in R34vRoutes.accountPaths) return loadAccountPage(request, url)
            val query = request.query?.trim().orEmpty()
            val scoped = query.isNotEmpty() && request.scope in setOf(
                SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER,
            )
            val (response, html) = try {
                fetchFeedHtml(url)
            } catch (error: SiteException) {
                when {
                    scoped && isScopedSearchMiss(error) -> try {
                        fetchFeedHtml(resolveFeedUrl(request.copy(scope = SearchScope.ALL)))
                    } catch (_: SiteException.NotFound) {
                        return FeedPage(items = emptyList(), totalPages = 1, title = query)
                    }
                    query.isNotEmpty() && error is SiteException.NotFound ->
                        return FeedPage(items = emptyList(), totalPages = 1, title = query)
                    else -> throw error
                }
            }
            inspectPageRestriction(
                response = response,
                html = html,
                hasExpectedContent = html.contains("class=\"thumb") ||
                    html.contains("list-videos") || html.contains("empty-content"),
                authRequiredMessage = "此页面需要登录，请在设置中登录",
            )?.let { throw it }
            val parsed = parseFeed(html, request, baseUrl = BASE_URL, fromCache = response.fromCache)
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = parsed.items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = true,
            )
            return if (filtered === parsed.items) parsed else parsed.copy(items = filtered)
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> =
            if (request.section in R34vRoutes.accountPaths) listOf(FeedSort.NEWEST) else descriptor.feedSorts

        private suspend fun fetchFeedHtml(url: String) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.R34V,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = R34vParser::recognizesPage,
        )
    }

    override val searchSource: SearchSource = object : SearchSource {
        override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)

        override val supportedScopes: Set<SearchScope> = setOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
            SearchScope.CHARACTER,
        )
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters

        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            if (scope == SearchScope.ALL) {
                descriptor.feedSorts
            } else {
                descriptor.feedSorts.filterNot { it == FeedSort.RELEVANCE }
            }
    }

    override val videoSource: VideoSource = R34vVideoSource(http, rateLimitBackoffMs)

    override val directorySource: DirectorySource = object : DirectorySource {
        override fun filterLoadedPages(section: String) = true

        override suspend fun loadDirectory(
            section: String,
            page: Int,
            query: String?,
        ): List<DirectoryEntry> {
            val url = directoryUrl(section, page) ?: return emptyList()
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.R34V,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
                recognizesPage = R34vParser::recognizesPage,
            )
            val entries = when {
                section == "works" -> parseWorksDirectory(html, BASE_URL)
                section == "artists" || section.startsWith("work:") -> parseRankingDirectory(html, BASE_URL)
                else -> parseStandardDirectory(html, section, BASE_URL)
            }
            if (entries.isEmpty()) {
                inspectPageRestriction(
                    response = response,
                    html = html,
                    hasExpectedContent = false,
                    authRequiredMessage = "此目录需要登录，请在设置中登录",
                )?.let { throw it }
            }
            val q = query?.trim().orEmpty()
            return if (q.isEmpty()) {
                entries
            } else {
                entries.filter {
                    it.title.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true)
                }
            }
        }

        override fun directorySections(): List<SiteSectionSpec> =
            descriptor.sections.filter { it.isDirectory }
    }

    override val accountWriter = r34vWriter(http, sessionStore)
    override val authProvider: AuthProvider = R34vAuthProvider(http, sessionStore)

    override val linkResolver: LinkResolver = R34vLinkResolver()

    companion object {
        const val BASE_URL: String = "https://rule34video.com"
        private const val DEFAULT_RATE_LIMIT_COOLDOWN_MS: Long = 30_000L

        val DESCRIPTOR: SiteDescriptor = R34vModels.DESCRIPTOR

        private fun isScopedSearchMiss(error: SiteException): Boolean =
            error is SiteException.NotFound || (error is SiteException.Forbidden && !error.isChallenge)

        internal fun isRateLimitNotice(text: String): Boolean = R34vRestrictions.isRateLimitNotice(text)

        internal fun isRateLimitedHtml(html: String): Boolean = R34vRestrictions.isRateLimitedHtml(html)

        internal fun inspectPageRestriction(
            response: SiteHttpResponse,
            html: String,
            hasExpectedContent: Boolean,
            authRequiredMessage: String,
        ): SiteException? = R34vRestrictions.inspectPageRestriction(
            response = response,
            html = html,
            hasExpectedContent = hasExpectedContent,
            authRequiredMessage = authRequiredMessage,
        )

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String =
            R34vRoutes.resolveFeedUrl(request, baseUrl)

        fun directoryUrl(section: String, page: Int = 1, baseUrl: String = BASE_URL): String? =
            R34vDirectoryParser.directoryUrl(section, page, baseUrl)

        fun parseCards(rootContainer: Element, baseUrl: String = BASE_URL): List<MediaItem> =
            R34vParser.parseCards(rootContainer, baseUrl)

        fun parseFeed(
            html: String,
            request: FeedRequest,
            baseUrl: String = BASE_URL,
            fromCache: Boolean = false,
        ): FeedPage = R34vParser.parseFeed(html, request, baseUrl, fromCache)

        fun extractFlashvars(scripts: List<String>): Map<String, String> =
            R34vParser.extractFlashvars(scripts)

        fun parseDetail(html: String, fallbackUrl: String, baseUrl: String = BASE_URL): VideoDetail =
            R34vParser.parseDetail(html, fallbackUrl, baseUrl)

        fun parseStandardDirectory(html: String, segment: String, baseUrl: String = BASE_URL): List<DirectoryEntry> =
            R34vDirectoryParser.parseStandardDirectory(html, segment, baseUrl)

        fun parseWorksDirectory(html: String, baseUrl: String = BASE_URL): List<DirectoryEntry> =
            R34vDirectoryParser.parseWorksDirectory(html, baseUrl)

        fun parseRankingDirectory(html: String, baseUrl: String = BASE_URL): List<DirectoryEntry> =
            R34vDirectoryParser.parseRankingDirectory(html, baseUrl)
    }
}
