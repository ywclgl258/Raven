package com.raven.app.sites.audio

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.Locale
import java.util.UUID
import com.raven.app.core.sitespi.stringOrNull
import com.raven.app.core.sitespi.safeObject

/**
 * Optional JWT authentication and recommender UUID provider for ASMR Online (`api.asmr-200.com`).
 *
 * - Unauthenticated browsing (`popular`, `recommend-for-user`, `works`, `search`, playback) works
 *   out of the box using an in-memory per-session anonymous `recommenderUuid`, without polluting
 *   `SiteSessionStore` or disabling shared HTTP caching.
 * - Signing in via `POST /api/auth/me` persists the Bearer JWT and account `recommenderUuid`
 *   (excluding the shared `guest` account, matching official web client behavior) inside the
 *   encrypted [SiteSessionStore], and isolates `Authorization` strictly to `apiHosts`.
 */
internal class Asmr100AuthProvider(
    private val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val rateLimitBackoffMs: Long = 1_000L,
    private val recommenderUuidProvider: () -> String = { UUID.randomUUID().toString() },
) : AuthProvider {

    private val uuidLock = Any()

    @Volatile
    private var anonymousRecommenderUuid: String? = null

    override val credentialEndpoints get() = Asmr100QueryBuilder.API_BASE_CANDIDATES.map { "$it$AUTH_LOGIN_PATH" }.toSet()
    override val mode: AuthMode = AuthMode.JwtBearer
    override val requiresAuthGate: Boolean = false

    fun hasBearerToken(): Boolean =
        !sessionStore.getBearerToken(Asmr100QueryBuilder.SITE_ID).isNullOrBlank()

    /**
     * Returns the account's persisted `recommenderUuid` when signed in, or a stable per-session
     * anonymous UUIDv4 when browsing without an account.
     */
    fun resolveRecommenderUuid(): String {
        sessionStore.getSecret(Asmr100QueryBuilder.SITE_ID, SECRET_RECOMMENDER_UUID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        anonymousRecommenderUuid?.let { return it }
        synchronized(uuidLock) {
            anonymousRecommenderUuid?.let { return it }
            val generated = recommenderUuidProvider().trim().ifEmpty { UUID.randomUUID().toString() }
            anonymousRecommenderUuid = generated
            return generated
        }
    }

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val trimmed = username.trim()
        if (trimmed.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请填写用户名和密码", siteId = Asmr100QueryBuilder.SITE_ID)
        }
        val expectedEpoch = sessionStore.authEpoch(Asmr100QueryBuilder.SITE_ID)
        val payload = buildJsonObject {
            put("name", trimmed)
            put("password", password)
        }.toString()

        var lastError: SiteException? = null
        for (host in Asmr100QueryBuilder.API_BASE_CANDIDATES) {
            try {
                val response = http.execute(
                    SiteHttpRequest(
                        url = "$host$AUTH_LOGIN_PATH",
                        siteId = Asmr100QueryBuilder.SITE_ID,
                        method = SiteHttpMethod.POST,
                        kind = SiteRequestKind.API,
                        headers = mapOf("Content-Type" to "application/json"),
                        body = payload.encodeToByteArray(),
                        allowCache = false,
                        allowRetry = false,
                        followRedirects = false,
                        sessionScope = RequestSessionScope.ISOLATED,
                    ),
                )
                if (response.code == 401) {
                    throw SiteException.AuthRequired("用户名或密码不正确", siteId = Asmr100QueryBuilder.SITE_ID)
                }
                if (!response.isSuccessful) {
                    lastError = when (response.code) {
                        429 -> SiteException.RateLimited(
                            retryAfterSeconds = response.retryAfterSeconds,
                            message = "登录请求过于频繁，请稍后重试 (HTTP 429)",
                            siteId = Asmr100QueryBuilder.SITE_ID,
                        )
                        403 -> SiteException.Forbidden(
                            isChallenge = false,
                            message = "登录被拒绝 (HTTP 403)",
                            siteId = Asmr100QueryBuilder.SITE_ID,
                        )
                        else -> SiteException.Network(
                            "登录请求失败：HTTP ${response.code}",
                            siteId = Asmr100QueryBuilder.SITE_ID,
                        )
                    }
                    if (response.code == 429 && rateLimitBackoffMs > 0L) {
                        val delayMs = response.retryAfterSeconds?.takeIf { it > 0L }?.times(1_000L)
                            ?: rateLimitBackoffMs
                        delay(delayMs.coerceAtMost(MAX_RETRY_DELAY_MS))
                    }
                    continue
                }
                val text = response.bodyText()
                if (!Asmr100Parsers.looksLikeJson(text)) {
                    lastError = SiteException.ParseError(
                        "登录节点 $host 返回了非 JSON 内容",
                        siteId = Asmr100QueryBuilder.SITE_ID,
                    )
                    continue
                }
                val root = parseAuthObject(text)
                val token = root.stringOrNull("token")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw SiteException.ParseError(
                        "登录响应缺少令牌，请稍后重试",
                        siteId = Asmr100QueryBuilder.SITE_ID,
                    )
                val userObj = root.safeObject("user")
                val resolvedName = userObj?.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: trimmed
                val accountRecommenderUuid = userObj?.stringOrNull("recommenderUuid")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && !resolvedName.equals(GUEST_USERNAME, ignoreCase = true) }

                if (sessionStore.authEpoch(Asmr100QueryBuilder.SITE_ID) != expectedEpoch) {
                    throw SiteException.Cancelled("ASMR Online 会话已切换", siteId = Asmr100QueryBuilder.SITE_ID)
                }
                sessionStore.saveBearerToken(Asmr100QueryBuilder.SITE_ID, token, resolvedName)
                sessionStore.saveSecret(
                    Asmr100QueryBuilder.SITE_ID,
                    SECRET_RECOMMENDER_UUID,
                    accountRecommenderUuid,
                )
                return AuthState(
                    isAuthenticated = true,
                    username = resolvedName,
                    epoch = sessionStore.authEpoch(Asmr100QueryBuilder.SITE_ID),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                if (se is SiteException.AuthRequired || se is SiteException.Cancelled) throw se
                lastError = se
            } catch (io: IOException) {
                lastError = SiteException.Network(
                    "登录请求失败：${io.message.orEmpty()}",
                    siteId = Asmr100QueryBuilder.SITE_ID,
                    cause = io,
                )
            }
        }
        throw lastError ?: SiteException.Network("ASMR Online 登录节点不可用", siteId = Asmr100QueryBuilder.SITE_ID)
    }

    override suspend fun logout() {
        sessionStore.clearSite(Asmr100QueryBuilder.SITE_ID)
        synchronized(uuidLock) {
            anonymousRecommenderUuid = null
        }
    }

    override suspend fun currentAuthState(): AuthState {
        val hasToken = hasBearerToken()
        return AuthState(
            isAuthenticated = hasToken,
            username = if (hasToken) sessionStore.getUsername(Asmr100QueryBuilder.SITE_ID) else null,
            epoch = sessionStore.authEpoch(Asmr100QueryBuilder.SITE_ID),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> {
        if (request.sessionScope == RequestSessionScope.ISOLATED) return emptyMap()
        val normalizedHost = host.trim().lowercase(Locale.ROOT)
        if (request.authEpoch != null && request.authEpoch != sessionStore.authEpoch(Asmr100QueryBuilder.SITE_ID)) {
            throw SiteException.Cancelled("ASMR Online 会话已切换", siteId = Asmr100QueryBuilder.SITE_ID)
        }
        // Strict credential isolation: Bearer JWT is ONLY sent to API hosts, and never on login POST.
        if (normalizedHost !in API_HOSTS) return emptyMap()
        if (request.method == SiteHttpMethod.POST && request.url.substringBefore('?').endsWith(AUTH_LOGIN_PATH)) {
            return emptyMap()
        }
        val token = sessionStore.getBearerToken(Asmr100QueryBuilder.SITE_ID)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return emptyMap()
        return mapOf("Authorization" to "Bearer $token")
    }

    private fun parseAuthObject(text: String): JsonObject =
        try {
            Json.parseToJsonElement(text).jsonObject
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("登录响应不是合法 JSON", siteId = Asmr100QueryBuilder.SITE_ID, cause = error)
        }

    companion object {
        const val AUTH_LOGIN_PATH: String = "/api/auth/me"
        const val SECRET_RECOMMENDER_UUID: String = "recommender_uuid"
        private const val GUEST_USERNAME: String = "guest"
        private const val MAX_RETRY_DELAY_MS: Long = 10_000L
        private val API_HOSTS: Set<String> = Asmr100QueryBuilder.DESCRIPTOR.networkProfile.apiHosts
            .mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    }
}
