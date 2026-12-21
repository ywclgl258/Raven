package com.raven.app.sites.video

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.appendPageQuery
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CospieSitePlugin(
    private val http: HttpClientAdapter,
    private val sessions: SiteSessionStore,
) : SitePlugin, FeedSource, SearchSource, VideoSource, LinkResolver {
    override val descriptor = DESCRIPTOR
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val videoSource: VideoSource = this
    override val linkResolver: LinkResolver = this
    private val ageConfirmationLock = Mutex()

    override val authProvider: AuthProvider = object : AuthProvider {
        override val mode = AuthMode.AgeConfirmation

        override suspend fun confirmAge(): AuthState = ageConfirmationLock.withLock {
            submitAgeConfirmation()
            ageState(confirmed = true)
        }

        override suspend fun currentAuthState(): AuthState = ageConfirmationLock.withLock {
            ageState(confirmed = hasConfirmedSession())
        }

        override suspend fun setAutomaticAgeConfirmation(enabled: Boolean) = ageConfirmationLock.withLock {
            if (enabled && !hasConfirmedSession()) throw ageRequired()
            val expiresAt = if (enabled) (System.currentTimeMillis() + AUTOMATIC_CONFIRMATION_VALID_MS).toString() else null
            sessions.saveSecret(id, AUTOMATIC_CONFIRMATION_EXPIRY_KEY, expiresAt)
        }

        override suspend fun logout() = ageConfirmationLock.withLock { sessions.clearSite(id) }
    }

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(id, section = HOME.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, HOME.title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = fetchPage(feedUrl(request))
        val listing = CospieParser.nativeListing(page)
        val document = page.document
        val items = listing?.first ?: CospieParser.publicListing(document)
        if (items.isEmpty() && !CospieParser.isEmptyListing(document)) {
            throw SiteException.ParseError("Cospie 未返回可识别的视频列表", id)
        }
        val next = if (listing == null) CospieParser.nextPage(document) else listing.second
        return FeedPage(items, nextPage = next, hasMore = next != null, title = request.query?.trim()?.takeIf { it.isNotEmpty() } ?: HOME.title)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = DESCRIPTOR.feedSorts

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val link = CospieParser.videoLink(url) ?: throw SiteException.ParseError("无法识别 Cospie 视频地址", id)
        val page = fetchPage(link.canonicalUrl)
        return CospieParser.nativeDetail(page, link) ?: CospieParser.detail(page.document, link)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        CospieParser.videoLink(url)?.let { return it }
        val uri = CospieParser.siteUri(url) ?: return null
        if (uri.rawPath.orEmpty().trimEnd('/').isNotEmpty()) return null
        val query = VideoSiteSupport.queryParam(uri, "q")?.trim()?.takeIf { it.isNotEmpty() }
        val page = VideoSiteSupport.queryParam(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return ResolvedLink.Feed(FeedRequest(id, section = HOME.id, query = query, page = page))
    }

    private fun feedUrl(request: FeedRequest): String {
        VideoFeedRoute.Cospie.url(request, CospieParser.BASE_URL)?.let { return it }
        val query = request.query?.trim().orEmpty()
        val origin = if (query.isBlank()) HOME_URL else "$HOME_URL?q=${HtmlUrlCleaner.encodeQueryParam(query)}"
        return appendPageQuery(origin, request.page)
    }

    private suspend fun fetchPage(url: String): VideoHtmlPage {
        val page = requestPage(url)
        if (!CospieParser.isAgeGate(page.document)) return page
        if (!automaticConfirmationAllowed() || !CospieParser.isCurrentAgeConfirmation(page.document)) throw ageRequired()

        return ageConfirmationLock.withLock {
            // Another request may already have restored the site session while this request waited.
            val current = requestPage(url)
            if (!CospieParser.isAgeGate(current.document)) return@withLock current
            if (!automaticConfirmationAllowed() || !CospieParser.isCurrentAgeConfirmation(current.document)) throw ageRequired()
            submitAgeConfirmation()
            requestPage(url).also { if (CospieParser.isAgeGate(it.document)) throw ageRequired() }
        }
    }

    private suspend fun requestPage(url: String): VideoHtmlPage {
        val (response, html) = VideoSiteSupport.fetchHtml(
            http, id, url, allowCache = false, recognizesPage = CospieParser::recognizesPage,
        )
        return checkedPage(html, response.finalUrl.ifBlank { url })
    }

    private suspend fun submitAgeConfirmation() {
        val response = http.execute(
            SiteHttpRequest(url = AGE_CONFIRMATION_URL, siteId = id, allowCache = false, allowRetry = false),
        )
        val page = checkedPage(
            VideoSiteSupport.ensureSuccess(response, id, recognizesPage = CospieParser::recognizesPage),
            response.finalUrl,
        )
        if (CospieParser.isAgeGate(page.document)) throw ageRequired()
        if (CospieParser.cards(page.document).isEmpty()) throw SiteException.ParseError("Cospie 未确认目录访问权限", id)
    }

    private suspend fun hasConfirmedSession(): Boolean = sessions.getCookies(id).isNotEmpty() &&
        CospieParser.cards(requestPage(HOME_URL).document).isNotEmpty()

    private fun automaticConfirmationAllowed(): Boolean =
        (sessions.getSecret(id, AUTOMATIC_CONFIRMATION_EXPIRY_KEY)?.toLongOrNull() ?: 0L) > System.currentTimeMillis()

    private fun ageState(confirmed: Boolean) = AuthState(
        isAuthenticated = confirmed, epoch = sessions.authEpoch(id), automaticAgeConfirmation = automaticConfirmationAllowed(),
    )

    private fun ageRequired(): SiteException.AuthRequired {
        val status = if (automaticConfirmationAllowed()) "已授权自动恢复，可在站点设置关闭。" else "未授权自动恢复。"
        return SiteException.AuthRequired("本站年龄确认：请确认已满 18 周岁且当地允许访问。$status", id)
    }

    private fun checkedPage(html: String, finalUrl: String): VideoHtmlPage {
        if (CospieParser.siteUri(finalUrl) == null) throw SiteException.ParseError("Cospie 页面跳转到了站外", id)
        return VideoHtmlPage(html, finalUrl, false)
    }

    companion object {
        private const val AUTOMATIC_CONFIRMATION_EXPIRY_KEY = "automatic_age_confirmation_expires_at"
        private val AUTOMATIC_CONFIRMATION_VALID_MS = TimeUnit.DAYS.toMillis(365)
        private const val HOME_URL = "${CospieParser.BASE_URL}/"
        private const val AGE_CONFIRMATION_URL = "${CospieParser.BASE_URL}/age?next=/"
        private val HOME = SiteSectionSpec("home", "首页视频", defaultSort = FeedSort.DEFAULT, mediaKind = MediaKind.VIDEO)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.COSPIE,
            displayName = "Cospie",
            primaryKind = MediaKind.VIDEO,
            defaultHost = CospieParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH,
                SiteCapability.AUTH, SiteCapability.AGE_CONFIRMATION, SiteCapability.RELATED,
            ),
            feedSorts = listOf(FeedSort.DEFAULT),
            sections = listOf(HOME),
            networkProfile = SiteNetworkProfile(referer = HOME_URL, mediaReferer = HOME_URL),
        )
    }
}
