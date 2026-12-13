package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.cookieRequestHeaders
import org.jsoup.Jsoup

private const val SESSION_MARKER_KEY: String = "r34v_logged_in"

/**
 * Rule34Video form-credential auth provider (CSRF handshake + PHPSESSID tracking).
 */
internal class R34vAuthProvider(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
) : AuthProvider {
    override val credentialEndpoints get() = setOf("${R34vSitePlugin.BASE_URL}/login/")
    override val mode: AuthMode = AuthMode.FormCredentials

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val trimmedUser = username.trim()
        if (trimmedUser.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请填写用户名和密码", siteId = SiteId.R34V)
        }
        val loginUrl = "${R34vSitePlugin.BASE_URL}/login/"
        val previousCookies = sessionStore.getCookies(SiteId.R34V)
        val previousSessionId = previousCookies["PHPSESSID"]?.takeIf { it.isNotBlank() }
        // Use pre-login cookies (excluding any prior PHPSESSID) only for the CSRF handshake so
        // switching accounts cannot impersonate the previous session or inherit old cookies.
        val preLoginCookies = previousCookies.filterKeys { it != "PHPSESSID" }
        val getResp = http.execute(
            SiteHttpRequest(
                url = loginUrl,
                siteId = SiteId.R34V,
                kind = SiteRequestKind.PAGE,
                headers = cookieRequestHeaders(preLoginCookies, preserveStoredPairs = true),
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.ISOLATED,
            ),
        )
        val loginHtml = VideoSiteSupport.ensureSuccess(getResp, SiteId.R34V, checkChallenge = true)
        if (R34vSitePlugin.isRateLimitedHtml(loginHtml)) {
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
                headers = cookieRequestHeaders(csrfCookies, preserveStoredPairs = true),
                followRedirects = true,
            )
            val body = VideoSiteSupport.ensureSuccess(postResp, SiteId.R34V, checkChallenge = true)
            val doc = Jsoup.parse(body)
            val errorText = HtmlUrlCleaner.cleanText(
                doc.selectFirst(".generic-error, .alert-error")?.text().orEmpty(),
            )
            if (errorText.isNotBlank() && R34vSitePlugin.isRateLimitNotice(errorText)) {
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
            if (!provesNewLogin && R34vSitePlugin.isRateLimitedHtml(body)) {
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
