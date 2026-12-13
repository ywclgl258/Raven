package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteSessionStore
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
    override val credentialEndpoints get() = setOf("$API_BASE/auth/login")
    override val mode: AuthMode = AuthMode.JwtBearer

    fun epoch(): Long = store.authEpoch(SiteId.IWARA)

    fun hasToken(): Boolean = !store.getBearerToken(SiteId.IWARA).isNullOrBlank()

    fun ensureEpoch(expected: Long) {
        if (expected != epoch()) {
            throw SiteException.Cancelled("Iwara 会话已切换", siteId = SiteId.IWARA)
        }
    }

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val trimmed = username.trim()
        if (trimmed.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请填写用户名和密码", siteId = SiteId.IWARA)
        }
        val expectedEpoch = epoch()
        val payload = buildJsonObject {
            put("user", trimmed)
            put("password", password)
        }.toString()
        val response = http.postJson(
            url = "$API_BASE/auth/login",
            jsonBody = payload,
            siteId = SiteId.IWARA,
            headers = originHeaders,
            followRedirects = false,
        )
        if (response.code == 401) {
            throw SiteException.AuthRequired("用户名或密码不正确", siteId = SiteId.IWARA)
        }
        val body = VideoSiteSupport.ensureSuccess(response, SiteId.IWARA, checkChallenge = false)
        val root = try {
            IwaraPayloadParser.parseJson(body).jsonObject
        } catch (e: Exception) {
            throw SiteException.ParseError("站点返回了无效的 JSON 对象", siteId = SiteId.IWARA, cause = e)
        }
        val token = root.str("token").takeIf { it.isNotBlank() }
            ?: throw SiteException.ParseError("登录响应缺少令牌，请稍后重试或更新应用", siteId = SiteId.IWARA)
        ensureEpoch(expectedEpoch)
        store.saveBearerToken(SiteId.IWARA, token, trimmed)
        return AuthState(isAuthenticated = true, username = trimmed, epoch = epoch())
    }

    override suspend fun logout() {
        store.clearSite(SiteId.IWARA)
    }

    override suspend fun currentAuthState(): AuthState {
        val hasToken = hasToken()
        return AuthState(
            isAuthenticated = hasToken,
            username = if (hasToken) store.getUsername(SiteId.IWARA) else null,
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
