package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.completeLogin
import com.raven.app.core.sitespi.rejectSession
import com.raven.app.sites.video.IwaraPayloadParser.str
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_HOSTS
import com.raven.app.sites.video.IwaraSitePlugin.Companion.BASE_URL
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DESCRIPTOR
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal class IwaraSession(
    private val http: HttpClientAdapter,
    private val store: SiteSessionStore,
) : AuthProvider {
    override val credentialEndpoints get() = setOf("$API_BASE/user/login")
    override val mode: AuthMode = AuthMode.JwtBearer

    fun reject(expected: Long): Nothing = store.rejectSession(SiteId.IWARA, expected)

    fun epoch(): Long = store.authEpoch(SiteId.IWARA)

    fun hasToken(): Boolean = !store.getBearerToken(SiteId.IWARA).isNullOrBlank()

    fun ensureEpoch(expected: Long) {
        if (expected != epoch()) {
            throw SiteException.Cancelled("Iwara 会话已切换", siteId = SiteId.IWARA)
        }
    }

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val expectedEpoch = epoch()
        val candidate = credentialCandidate(username, password)
        ensureEpoch(expectedEpoch)
        return store.completeLogin(SiteId.IWARA, expectedEpoch, exchangeCredential(candidate))
    }

    override suspend fun credentialCandidate(username: String, password: String): SiteLoginResult {
        val trimmed = username.trim()
        if (trimmed.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请填写用户名和密码", siteId = SiteId.IWARA)
        }
        val payload = buildJsonObject {
            put("email", trimmed)
            put("password", password)
        }.toString()
        val response = http.postJson(
            url = "$API_BASE/user/login",
            jsonBody = payload,
            siteId = SiteId.IWARA,
            headers = originHeaders,
            sessionScope = RequestSessionScope.ISOLATED,
            followRedirects = false,
        )
        return SiteLoginResult(trimmed, readToken(response, "$API_BASE/user/login", "token"))
    }

    override suspend fun exchangeCredential(candidate: SiteLoginResult): SiteLoginResult {
        val refresh = candidate.bearerToken?.takeIf { it.isNotBlank() }
            ?: throw SiteException.ParseError("登录响应缺少令牌", SiteId.IWARA)
        val url = "$API_BASE/user/token"
        val response = http.execute(SiteHttpRequest(
            url, siteId = SiteId.IWARA, method = SiteHttpMethod.POST, kind = SiteRequestKind.API,
            headers = originHeaders + ("Authorization" to "Bearer $refresh"),
            allowCookies = false, followRedirects = false, allowCache = false, allowRetry = false,
            sessionScope = RequestSessionScope.ISOLATED,
        ))
        return SiteLoginResult(candidate.username, readToken(response, url, "accessToken"))
    }

    private fun readToken(response: SiteHttpResponse, url: String, key: String): String {
        if (response.fromCache || response.finalUrl != url) throw SiteException.ParseError("登录响应来源异常", SiteId.IWARA)
        if (response.code == 401) throw SiteException.AuthRequired("登录未通过，请重新登录", SiteId.IWARA)
        val body = VideoSiteSupport.ensureSuccess(response, SiteId.IWARA, checkChallenge = false)
        val token = try {
            IwaraPayloadParser.parseJson(body).jsonObject.str(key)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("登录响应格式异常", SiteId.IWARA, error)
        }
        if (token.isEmpty() || token.any { it.code !in 33..126 }) throw SiteException.ParseError("登录响应缺少有效令牌", SiteId.IWARA)
        return token
    }

    override suspend fun logout() {
        store.clearSite(SiteId.IWARA)
    }

    override suspend fun currentAuthState(): AuthState {
        val hasToken = hasToken()
        return AuthState(
            isAuthenticated = hasToken,
            username = if (hasToken) store.getUsername(SiteId.IWARA) else null,
            sessionExpired = store.sessionExpired(SiteId.IWARA),
            epoch = epoch(),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> {
        val normalizedHost = host.trim().lowercase()
        // The shared interceptor maps typed cancellation through IOException to the adapter.
        request.authEpoch?.let(::ensureEpoch)
        val headers = LinkedHashMap<String, String>()
        if (DESCRIPTOR.matchesMediaHost(normalizedHost)) {
            headers.putAll(originHeaders)
        }
        if (normalizedHost in API_HOSTS) {
            store.getBearerToken(SiteId.IWARA)?.takeIf { it.isNotBlank() }?.let { token ->
                headers["Authorization"] = "Bearer $token"
            }
        }
        return headers
    }

    private companion object {
        val originHeaders = mapOf("Origin" to BASE_URL, "x-site" to "www.iwara.tv")
    }
}
