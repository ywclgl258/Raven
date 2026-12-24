package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.completeLogin
import com.raven.app.core.sitespi.cookieRequestHeaders
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Isolated [AuthProvider] for Hanime1 (`hanime1.me`). WebView login is primary because `/login`
 * sits behind Cloudflare challenges; `loginWithCredentials` stays available as a fast path reusing
 * any stored [ChallengeSession] fingerprint. Account cookies are kept separate from `cf_clearance`.
 */
internal class HanimeAuthProvider(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
) : AuthProvider {

    override val credentialEndpoints get() = setOf("${HanimeSitePlugin.BASE_URL}/login")
    override val mode: AuthMode = AuthMode.WebViewCookie(
        loginUrl = "${HanimeSitePlugin.BASE_URL}/login",
        targetUrl = "${HanimeSitePlugin.BASE_URL}/",
        allowedHosts = setOf("hanime1.me", "www.hanime1.me", "challenges.cloudflare.com"),
        requiredCookies = setOf("hanime1_session"),
        optionalCookies = setOf("laravel_session", "PHPSESSID", "XSRF-TOKEN", ChallengeSession.COOKIE_NAME, "__cf_bm", "_cfuvid"),
    )

    override val supportsCredentialFallback: Boolean = true

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val trimmedEmail = username.trim()
        if (trimmedEmail.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请填写邮箱和密码", siteId = SiteId.HANIME1)
        }
        val epoch = sessionStore.authEpoch(SiteId.HANIME1)
        val candidate = LinkedHashMap<String, String>()
        val challenge = seedBotManagementCookies(candidate)
        val loginUrl = "${HanimeSitePlugin.BASE_URL}/login"
        val getResp = executeIsolatedGet(loginUrl, candidate, challenge)
        val loginHtml = VideoSiteSupport.ensureSuccess(getResp, SiteId.HANIME1, checkChallenge = true)
        candidate.putAll(VideoSiteSupport.extractSetCookies(getResp))

        val token = RustParsers.request(429, { int(2); text(loginHtml) }) { text() }
        if (token.isNullOrBlank()) throw SiteException.ParseError("无法读取登录令牌，站点可能要求浏览器验证", siteId = SiteId.HANIME1)

        val postResp = executeSafe {
            http.postForm(
                url = loginUrl,
                fields = linkedMapOf("_token" to token, "email" to trimmedEmail, "password" to password),
                siteId = SiteId.HANIME1,
                headers = requestHeadersFor(candidate, challenge),
                followRedirects = false,
                sessionScope = RequestSessionScope.ISOLATED,
            )
        }
        if (postResp.code >= 400) throw VideoSiteSupport.toSiteException(postResp, SiteId.HANIME1)
        candidate.putAll(VideoSiteSupport.extractSetCookies(postResp))

        // Laravel convention on hanime1: an authenticated GET /login returns HTTP 404.
        val verifyResp = executeIsolatedGet(loginUrl, candidate, challenge)
        if (verifyResp.code != 404) {
            if (verifyResp.code == 403 || verifyResp.code == 429 || verifyResp.code >= 500) {
                throw VideoSiteSupport.toSiteException(verifyResp, SiteId.HANIME1)
            }
            throw SiteException.AuthRequired("邮箱或密码错误，或站点要求完成验证", siteId = SiteId.HANIME1)
        }
        candidate.putAll(VideoSiteSupport.extractSetCookies(verifyResp))
        requireHanimeSessionCookie(candidate)
        val userId = HanimeSitePlugin.extractUserId(verifyResp.bodyText()) ?: run {
            val home = executeIsolatedGet("${HanimeSitePlugin.BASE_URL}/", candidate, challenge)
            val body = VideoSiteSupport.ensureSuccess(home, SiteId.HANIME1, checkChallenge = true)
            candidate.putAll(VideoSiteSupport.extractSetCookies(home))
            HanimeSitePlugin.extractUserId(body)
                ?: throw SiteException.AuthRequired("未能确认登录账号，请使用网页登录", SiteId.HANIME1)
        }
        return persistAccountSession(candidate, userId, trimmedEmail, epoch)
    }

    override suspend fun logout() = sessionStore.clearSite(SiteId.HANIME1)

    override suspend fun importCookies(cookies: Map<String, String>): AuthState {
        requireHanimeSessionCookie(cookies)
        val epoch = sessionStore.authEpoch(SiteId.HANIME1)
        val storedChallenge = sessionStore.getChallengeSession(SiteId.HANIME1)?.takeIf { it.isValid() }
        val probeCookies = LinkedHashMap(cookies)
        if (probeCookies[ChallengeSession.COOKIE_NAME].isNullOrBlank() && storedChallenge != null) {
            probeCookies[ChallengeSession.COOKIE_NAME] = storedChallenge.clearanceCookie
        }
        val matchingChallenge = storedChallenge?.takeIf { probeCookies[ChallengeSession.COOKIE_NAME] == it.clearanceCookie }
        val verifyResp = executeIsolatedGet("${HanimeSitePlugin.BASE_URL}/", probeCookies, matchingChallenge, allowCookies = false)
        if (verifyResp.code == 403 || verifyResp.code == 429 || verifyResp.code >= 500) {
            throw VideoSiteSupport.toSiteException(verifyResp, SiteId.HANIME1)
        }
        if (verifyResp.code != 200) {
            throw SiteException.AuthRequired("Hanime1 会话验证失败（HTTP ${verifyResp.code}）", siteId = SiteId.HANIME1)
        }
        val body = verifyResp.bodyText()
        if (VideoSiteSupport.isChallengeResponse(verifyResp, body)) {
            throw SiteException.Forbidden(isChallenge = true, message = "Hanime1 验证被浏览器挑战拦截，请稍后重试", siteId = SiteId.HANIME1)
        }
        return verifyAndPersistImportedHtml(cookies, body, epoch)
    }

    override suspend fun importCookiesFromVerifiedPage(
        cookies: Map<String, String>,
        finalUrl: String,
        verifiedPageHtml: String,
    ): AuthState {
        requireHanimeSessionCookie(cookies)
        val parsed = UrlSanitizer.parseUriOrNull(finalUrl)
        if (parsed == null || !UrlSanitizer.isHttpsUrl(finalUrl) || !HanimeSitePlugin.DESCRIPTOR.matchesHost(parsed.host.orEmpty())) {
            throw SiteException.AuthRequired("未能验证 Hanime1 官方目标页面，请重新登录", siteId = SiteId.HANIME1)
        }
        if (VideoSiteSupport.isChallengeHtml(verifiedPageHtml)) {
            throw SiteException.Forbidden(isChallenge = true, message = "Hanime1 仍在等待浏览器安全验证，请完成验证后重试", siteId = SiteId.HANIME1)
        }
        return verifyAndPersistImportedHtml(cookies, verifiedPageHtml)
    }

    override suspend fun currentAuthState(): AuthState {
        val userId = sessionStore.getSecret(SiteId.HANIME1, HANIME_USER_ID_KEY)?.takeIf { it.isNotBlank() }
        val accountEmail = sessionStore.getSecret(SiteId.HANIME1, HANIME_ACCOUNT_EMAIL_KEY)?.takeIf { it.isNotBlank() }
        val knownAccount = userId != null || accountEmail != null
        val isAuthenticated = knownAccount && hasLocalSession(sessionStore)
        val resolvedUsername = if (isAuthenticated) {
            sessionStore.getUsername(SiteId.HANIME1)?.takeIf { it.isNotBlank() } ?: accountEmail ?: userId?.let { "UID $it" }
        } else null
        return AuthState(
            isAuthenticated = isAuthenticated, username = resolvedUsername, epoch = sessionStore.authEpoch(SiteId.HANIME1),
            sessionExpired = sessionStore.sessionExpired(SiteId.HANIME1) || (knownAccount && !isAuthenticated),
        )
    }

    private suspend fun verifyAndPersistImportedHtml(
        cookies: Map<String, String>, html: String, epoch: Long = sessionStore.authEpoch(SiteId.HANIME1),
    ): AuthState {
        val accountUserId = HanimeSitePlugin.extractUserId(html)
            ?: throw SiteException.AuthRequired("Hanime1 返回的是匿名首页（HTTP 200），该 Cookie 未登录任何账号，请重新登录", siteId = SiteId.HANIME1)
        val previousUserId = sessionStore.getSecret(SiteId.HANIME1, HANIME_USER_ID_KEY)
        val previousEmail = if (previousUserId == null || previousUserId == accountUserId) {
            sessionStore.getSecret(SiteId.HANIME1, HANIME_ACCOUNT_EMAIL_KEY)?.takeIf { it.isNotBlank() }
        } else null
        return persistAccountSession(cookies, accountUserId, previousEmail, epoch)
    }

    private suspend fun persistAccountSession(
        cookies: Map<String, String>, userId: String, email: String?, epoch: Long,
    ): AuthState {
        val result = SiteLoginResult(
            username = email ?: "UID $userId",
            cookies = cookies.filterKeys { !it.equals(ChallengeSession.COOKIE_NAME, ignoreCase = true) },
            secrets = buildMap {
                put(SESSION_MARKER_KEY, "1")
                put(HANIME_USER_ID_KEY, userId)
                if (email != null) put(HANIME_ACCOUNT_EMAIL_KEY, email)
            },
        )
        return sessionStore.completeLogin(SiteId.HANIME1, epoch, result)
    }

    private suspend fun executeIsolatedGet(
        url: String,
        cookies: Map<String, String>,
        challenge: ChallengeSession?,
        allowCookies: Boolean = true,
    ): SiteHttpResponse = executeSafe {
        http.execute(
            SiteHttpRequest(
                url = url,
                siteId = SiteId.HANIME1,
                kind = SiteRequestKind.PAGE,
                headers = requestHeadersFor(cookies, challenge),
                allowCookies = allowCookies,
                allowCache = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.ISOLATED,
            ),
        )
    }

    private suspend fun executeSafe(block: suspend () -> SiteHttpResponse): SiteHttpResponse = try {
        block()
    } catch (ce: CancellationException) {
        throw ce
    } catch (se: SiteException) {
        throw se
    } catch (io: IOException) {
        throw SiteException.Network("网络请求失败：${io.message.orEmpty()}", siteId = SiteId.HANIME1, cause = io)
    }

    private fun seedBotManagementCookies(target: MutableMap<String, String>): ChallengeSession? {
        val stored = sessionStore.getCookies(SiteId.HANIME1)
        BOT_MANAGEMENT_COOKIES.forEach { name -> stored[name]?.takeIf { it.isNotBlank() }?.let { target[name] = it } }
        val challenge = sessionStore.getChallengeSession(SiteId.HANIME1)?.takeIf { it.isValid() }
        if (challenge != null) target[ChallengeSession.COOKIE_NAME] = challenge.clearanceCookie
        return challenge
    }

    private fun requestHeadersFor(cookies: Map<String, String>, challenge: ChallengeSession?): Map<String, String> = buildMap {
        putAll(cookieRequestHeaders(cookies))
        if (challenge != null) {
            put("User-Agent", challenge.userAgent)
            challenge.secChUa?.takeIf { it.isNotBlank() }?.let { put("Sec-CH-UA", it) }
            challenge.secChUaMobile?.takeIf { it.isNotBlank() }?.let { put("Sec-CH-UA-Mobile", it) }
            challenge.secChUaPlatform?.takeIf { it.isNotBlank() }?.let { put("Sec-CH-UA-Platform", it) }
        }
    }

    private fun requireHanimeSessionCookie(cookies: Map<String, String>) {
        if (cookies.isEmpty() || !hasHanimeSessionCookie(cookies)) {
            throw SiteException.AuthRequired("未获取到有效的 Hanime1 会话 Cookie，请重新登录", siteId = SiteId.HANIME1)
        }
    }

    companion object {
        fun hasLocalSession(store: SiteSessionStore): Boolean =
            hasHanimeSessionCookie(store.getCookies(SiteId.HANIME1)) &&
                store.getSecret(SiteId.HANIME1, SESSION_MARKER_KEY) == "1"

        private fun hasHanimeSessionCookie(cookies: Map<String, String>): Boolean =
            SESSION_COOKIE_NAMES.any { name -> cookies[name]?.isNotBlank() == true }

        const val SESSION_MARKER_KEY = "hanime_session_ok"
        const val HANIME_USER_ID_KEY = "hanime_user_id"
        private const val HANIME_ACCOUNT_EMAIL_KEY = "hanime_account_email"
        private val SESSION_COOKIE_NAMES = setOf("hanime1_session", "PHPSESSID", "laravel_session")
        private val BOT_MANAGEMENT_COOKIES = setOf(ChallengeSession.COOKIE_NAME, "__cf_bm", "_cfuvid")
    }
}
