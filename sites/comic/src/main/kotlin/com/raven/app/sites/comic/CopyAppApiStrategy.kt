package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.CopyAppConfiguration
import com.raven.app.core.sitespi.CopyAppHostSelector
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.WorkReplySource
import com.raven.app.core.sitespi.completeLogin
import com.raven.app.core.sitespi.copyCommentInteractions
import com.raven.app.core.sitespi.copyShelfWriter
import com.raven.app.core.sitespi.readCopyAccountList
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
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
    private val cooldown = CopyAppHostSelector(httpClient, clockMs)
    val hostRouter = cooldown.router

    private val config = CopyAppConfiguration(SiteId.MANGACOPY, httpClient, json, clockMs)

    fun interactions(replies: WorkReplySource) = copyCommentInteractions(
        SiteId.MANGACOPY, httpClient, sessionStore, MangacopySitePlugin.BASE_URL,
        hosts = { cooldown.attempts(emptyList(), includeRemoteCandidates = false).hosts },
        headers = ::buildCopyHeaders, replies = replies,
    )

    override val credentialEndpoints
        get() = (
            CopyHotApiSupport.COPY_API_HOSTS.map { "https://$it/api/v3/login" } +
                CopyAppProtocol.COPY_WEB_LOGIN_HOSTS.map { "https://$it/api/kb/web/login" }
            ).toSet()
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
            version = config.appVersion,
            device = device,
            pseudoId = pseudo,
            epochMillis = clockMs(),
        )
        val epoch = store.authEpoch(SiteId.MANGACOPY)
        val loginResult = try {
            val finalResponse = CopyAppProtocol.postAcrossHosts(
                httpClient = httpClient,
                hosts = CopyHotApiSupport.COPY_API_HOSTS,
                path = "/api/v3/login",
                fields = mapOf(
                    "username" to cleanUser,
                    "password" to encodedPassword,
                    "salt" to salt.toString(),
                ),
                siteId = SiteId.MANGACOPY,
                displayName = "拷贝漫画",
                headers = headers,
                pinnedHosts = CopyHotApiSupport.COPY_API_HOSTS,
            )
            finalResponse.throwIfNotSuccessful(SiteId.MANGACOPY, displayName)
            val root = runCatching { json.parseToJsonElement(finalResponse.bodyText()).jsonObject }.getOrNull()
                ?: throw SiteException.ParseError("拷贝漫画登录响应格式异常", siteId = SiteId.MANGACOPY)
            val code = root.safeInt("code") ?: 200
            val msg = root.safeString("message")
            if (code != 200) {
                throw CopyAppProtocol.formatCopyLoginError(code, msg, SiteId.MANGACOPY, "拷贝漫画")
            }
            val results = root.safeObject("results")
                ?: throw SiteException.ParseError("拷贝漫画登录结果为空", siteId = SiteId.MANGACOPY)
            val token = results.safeString("token").takeIf { it.isNotBlank() }
                ?: throw SiteException.AuthRequired("拷贝漫画未返回有效登录令牌", siteId = SiteId.MANGACOPY)
            val resolvedName = results.safeString("nickname")
                .ifBlank { results.safeString("username") }
                .ifBlank { cleanUser }
            CopyAppProtocol.loginResult(resolvedName, token, headers)
        } catch (ce: CancellationException) {
            throw ce
        } catch (primaryError: Exception) {
            if (!CopyAppProtocol.shouldFallbackToWebLogin(primaryError)) throw primaryError
            val (webName, webToken) = try {
                CopyAppProtocol.postCopyWebLogin(
                    httpClient = httpClient,
                    username = cleanUser,
                    password = password,
                    siteId = SiteId.MANGACOPY,
                    displayName = "拷贝漫画",
                    json = json,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (fallbackError: Exception) {
                throw if (CopyAppProtocol.isIpBlockedMessage(fallbackError.message)) fallbackError else primaryError
            }
            CopyAppProtocol.loginResult(webName, webToken, headers)
        }
        return store.completeLogin(SiteId.MANGACOPY, epoch, loginResult)
    }

    override suspend fun logout() {
        CopyAppProtocol.logoutCopyAccount(httpClient, SiteId.MANGACOPY, sessionStore, headers = ::buildCopyHeaders)
    }

    override suspend fun currentAuthState(): AuthState {
        val store = sessionStore ?: return AuthState(isAuthenticated = false)
        val token = store.getBearerToken(SiteId.MANGACOPY)
        return AuthState(
            isAuthenticated = !token.isNullOrBlank(),
            username = store.getUsername(SiteId.MANGACOPY),
            sessionExpired = store.sessionExpired(SiteId.MANGACOPY),
            epoch = store.authEpoch(SiteId.MANGACOPY),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> =
        CopyHotApiSupport.accountHeaders(
            sessionStore, SiteId.MANGACOPY, request.authEpoch,
            isPinnedHost = isCredentialHost(host), switchedMessage = "拷贝漫画会话已切换",
        )

    suspend fun request(
        path: String,
        query: List<Pair<String, String>>,
        allowDynamicRefresh: Boolean,
    ): JsonObject = requestDecoded(path, query, allowDynamicRefresh, decode = CopyResponse::results)

    suspend fun <T> requestDecoded(
        path: String,
        query: List<Pair<String, String>>,
        allowDynamicRefresh: Boolean,
        maxAttempts: Int = Int.MAX_VALUE,
        decode: (CopyResponse) -> T,
    ): T {
        val token = sessionStore?.getBearerToken(SiteId.MANGACOPY)?.takeIf { it.isNotBlank() }
        val (routeKey, ordered) = cooldown.attempts(
            config.dynamicHosts,
            includeRemoteCandidates = token == null,
        )
        val hosts = if (maxAttempts >= ordered.size) ordered else ordered.take(maxAttempts)
        return CopyAppProtocol.requestAcrossHosts(
            selector = cooldown,
            routeKey = routeKey,
            hosts = hosts,
            siteId = SiteId.MANGACOPY,
            unavailableMessage = "拷贝漫画接口节点均不可用",
        ) { host ->
            // Token confinement: only pinned official API hosts receive `Authorization: Token …`.
            // Runtime-discovered hosts still get the app signature headers (they need those), but
            // never the account credential.
            val headers = buildCopyHeaders(token.takeIf { isCredentialHost(host) })
            CopyAppProtocol.assertPinnedCredentialHost(host, headers, CopyHotApiSupport.COPY_API_HOSTS)
            // `buildCopyHeaders` may persist the stable device identity on first use; capture the
            // epoch after that write so it cannot look like an account switch.
            val requestEpoch = if (token != null) sessionStore.authEpoch(SiteId.MANGACOPY) else null
            val results = transport.request(
                host = host,
                path = path,
                query = query,
                headers = headers,
                authEpoch = requestEpoch,
                decode = decode,
            )
            if (allowDynamicRefresh) {
                config.maybeRefresh(host, headers, requestEpoch)
            }
            results
        }
    }

    val accountWriter = copyShelfWriter(
        SiteId.MANGACOPY, sessionStore, httpClient, CopyHotApiSupport.COPY_API_HOSTS.first(),
        MangacopySitePlugin.BASE_URL + "/comic", ::buildCopyHeaders,
    )

    suspend fun accountPage(section: SiteSectionSpec, request: FeedRequest): FeedPage =
        readCopyAccountList(sessionStore, httpClient, CopyHotApiSupport.COPY_API_HOSTS, section, request, "comics", ::buildCopyHeaders) {
            CopyHotApiSupport.parseComicSummary(it, SiteId.MANGACOPY, MangacopySitePlugin.BASE_URL)
        }

    private fun buildCopyHeaders(token: String?): Map<String, String> {
        val (device, pseudo) = CopyHotApiSupport.stableDeviceIdentity(sessionStore, SiteId.MANGACOPY)
        return CopyHotApiSupport.buildCopyAppHeaders(
            version = config.appVersion,
            device = device,
            pseudoId = pseudo,
            token = token,
            epochMillis = clockMs(),
        )
    }

    private fun isCredentialHost(host: String): Boolean =
        CopyHotApiSupport.isPinnedApiHost(host, CopyHotApiSupport.COPY_API_HOSTS)
}
