package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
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
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.suspendRunCatching
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Rule34Video (`rule34video.com`) — Kernel Video Sharing (KVS) SSR video tube.
 */
class R34vSitePlugin(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val rateLimitBackoffMs: Long = 30_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val pacingPolicy: SitePacingPolicy = SitePacingPolicy(
        paceMediaRequests = true,
        rateLimitCooldownMs = rateLimitBackoffMs.takeIf { it > 0L } ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS,
    )

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, emptyList())

        override suspend fun loadHome(
            language: ComicLanguage,
            excludeTags: List<String>,
        ): HomeFeed {
            val filters = if (excludeTags.isEmpty()) {
                AdvancedSearchFilters()
            } else {
                AdvancedSearchFilters(excludeTags = excludeTags)
            }
            // R34V rate-limits bursty parallel page requests; keep the two home sections sequential.
            val latestRequest = FeedRequest(
                siteId = SiteId.R34V,
                section = "latest",
                sort = FeedSort.NEWEST,
                advancedFilters = filters,
            )
            val popularRequest = FeedRequest(
                siteId = SiteId.R34V,
                section = "popular",
                sort = FeedSort.VIEWS,
                advancedFilters = filters,
            )
            val latestPage = loadFeed(latestRequest)
            val popularPage = suspendRunCatching { loadFeed(popularRequest) }.getOrNull()
            return VideoSiteSupport.buildHomeFeed(
                siteId = SiteId.R34V,
                primaryTitle = "最新更新",
                primaryPage = latestPage,
                primarySeeAll = latestRequest,
                rankedTitle = "热门榜",
                rankedPage = popularPage,
                rankedSeeAll = popularRequest,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.R34V)
            val url = resolveFeedUrl(request)
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.R34V,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            inspectPageRestriction(
                response = response,
                html = html,
                hasExpectedContent = html.contains("class=\"thumb") || html.contains("list-videos"),
                authRequiredMessage = "此页面需要登录，请在设置中登录",
            )?.let { throw it }
            val parsed = parseFeed(html, request, baseUrl = BASE_URL, fromCache = response.fromCache)
            val filtered = VideoSiteSupport.applyLocalFilters(
                items = parsed.items,
                filters = request.advancedFilters,
                filterDuration = true,
                filterRating = true,
                filterExcludeTags = true,
            )
            return parsed.copy(items = filtered)
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = descriptor.feedSorts
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(
            SearchScope.ALL,
            SearchScope.TAG,
            SearchScope.AUTHOR,
            SearchScope.CHARACTER,
        )
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
        override val supportsExcludeTags: Boolean = true
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            if (scope == SearchScope.ALL) {
                descriptor.feedSorts
            } else {
                descriptor.feedSorts.filterNot { it == FeedSort.RELEVANCE }
            }
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val target = VideoSiteSupport.resolveAbsolute(BASE_URL, url)
                .takeIf { resolved ->
                    val parsed = UrlSanitizer.parseUriOrNull(resolved)
                    parsed != null && UrlSanitizer.isHttpsUrl(resolved) && descriptor.matchesHost(parsed.host.orEmpty())
                }
                ?: throw SiteException.ParseError("无法识别 Rule34Video 视频地址", siteId = SiteId.R34V)
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.R34V,
                url = target,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            inspectPageRestriction(
                response = response,
                html = html,
                hasExpectedContent = html.contains("flashvars"),
                authRequiredMessage = "此视频需要登录后观看",
            )?.let { throw it }
            return parseDetail(html, target, BASE_URL)
        }
    }

    override val directorySource: DirectorySource = object : DirectorySource {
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

    override val authProvider: AuthProvider = object : AuthProvider {
        override val mode: AuthMode = AuthMode.FormCredentials

        override suspend fun loginWithCredentials(username: String, password: String): AuthState {
            val trimmedUser = username.trim()
            if (trimmedUser.isBlank() || password.isEmpty()) {
                throw SiteException.AuthRequired("请填写用户名和密码", siteId = SiteId.R34V)
            }
            val loginUrl = "$BASE_URL/login/"
            val previousCookies = sessionStore.getCookies(SiteId.R34V)
            val previousSessionId = previousCookies["PHPSESSID"]?.takeIf { it.isNotBlank() }
            // Use pre-login cookies (excluding any prior PHPSESSID) only for the CSRF handshake so
            // switching accounts cannot impersonate the previous session or inherit old cookies.
            val preLoginCookies = previousCookies.filterKeys { it != "PHPSESSID" }
            val getHeaders = if (preLoginCookies.isNotEmpty()) {
                mapOf("Cookie" to VideoSiteSupport.formatCookieHeader(preLoginCookies))
            } else {
                emptyMap()
            }
            val getResp = http.execute(
                SiteHttpRequest(
                    url = loginUrl,
                    siteId = SiteId.R34V,
                    kind = SiteRequestKind.PAGE,
                    headers = getHeaders,
                    allowCookies = false,
                    allowCache = false,
                    allowRetry = false,
                    sessionScope = RequestSessionScope.ISOLATED,
                ),
            )
            val loginHtml = VideoSiteSupport.ensureSuccess(getResp, SiteId.R34V, checkChallenge = true)
            if (isRateLimitedHtml(loginHtml)) {
                throw SiteException.RateLimited(
                    retryAfterSeconds = getResp.retryAfterSeconds,
                    message = "Rule34Video 登录请求触发限流，建议切换代理路线/节点或稍后重试",
                    siteId = SiteId.R34V,
                )
            }
            val csrfToken = Jsoup.parse(loginHtml)
                .selectFirst("input[name=remember_me_csrf_token]")
                ?.attr("value")
                ?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("无法读取登录令牌，站点可能要求浏览器验证", siteId = SiteId.R34V)

            val csrfCookies = LinkedHashMap(preLoginCookies)
            csrfCookies.putAll(VideoSiteSupport.extractSetCookies(getResp))

            val postHeaders = if (csrfCookies.isNotEmpty()) {
                mapOf("Cookie" to VideoSiteSupport.formatCookieHeader(csrfCookies))
            } else {
                emptyMap()
            }

            // Clear the prior cookie bucket before POST so redirect-chain jar writes contain only
            // cookies issued by this login attempt; restore it on failure.
            if (previousCookies.isNotEmpty()) {
                sessionStore.replaceCookies(SiteId.R34V, emptyMap())
            }

            return try {
                val postResp = http.postForm(
                    url = loginUrl,
                    fields = linkedMapOf(
                        "username" to trimmedUser,
                        "pass" to password,
                        "action" to "login",
                        "remember_me" to "1",
                        "remember_me_csrf_token" to csrfToken,
                    ),
                    siteId = SiteId.R34V,
                    headers = postHeaders,
                    followRedirects = true,
                )
                val body = VideoSiteSupport.ensureSuccess(postResp, SiteId.R34V, checkChallenge = true)
                val doc = Jsoup.parse(body)
                val errorText = HtmlUrlCleaner.cleanText(
                    doc.selectFirst(".generic-error, .alert-error")?.text().orEmpty(),
                )
                if (errorText.isNotBlank() && isRateLimitNotice(errorText)) {
                    throw SiteException.RateLimited(
                        retryAfterSeconds = postResp.retryAfterSeconds,
                        message = "Rule34Video 登录请求触发限流，建议切换代理路线/节点或稍后重试",
                        siteId = SiteId.R34V,
                    )
                }
                if (errorText.isNotBlank()) {
                    throw SiteException.AuthRequired(errorText, siteId = SiteId.R34V)
                }
                val provesNewLogin = body.contains("action=logout") || body.contains("/logout/")
                if (!provesNewLogin && isRateLimitedHtml(body)) {
                    throw SiteException.RateLimited(
                        retryAfterSeconds = postResp.retryAfterSeconds,
                        message = "Rule34Video 登录请求触发限流，建议切换代理路线/节点或稍后重试",
                        siteId = SiteId.R34V,
                    )
                }
                if (body.contains("id=\"login_username\"") && !provesNewLogin) {
                    throw SiteException.AuthRequired("登录未成功，请检查用户名、密码和邮箱验证", siteId = SiteId.R34V)
                }

                // Determine the fresh session strictly from the POST response and redirect-chain jar.
                val jarAfterPost = sessionStore.getCookies(SiteId.R34V)
                val postSetCookies = VideoSiteSupport.extractSetCookies(postResp)
                val freshCookies = LinkedHashMap<String, String>(jarAfterPost).apply {
                    putAll(postSetCookies)
                }
                val postSessionId = (postSetCookies["PHPSESSID"] ?: jarAfterPost["PHPSESSID"])
                    ?.takeIf { it.isNotBlank() }
                    ?: throw SiteException.AuthRequired("服务器没有返回会话 (缺少 PHPSESSID)", siteId = SiteId.R34V)
                if (previousSessionId != null && postSessionId == previousSessionId && !provesNewLogin) {
                    throw SiteException.AuthRequired("登录未返回新的有效会话，请检查账号状态", siteId = SiteId.R34V)
                }

                sessionStore.storeSessionSnapshot(
                    siteId = SiteId.R34V,
                    cookies = freshCookies,
                    secrets = mapOf(SESSION_MARKER_KEY to "1"),
                    bumpEpoch = true,
                )
                sessionStore.saveUsername(SiteId.R34V, trimmedUser)
                AuthState(
                    isAuthenticated = true,
                    username = trimmedUser,
                    epoch = sessionStore.authEpoch(SiteId.R34V),
                )
            } catch (t: Throwable) {
                sessionStore.replaceCookies(SiteId.R34V, previousCookies)
                throw t
            }
        }

        override suspend fun logout() {
            sessionStore.clearSite(SiteId.R34V)
        }

        override suspend fun currentAuthState(): AuthState {
            val hasSessionCookie = sessionStore.getCookies(SiteId.R34V)["PHPSESSID"]?.isNotBlank() == true
            val hasMarker = sessionStore.getSecret(SiteId.R34V, SESSION_MARKER_KEY) == "1"
            val username = sessionStore.getUsername(SiteId.R34V)?.takeIf { it.isNotBlank() }
            val hasSession = hasSessionCookie && (hasMarker || username != null)
            return AuthState(
                isAuthenticated = hasSession,
                username = if (hasSession) username else null,
                epoch = sessionStore.authEpoch(SiteId.R34V),
            )
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val host = UrlSanitizer.extractHost(url) ?: return false
            return descriptor.matchesHost(host)
        }

        override fun canonicalize(url: String): String? {
            if (!canHandle(url)) return null
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            val path = uri.rawPath.orEmpty()
            videoIdRegex.find(path)?.let { match ->
                return "$BASE_URL/video/${match.groupValues[1]}/"
            }
            return UrlSanitizer.normalizeHttpsUrl(url)
        }

        override fun resolve(url: String): ResolvedLink? {
            if (!canHandle(url)) return null
            val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
            val segments = VideoSiteSupport.pathSegments(uri)
            if (segments.isEmpty()) {
                return ResolvedLink.Feed(FeedRequest(siteId = SiteId.R34V, section = "latest"))
            }
            val sort = parseSortParam(VideoSiteSupport.queryParam(uri, "sort_by"))
            return when (segments[0].lowercase()) {
                "video" -> {
                    val id = segments.getOrNull(1)?.takeIf { it.all(Char::isDigit) } ?: return null
                    ResolvedLink.Video(
                        siteId = SiteId.R34V,
                        id = id,
                        canonicalUrl = "$BASE_URL/video/$id/",
                    )
                }
                "search" -> {
                    val query = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                    val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.R34V,
                            query = query,
                            scope = SearchScope.ALL,
                            sort = sort,
                            page = page,
                        ),
                    )
                }
                "tags" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.R34V, "tags", "$BASE_URL/tags/")
                    } else {
                        val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.R34V,
                                query = slug,
                                scope = SearchScope.TAG,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                }
                "characters" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
                    val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    ResolvedLink.Feed(
                        FeedRequest(
                            siteId = SiteId.R34V,
                            query = slug,
                            scope = SearchScope.CHARACTER,
                            sort = sort,
                            page = page,
                        ),
                    )
                }
                "models" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.R34V, "models", "$BASE_URL/models/")
                    } else {
                        val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.R34V,
                                query = slug,
                                scope = SearchScope.AUTHOR,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                }
                "categories" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.R34V, "categories", "$BASE_URL/categories/")
                    } else {
                        val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.R34V,
                                category = slug,
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                }
                "channels" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                    if (slug == null) {
                        ResolvedLink.Directory(SiteId.R34V, "channels", "$BASE_URL/channels/")
                    } else {
                        val page = segments.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        ResolvedLink.Feed(
                            FeedRequest(
                                siteId = SiteId.R34V,
                                section = "channel:$slug",
                                sort = sort,
                                page = page,
                            ),
                        )
                    }
                }
                "top-characters" -> {
                    val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() }
                    val sec = if (slug == null) "works" else "work:$slug"
                    val canonical = if (slug == null) "$BASE_URL/top-characters/" else "$BASE_URL/top-characters/$slug/"
                    ResolvedLink.Directory(SiteId.R34V, sec, canonical)
                }
                "top-model" -> ResolvedLink.Directory(SiteId.R34V, "artists", "$BASE_URL/top-model/?sort=az")
                "latest-updates" -> {
                    val page = segments.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "latest", sort = sort, page = page))
                }
                "most-popular" -> {
                    val page = segments.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "popular", sort = sort, page = page))
                }
                "top-rated" -> {
                    val page = segments.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "rated", sort = sort, page = page))
                }
                "for-you" -> ResolvedLink.Feed(FeedRequest(SiteId.R34V, section = "foryou", sort = sort))
                else -> null
            }
        }
    }

    companion object {
        const val BASE_URL: String = "https://rule34video.com"
        private const val SESSION_MARKER_KEY: String = "r34v_logged_in"
        private val videoIdRegex = Regex("/video/(\\d+)/?")
        private val tagSeparatorRegex = Regex("[_\\-\\s]+")
        private val titleTagRegex = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE)
        private const val DEFAULT_RATE_LIMIT_COOLDOWN_MS: Long = 30_000L

        private val rateLimitSignals = listOf(
            "error 1015",
            "you are being rate limited",
            "too many requests",
            "429 too many",
            "rate limit exceeded",
            "rate-limit exceeded",
            "rate limited",
            "request limit",
            "daily limit",
            "exceeded the limit",
            "too many connections",
            "temporarily blocked",
            "ip has been temporarily",
            "access temporarily restricted",
            "please slow down",
            "slow down",
            "请求过于频繁",
            "已被限流",
            "触发限流",
        )

        private val accessDeniedSignals = listOf(
            "error 1020",
            "access denied",
            "attention required",
            "your ip has been banned",
            "ip address has been banned",
            "you have been blocked",
        )

        private val loginPromptSignals = listOf(
            "members only",
            "only registered",
            "only for registered",
            "registered users",
            "must be logged in",
            "please log in",
            "please sign in",
            "login required",
            "log in to watch",
            "sign in to watch",
            "log in to view",
            "login to view",
            "private video",
            "friends only",
            "account required",
            "need to log in",
            "need to sign in",
        )

        private val globalPageChromeSignals = listOf(
            "<header",
            "class=\"header",
            "id=\"header",
            "class=\"popup",
            "class=\"modal",
            "login-modal",
            "login_popup",
        )

        internal fun isRateLimitNotice(text: String): Boolean =
            text.isNotBlank() && rateLimitSignals.any { text.contains(it, ignoreCase = true) }

        internal fun isRateLimitedHtml(html: String): Boolean {
            if (html.isBlank()) return false
            return VideoSiteSupport.isRateLimitHtml(html) ||
                rateLimitSignals.any { html.contains(it, ignoreCase = true) }
        }

        internal fun inspectPageRestriction(
            response: SiteHttpResponse,
            html: String,
            hasExpectedContent: Boolean,
            authRequiredMessage: String,
        ): SiteException? {
            if (hasExpectedContent) return null
            if (isRateLimitedHtml(html)) {
                return SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "Rule34Video 已触发限流，建议切换代理路线/节点或稍后重试",
                    siteId = SiteId.R34V,
                )
            }
            if (html.isBlank()) {
                return SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "Rule34Video 返回空响应，可能已触发限流，建议切换代理路线/节点或稍后重试",
                    siteId = SiteId.R34V,
                )
            }
            if (accessDeniedSignals.any { html.contains(it, ignoreCase = true) }) {
                return SiteException.Forbidden(
                    isChallenge = false,
                    message = "Rule34Video 当前节点访问受限或触发风控，建议切换代理路线/节点或稍后重试",
                    siteId = SiteId.R34V,
                )
            }
            if (isExplicitLoginGate(response.finalUrl, html)) {
                return SiteException.AuthRequired(authRequiredMessage, siteId = SiteId.R34V)
            }
            return null
        }

        private fun isExplicitLoginGate(finalUrl: String, html: String): Boolean {
            val path = UrlSanitizer.parseUriOrNull(finalUrl)?.rawPath.orEmpty().lowercase()
            if (path == "/login" || path.startsWith("/login/")) return true
            if (!html.contains("id=\"login_username\"", ignoreCase = true)) return false
            val title = titleTagRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (title.contains("login", ignoreCase = true) ||
                title.contains("log in", ignoreCase = true) ||
                title.contains("sign in", ignoreCase = true)
            ) {
                return true
            }
            if (loginPromptSignals.any { html.contains(it, ignoreCase = true) }) return true
            return globalPageChromeSignals.none { html.contains(it, ignoreCase = true) }
        }

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.R34V,
            displayName = "Rule34Video",
            shortName = "R34V",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO),
            defaultHost = "rule34video.com",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.ADVANCED_SEARCH,
                SiteCapability.DIRECTORY,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.COMMENTS,
                SiteCapability.RELATED,
                SiteCapability.AUTH,
                SiteCapability.STREAM_QUALITIES,
                SiteCapability.SERVER_EXCLUDE_TAGS,
            ),
            feedSorts = listOf(
                FeedSort.RELEVANCE,
                FeedSort.NEWEST,
                FeedSort.VIEWS,
                FeedSort.LIKES,
                FeedSort.RATING,
                FeedSort.DURATION,
                FeedSort.RANDOM,
            ),
            sections = listOf(
                SiteSectionSpec("popular", "热门榜", "看看大家最近在看什么", defaultSort = FeedSort.VIEWS),
                SiteSectionSpec("latest", "最新更新", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec("rated", "高分榜", defaultSort = FeedSort.RATING),
                SiteSectionSpec("foryou", "为你推荐", defaultSort = FeedSort.DEFAULT),
                SiteSectionSpec("categories", "分类", "按内容类型浏览", isDirectory = true),
                SiteSectionSpec("works", "角色与作品", isDirectory = true),
                SiteSectionSpec("artists", "作者排行", isDirectory = true),
                SiteSectionSpec("models", "作者索引", isDirectory = true),
                SiteSectionSpec("tags", "标签索引", isDirectory = true),
                SiteSectionSpec("channels", "频道索引", isDirectory = true),
            ),
            searchScopes = listOf(
                SearchScope.ALL,
                SearchScope.TAG,
                SearchScope.AUTHOR,
                SearchScope.CHARACTER,
            ),
            supportedFilters = setOf(
                AdvancedFilterField.INCLUDE_TAGS,
                AdvancedFilterField.EXCLUDE_TAGS,
                AdvancedFilterField.DURATION,
                AdvancedFilterField.RATING,
            ),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                pageIntervalMs = 1_200L,
                imageIntervalMs = 350L,
            ),
        )

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String {
            val page = request.page.coerceAtLeast(1)
            val query = request.query?.trim().orEmpty()
            val category = request.category?.trim().orEmpty()
            val section = request.section?.trim().orEmpty()

            var isSearch = false
            var isForYou = false
            var effectiveSort = request.sort
            val formattedIncludes = formatIncludeTags(request.advancedFilters.includeTags)
            val formattedExcludes = formatExcludeTags(request.advancedFilters.excludeTags)
            val hasSearchModifiers = formattedIncludes.isNotEmpty() || formattedExcludes.isNotEmpty()
            val path = when {
                query.isNotEmpty() -> {
                    when (request.scope) {
                        SearchScope.ALL -> {
                            isSearch = true
                            val combinedQuery = buildSearchQuery(
                                query = query,
                                formattedIncludes = formattedIncludes,
                                formattedExcludes = formattedExcludes,
                            )
                            "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
                        }
                        SearchScope.TAG, SearchScope.CHARACTER -> {
                            if (hasSearchModifiers) {
                                isSearch = true
                                val tagAnchor = normalizeSearchTerm(query)?.let { term ->
                                    if (term.any(Char::isWhitespace)) "\"$term\"" else term
                                } ?: query
                                val combinedQuery = buildSearchQuery(
                                    query = tagAnchor,
                                    formattedIncludes = formattedIncludes,
                                    formattedExcludes = formattedExcludes,
                                )
                                "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
                            } else {
                                "/tags/${HtmlUrlCleaner.encodePathSegment(query)}/"
                            }
                        }
                        SearchScope.AUTHOR -> "/models/${HtmlUrlCleaner.encodePathSegment(query)}/"
                    }
                }
                category.isNotEmpty() -> "/categories/${HtmlUrlCleaner.encodePathSegment(category)}/"
                section.startsWith("channel:") -> {
                    val slug = section.removePrefix("channel:").trim()
                    "/channels/${HtmlUrlCleaner.encodePathSegment(slug)}/"
                }
                section == "foryou" || section == "for-you" -> {
                    isForYou = true
                    "/for-you/"
                }
                hasSearchModifiers -> {
                    isSearch = true
                    if (effectiveSort == FeedSort.DEFAULT || effectiveSort == FeedSort.RELEVANCE) {
                        effectiveSort = when (section) {
                            "popular", "most-popular" -> FeedSort.VIEWS
                            "rated", "top-rated" -> FeedSort.RATING
                            else -> FeedSort.NEWEST
                        }
                    }
                    val combinedQuery = buildSearchQuery(
                        query = "",
                        formattedIncludes = formattedIncludes,
                        formattedExcludes = formattedExcludes,
                    )
                    "/search/${HtmlUrlCleaner.encodePathSegment(combinedQuery)}/"
                }
                section == "popular" || section == "most-popular" -> "/most-popular/"
                section == "rated" || section == "top-rated" -> "/top-rated/"
                else -> "/latest-updates/"
            }

            val pageSuffix = if (page > 1 && !isForYou) "$page/" else ""
            val sortParam = sortToParam(effectiveSort)
            val sortPart = if (sortParam.isNotEmpty() && (effectiveSort != FeedSort.NEWEST || isSearch)) {
                "?sort_by=$sortParam"
            } else {
                ""
            }
            return "${baseUrl.trimEnd('/')}$path$pageSuffix$sortPart"
        }

        fun directoryUrl(section: String, page: Int = 1, baseUrl: String = BASE_URL): String? =
            R34vDirectoryParser.directoryUrl(section, page, baseUrl)

        private fun normalizeSearchTerm(raw: String): String? {
            val cleaned = raw.trim().removePrefix("-").trim().replace("\"", "")
            if (cleaned.isEmpty()) return null
            val bare = cleaned.substringAfter(':', cleaned).trim()
                .replace(tagSeparatorRegex, " ")
                .trim()
            return bare.takeIf { it.isNotEmpty() }
        }

        private fun formatIncludeTags(includeTags: List<String>): List<String> {
            if (includeTags.isEmpty()) return emptyList()
            return includeTags.mapNotNull { raw ->
                val bare = normalizeSearchTerm(raw) ?: return@mapNotNull null
                if (bare.any { it.code > 0x7F }) return@mapNotNull null
                if (bare.any(Char::isWhitespace)) "\"$bare\"" else bare
            }.distinctBy { it.lowercase() }
        }

        private fun formatExcludeTags(excludeTags: List<String>): List<String> {
            if (excludeTags.isEmpty()) return emptyList()
            return excludeTags.mapNotNull { raw ->
                val bare = normalizeSearchTerm(raw) ?: return@mapNotNull null
                // R34V search index is ASCII/English; keep unmapped non-ASCII terms for local filtering only.
                if (bare.any { it.code > 0x7F }) return@mapNotNull null
                if (bare.any(Char::isWhitespace)) "-\"$bare\"" else "-$bare"
            }.distinctBy { it.lowercase() }
        }

        private fun buildSearchQuery(
            query: String,
            formattedIncludes: List<String>,
            formattedExcludes: List<String>,
        ): String {
            val allModifiers = formattedIncludes + formattedExcludes
            if (allModifiers.isEmpty()) return query
            val existingLower = query.lowercase()
            val pending = allModifiers.filterNot { existingLower.contains(it.lowercase()) }
            if (pending.isEmpty()) return query
            return if (query.isBlank()) {
                pending.joinToString(" ")
            } else {
                "$query ${pending.joinToString(" ")}"
            }
        }

        private fun sortToParam(sort: FeedSort): String = when (sort) {
            FeedSort.NEWEST -> "post_date"
            FeedSort.VIEWS, FeedSort.POPULAR -> "video_viewed"
            FeedSort.LIKES -> "most_favourited"
            FeedSort.RATING -> "rating"
            FeedSort.DURATION -> "duration"
            FeedSort.RANDOM -> "pseudo_rand"
            FeedSort.RELEVANCE, FeedSort.DEFAULT, FeedSort.TRENDING, FeedSort.OLDEST -> ""
        }

        private fun parseSortParam(raw: String?): FeedSort = when (raw?.lowercase()) {
            "post_date" -> FeedSort.NEWEST
            "video_viewed" -> FeedSort.VIEWS
            "most_favourited" -> FeedSort.LIKES
            "rating" -> FeedSort.RATING
            "duration" -> FeedSort.DURATION
            "pseudo_rand" -> FeedSort.RANDOM
            else -> FeedSort.DEFAULT
        }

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
