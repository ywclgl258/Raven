package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** App API transport, lazy configuration refresh and account session handling. */
internal class CopyAppApiStrategy(
    private val httpClient: HttpClientAdapter,
    private val sessionStore: SiteSessionStore?,
    private val json: Json,
    private val clockMs: () -> Long,
    private val displayName: String,
    private val transport: CopyApiTransport,
) : AuthProvider {
    private val cooldown = Copy210CooldownState(httpClient, clockMs)
    val hostRouter = cooldown.router

    private val configMutex = Mutex()

    @Volatile
    private var dynamicCopyHosts: List<String> = emptyList()

    @Volatile
    private var appVersion: String = CopyHotApiSupport.DEFAULT_COPY_APP_VERSION

    @Volatile
    private var lastConfigRefreshAtMs: Long = 0L

    override val mode: AuthMode = AuthMode.JwtBearer
    override val requiresAuthGate: Boolean = false

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val cleanUser = username.trim()
        if (cleanUser.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请输入拷贝漫画账号与密码", siteId = SiteId.MANGACOPY)
        }
        val store = sessionStore
            ?: throw SiteException.Unsupported("当前环境不支持保存拷贝漫画登录态", siteId = SiteId.MANGACOPY)

        val salt = SecureRandom().nextInt(9999)
        val encodedPassword = CopyHotApiSupport.encodeLoginPassword(password, salt)
        val (device, pseudo) = CopyHotApiSupport.stableDeviceIdentity(sessionStore, SiteId.MANGACOPY)
        // Credentials MUST only ever leave the device towards a pinned CopyManga API host.
        // Hosts discovered at runtime via `/system/network2` are transport-only: they are never
        // trusted with the account password or the issued token.
        val headers = CopyHotApiSupport.buildCopyAppHeaders(
            version = appVersion,
            device = device,
            pseudoId = pseudo,
            epochMillis = clockMs(),
        )
        val credentialHosts = CopyHotApiSupport.COPY_API_HOSTS
        var response: SiteHttpResponse? = null
        var lastFailure: SiteException? = null
        for (host in credentialHosts) {
            val attempt = try {
                httpClient.postForm(
                    url = "https://$host/api/v3/login",
                    fields = mapOf(
                        "username" to cleanUser,
                        "password" to encodedPassword,
                        "salt" to salt.toString(),
                    ),
                    siteId = SiteId.MANGACOPY,
                    headers = headers,
                    followRedirects = false,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                lastFailure = se
                if (se is SiteException.Network || se is SiteException.TlsError || se is SiteException.RateLimited) {
                    continue
                }
                throw se
            } catch (e: Exception) {
                lastFailure = SiteException.Network(
                    message = "拷贝漫画登录请求失败：${e.message ?: "未知错误"}",
                    siteId = SiteId.MANGACOPY,
                    cause = e,
                )
                continue
            }
            response = attempt
            break
        }
        val finalResponse = response ?: throw (lastFailure ?: SiteException.Network("拷贝漫画登录请求失败", siteId = SiteId.MANGACOPY))
        finalResponse.throwIfNotSuccessful(SiteId.MANGACOPY, displayName)
        val root = runCatching { json.parseToJsonElement(finalResponse.bodyText()).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("拷贝漫画登录响应格式异常", siteId = SiteId.MANGACOPY)
        val code = root.safeInt("code") ?: 200
        val msg = root.safeString("message")
        CopyHotApiSupport.parseApiErrorOrNull(code, msg, SiteId.MANGACOPY)?.let { throw it }

        val results = root.safeObject("results")
            ?: throw SiteException.ParseError("拷贝漫画登录结果为空", siteId = SiteId.MANGACOPY)
        val token = results.safeString("token").takeIf { it.isNotBlank() }
            ?: throw SiteException.AuthRequired("拷贝漫画未返回有效登录令牌", siteId = SiteId.MANGACOPY)
        val resolvedName = results.safeString("nickname")
            .ifBlank { results.safeString("username") }
            .ifBlank { cleanUser }
        store.saveBearerToken(SiteId.MANGACOPY, token, resolvedName)
        return AuthState(
            isAuthenticated = true,
            username = resolvedName,
            epoch = store.authEpoch(SiteId.MANGACOPY),
        )
    }

    override suspend fun logout() {
        val token = sessionStore?.getBearerToken(SiteId.MANGACOPY)
        if (!token.isNullOrBlank()) {
            for (host in CopyHotApiSupport.COPY_API_HOSTS) {
                val sent = runCatching {
                    httpClient.postForm(
                        url = "https://$host/api/v3/logout",
                        fields = emptyMap(),
                        siteId = SiteId.MANGACOPY,
                        headers = buildCopyHeaders(token),
                        followRedirects = false,
                    )
                }.onFailure { if (it is CancellationException) throw it }.isSuccess
                if (sent) break
            }
        }
        sessionStore?.clearSite(SiteId.MANGACOPY)
    }

    override suspend fun currentAuthState(): AuthState {
        val store = sessionStore ?: return AuthState(isAuthenticated = false)
        val token = store.getBearerToken(SiteId.MANGACOPY)
        return AuthState(
            isAuthenticated = !token.isNullOrBlank(),
            username = store.getUsername(SiteId.MANGACOPY),
            epoch = store.authEpoch(SiteId.MANGACOPY),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> {
        val expectedEpoch = request.authEpoch
        if (expectedEpoch != null && sessionStore != null && expectedEpoch != sessionStore.authEpoch(SiteId.MANGACOPY)) {
            throw SiteException.Cancelled("拷贝漫画会话已切换", siteId = SiteId.MANGACOPY)
        }
        // Token confinement: only the pinned, statically known CopyManga API hosts may ever see
        // the bearer token. Runtime-discovered hosts (network2), HotManga fallback hosts, image
        // CDNs and the web mirrors all stay credential-free.
        if (!isCredentialHost(host)) return emptyMap()
        val token = sessionStore?.getBearerToken(SiteId.MANGACOPY)?.takeIf { it.isNotBlank() }
            ?: return emptyMap()
        return mapOf("Authorization" to "Token $token")
    }

    suspend fun request(
        path: String,
        query: List<Pair<String, String>>,
        allowDynamicRefresh: Boolean,
    ): JsonObject {
        val (routeKey, ordered) = cooldown.attempts(
            dynamicCopyHosts,
            includeRemoteCandidates = sessionStore?.getBearerToken(SiteId.MANGACOPY).isNullOrBlank(),
        )
        val token = sessionStore?.getBearerToken(SiteId.MANGACOPY)?.takeIf { it.isNotBlank() }
        var lastError: Throwable? = null

        for (host in ordered) {
            // Token confinement: only pinned official API hosts receive `Authorization: Token …`.
            // Runtime-discovered hosts still get the app signature headers (they need those), but
            // never the account credential.
            val headers = buildCopyHeaders(token.takeIf { isCredentialHost(host) })
            // `buildCopyHeaders` may persist the stable device identity on first use; capture the
            // epoch after that write so it cannot look like an account switch.
            val requestEpoch = if (token != null) sessionStore?.authEpoch(SiteId.MANGACOPY) else null
            try {
                val results = transport.request(
                    host = host,
                    path = path,
                    query = query,
                    headers = headers,
                    authEpoch = requestEpoch,
                )
                hostRouter.reportHostSuccess(host, routeKey)
                if (allowDynamicRefresh) {
                    maybeRefreshDynamicConfig(host, headers, requestEpoch)
                }
                return results
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (error is SiteException.Cancelled) throw error
                lastError = cooldown.recordFailure(host, routeKey, lastError, error)
            }
        }
        throw lastError ?: SiteException.Network("拷贝漫画接口节点均不可用", siteId = SiteId.MANGACOPY)
    }

    private suspend fun maybeRefreshDynamicConfig(
        activeHost: String,
        headers: Map<String, String>,
        authEpoch: Long? = null,
    ) {
        val now = clockMs()
        if (now - lastConfigRefreshAtMs < CONFIG_REFRESH_COOLDOWN_MS) return
        if (!configMutex.tryLock()) return
        try {
            if (clockMs() - lastConfigRefreshAtMs < CONFIG_REFRESH_COOLDOWN_MS) return
            lastConfigRefreshAtMs = clockMs()

            runCatching {
                val netResp = httpClient.execute(
                    SiteHttpRequest(
                        url = "https://$activeHost/api/v3/system/network2?platform=3",
                        siteId = SiteId.MANGACOPY,
                        kind = SiteRequestKind.API,
                        headers = headers,
                        allowCache = authEpoch == null,
                        authEpoch = authEpoch,
                        timeoutMs = CONFIG_PROBE_TIMEOUT_MS,
                    ),
                )
                if (netResp.isSuccessful) {
                    val root = json.parseToJsonElement(netResp.bodyText()).jsonObject
                    if ((root.safeInt("code") ?: 200) == 200) {
                        val apiRoutes = root.safeObject("results")?.safeArray("api").orEmpty()
                        val discovered = buildList {
                            apiRoutes.forEach { routeGroup ->
                                (routeGroup as? JsonArray).orEmpty().forEach { entry ->
                                    val host = entry.safePrimitiveContent()?.trim()?.lowercase().orEmpty()
                                    if (isValidDiscoveredHost(host) && host !in this) {
                                        add(host)
                                    }
                                }
                            }
                        }
                        if (discovered.isNotEmpty()) {
                            dynamicCopyHosts = discovered
                        }
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }

            runCatching {
                val verResp = httpClient.execute(
                    SiteHttpRequest(
                        url = "https://$activeHost/api/v3/system/appVersion/last?platform=3",
                        siteId = SiteId.MANGACOPY,
                        kind = SiteRequestKind.API,
                        headers = headers,
                        allowCache = authEpoch == null,
                        authEpoch = authEpoch,
                        timeoutMs = CONFIG_PROBE_TIMEOUT_MS,
                    ),
                )
                if (verResp.isSuccessful) {
                    val root = json.parseToJsonElement(verResp.bodyText()).jsonObject
                    if ((root.safeInt("code") ?: 200) == 200) {
                        val results = root.safeObject("results")
                        val candidate = results?.safeObject("android")?.safeString("version")
                            ?.takeIf { it.isNotBlank() }
                            ?: results?.safeString("version")?.takeIf { it.isNotBlank() }
                        if (candidate != null) {
                            appVersion = candidate
                        }
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
        } finally {
            configMutex.unlock()
        }
    }

    private fun buildCopyHeaders(token: String?): Map<String, String> {
        val (device, pseudo) = CopyHotApiSupport.stableDeviceIdentity(sessionStore, SiteId.MANGACOPY)
        return CopyHotApiSupport.buildCopyAppHeaders(
            version = appVersion,
            device = device,
            pseudoId = pseudo,
            token = token,
            epochMillis = clockMs(),
        )
    }

    private fun isValidDiscoveredHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (!DISCOVERED_HOSTNAME_REGEX.matches(host)) return false
        if (IPV4_HOST_REGEX.matches(host)) return false
        return true
    }

    private fun isCredentialHost(host: String): Boolean {
        val normalized = host.trim().lowercase()
        return CopyHotApiSupport.COPY_API_HOSTS.any { it.equals(normalized, ignoreCase = true) }
    }

    private companion object {
        private val DISCOVERED_HOSTNAME_REGEX =
            Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val IPV4_HOST_REGEX = Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$")
        private const val CONFIG_REFRESH_COOLDOWN_MS = 10 * 60 * 1_000L
        private const val CONFIG_PROBE_TIMEOUT_MS = 4_000L
    }
}
