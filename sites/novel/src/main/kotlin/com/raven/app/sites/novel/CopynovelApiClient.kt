package com.raven.app.sites.novel

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.CopyAppHostSelector
import com.raven.app.core.sitespi.CopyAppConfiguration
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.WorkReplySource
import com.raven.app.core.sitespi.completeLogin
import com.raven.app.core.sitespi.copyCommentInteractions
import com.raven.app.core.sitespi.copyShelfWriter
import com.raven.app.core.sitespi.readCopyAccountList
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.throwIfNotSuccessful
import com.raven.app.core.sitespi.toSiteException
import java.net.URI
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** CopyManga light novel API transport, credential isolation, CDN fetcher, and auth provider. */
internal class CopynovelApiClient(
    private val httpClient: HttpClientAdapter,
    private val sessionStore: SiteSessionStore?,
    private val json: Json,
    private val clockMs: () -> Long,
) : AuthProvider {

    private val hostSelector = CopyAppHostSelector(httpClient, clockMs, probePath = "/api/v3/books")
    private val dynamicConfig = CopyAppConfiguration(SiteId.COPYNOVEL, httpClient, json, clockMs)
    private val random = SecureRandom()

    val hostRouter: HostRouter = hostSelector.router
    fun interactions(replies: WorkReplySource) = copyCommentInteractions(
        SiteId.COPYNOVEL, httpClient, sessionStore, CopynovelDescriptor.BASE_URL,
        hosts = { hostSelector.attempts(emptyList(), includeRemoteCandidates = false).hosts },
        headers = ::buildCopyHeaders, replies = replies,
    )

    override val credentialEndpoints
        get() = (
            CopyAppProtocol.COPY_API_HOSTS.map { "https://$it/api/v3/login" } +
                CopyAppProtocol.COPY_WEB_LOGIN_HOSTS.map { "https://$it/api/kb/web/login" }
            ).toSet()
    override val mode: AuthMode = AuthMode.JwtBearer
    override val requiresAuthGate: Boolean = false

    override suspend fun loginWithCredentials(username: String, password: String): AuthState {
        val cleanUser = username.trim()
        if (cleanUser.isBlank() || password.isEmpty()) {
            throw SiteException.AuthRequired("请输入拷贝账号与密码", siteId = SiteId.COPYNOVEL)
        }
        val store = sessionStore
            ?: throw SiteException.Unsupported("当前环境不支持保存拷贝登录态", siteId = SiteId.COPYNOVEL)
        val salt = random.nextInt(9999)
        val encodedPassword = CopyAppProtocol.encodeLoginPassword(password, salt)
        val headers = buildCopyHeaders(token = null)
        val epoch = store.authEpoch(SiteId.COPYNOVEL)
        val loginResult = try {
            val finalResponse = CopyAppProtocol.postAcrossHosts(
                httpClient = httpClient,
                hosts = CopyAppProtocol.COPY_API_HOSTS,
                path = "/api/v3/login",
                fields = mapOf("username" to cleanUser, "password" to encodedPassword, "salt" to salt.toString()),
                siteId = SiteId.COPYNOVEL,
                displayName = "拷贝",
                headers = headers,
            )
            finalResponse.throwIfNotSuccessful(SiteId.COPYNOVEL, "拷贝")
            val root = runCatching { json.parseToJsonElement(finalResponse.bodyText()).jsonObject }.getOrNull()
                ?: throw SiteException.ParseError("拷贝登录响应格式异常", siteId = SiteId.COPYNOVEL)
            val code = root.safeInt("code") ?: 200
            val msg = root.safeString("message")
            if (code != 200) {
                throw CopyAppProtocol.formatCopyLoginError(code, msg, SiteId.COPYNOVEL, "拷贝")
            }
            val results = root.safeObject("results")
                ?: throw SiteException.ParseError("拷贝登录结果为空", siteId = SiteId.COPYNOVEL)
            val token = results.safeString("token").takeIf { it.isNotBlank() }
                ?: throw SiteException.AuthRequired("拷贝未返回有效登录令牌", siteId = SiteId.COPYNOVEL)
            val resolvedName = results.safeString("nickname").ifBlank { results.safeString("username") }.ifBlank { cleanUser }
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
                    siteId = SiteId.COPYNOVEL,
                    displayName = "拷贝",
                    json = json,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (fallbackError: Exception) {
                throw if (CopyAppProtocol.isIpBlockedMessage(fallbackError.message)) fallbackError else primaryError
            }
            CopyAppProtocol.loginResult(webName, webToken, headers)
        }
        return store.completeLogin(SiteId.COPYNOVEL, epoch, loginResult)
    }

    override suspend fun logout() {
        CopyAppProtocol.logoutCopyAccount(httpClient, SiteId.COPYNOVEL, sessionStore, headers = ::buildCopyHeaders)
    }

    override suspend fun currentAuthState(): AuthState {
        val store = sessionStore ?: return AuthState(isAuthenticated = false)
        val token = store.getBearerToken(SiteId.COPYNOVEL)
        return AuthState(
            !token.isNullOrBlank(), store.getUsername(SiteId.COPYNOVEL), store.authEpoch(SiteId.COPYNOVEL),
            sessionExpired = store.sessionExpired(SiteId.COPYNOVEL),
        )
    }

    override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> =
        CopyAppProtocol.accountHeaders(
            sessionStore, SiteId.COPYNOVEL, request.authEpoch,
            isPinnedHost = CopyAppProtocol.isPinnedApiHost(host), switchedMessage = "拷贝账号会话已切换",
        )

    suspend fun request(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        allowDynamicRefresh: Boolean = true,
    ): JsonObject = requestDecoded(path, query, allowDynamicRefresh, ::results)

    /** Only a successful book or theme listing may enter a native catalog decoder. */
    suspend fun <T : Any> requestCatalog(
        path: String,
        query: List<Pair<String, String>>,
        native: (String) -> T?,
        fallback: (JsonObject) -> T,
    ): T {
        require(path == "books" || path == "search/books" || path == "theme/book/count")
        return requestDecoded(path, query, allowDynamicRefresh = true) { response ->
            if (response.code == 200 && sessionStore?.hasSession(SiteId.COPYNOVEL) != true) {
                native(response.bodyText().removePrefix("\uFEFF"))?.let { return@requestDecoded it }
            }
            fallback(results(response))
        }
    }

    private suspend fun <T> requestDecoded(
        path: String,
        query: List<Pair<String, String>>,
        allowDynamicRefresh: Boolean,
        decode: (SiteHttpResponse) -> T,
    ): T {
        val token = sessionStore?.getBearerToken(SiteId.COPYNOVEL)?.takeIf { it.isNotBlank() }
        val (routeKey, ordered) = hostSelector.attempts(
            dynamicConfig.dynamicHosts,
            includeRemoteCandidates = token == null,
        )
        return CopyAppProtocol.requestAcrossHosts(
            selector = hostSelector,
            routeKey = routeKey,
            hosts = ordered,
            siteId = SiteId.COPYNOVEL,
            unavailableMessage = "拷贝轻小说接口节点均不可用",
            isTerminalError = { it.isTerminalApiError() },
        ) { host ->
            val headers = buildCopyHeaders(token.takeIf { CopyAppProtocol.isPinnedApiHost(host) })
            CopyAppProtocol.assertPinnedCredentialHost(host, headers)
            val requestEpoch = if (token != null) sessionStore.authEpoch(SiteId.COPYNOVEL) else null
            val results = decode(executeSingleApi(host, path, query, headers, requestEpoch))
            if (allowDynamicRefresh) dynamicConfig.maybeRefresh(host, headers, requestEpoch)
            results
        }
    }

    private fun Throwable.isTerminalApiError(): Boolean = when (this) {
        is SiteException.AuthRequired, is SiteException.NotFound, is SiteException.Forbidden -> true
        else -> false
    }

    /** Isolated CDN byte fetch: zero credentials, zero cookies, zero redirects. */
    suspend fun fetchContentBytes(url: String): ByteArray {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || !uri.rawUserInfo.isNullOrEmpty() || uri.host.isNullOrBlank() ||
            (scheme != "https" && scheme != "http")
        ) {
            throw SiteException.ParseError("轻小说正文地址无效", siteId = SiteId.COPYNOVEL)
        }
        val response = try {
            httpClient.execute(
                SiteHttpRequest(
                    url = uri.toString(), siteId = SiteId.COPYNOVEL, kind = SiteRequestKind.MEDIA,
                    headers = mapOf("User-Agent" to SiteNetworkProfile.DEFAULT_MOBILE_UA, "Accept" to "*/*"),
                    followRedirects = false, allowCookies = false, allowCache = true,
                    sessionScope = RequestSessionScope.ISOLATED,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            throw se
        } catch (e: Exception) {
            throw SiteException.Network("轻小说正文下载失败：${e.message ?: "未知错误"}", SiteId.COPYNOVEL, e)
        }
        response.throwIfNotSuccessful(
            siteId = SiteId.COPYNOVEL,
            displayName = "轻小说正文",
            challengeDetector = { _, _ -> false },
            customError = { code, _, _ ->
                if (code == 404) {
                    SiteException.NotFound("轻小说正文不存在 (HTTP 404)", siteId = SiteId.COPYNOVEL)
                } else {
                    SiteException.Network("轻小说正文获取失败（HTTP $code）", siteId = SiteId.COPYNOVEL)
                }
            },
        )
        return response.body
    }

    fun detailQueryParams(): List<Pair<String, String>> {
        val id = buildString(10) { repeat(10) { append(BASE36[random.nextInt(BASE36.length)]) } }
        return listOf("in_mainland" to "true", "request_id" to id)
    }

    private suspend fun executeSingleApi(
        host: String,
        path: String,
        query: List<Pair<String, String>>,
        headers: Map<String, String>,
        authEpoch: Long?,
    ): SiteHttpResponse {
        val pinned = CopyAppProtocol.isPinnedApiHost(host)
        CopyAppProtocol.assertPinnedCredentialHost(host, headers)
        val encodedPath = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { HtmlUrlCleaner.encodePathSegment(it) }
        val allQuery = query.filter { it.first != "platform" } + ("platform" to "3")
        val queryString = allQuery.joinToString("&") { (k, v) ->
            "${HtmlUrlCleaner.encodeQueryParam(k)}=${HtmlUrlCleaner.encodeQueryParam(v)}"
        }
        val response = try {
            CopyAppProtocol.getApiObject(
                httpClient,
                SiteHttpRequest(
                    url = "https://$host/api/v3/$encodedPath?$queryString", siteId = SiteId.COPYNOVEL,
                    kind = SiteRequestKind.API, headers = headers, followRedirects = false,
                    allowCookies = pinned,
                    sessionScope = if (pinned) RequestSessionScope.SITE else RequestSessionScope.ISOLATED,
                    allowCache = authEpoch == null, authEpoch = authEpoch,
                ),
                "拷贝轻小说",
                sessionStore,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            throw se
        } catch (e: Exception) {
            throw SiteException.Network("拷贝轻小说接口请求失败：${e.message ?: "未知错误"}", SiteId.COPYNOVEL, e)
        }
        return response
    }

    private fun results(response: SiteHttpResponse): JsonObject =
        parseEnvelope(response).safeObject("results")
            ?: throw SiteException.ParseError("拷贝轻小说接口返回缺少 results", siteId = SiteId.COPYNOVEL)

    private fun parseEnvelope(response: SiteHttpResponse): JsonObject {
        val bodyText = response.bodyText().removePrefix("\uFEFF")
        if (response.code == 210) throw mapApiError(210, bodyText.take(200), response)
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
        if (root == null) {
            if (!response.isSuccessful) throw mapApiError(response.code, bodyText.take(200), response)
            throw SiteException.ParseError("拷贝轻小说接口数据格式异常", siteId = SiteId.COPYNOVEL)
        }
        val code = root.safeInt("code") ?: response.code
        if (!response.isSuccessful || code != 200) {
            val detail = root.safeObject("results")?.get("detail")?.let { (it as? JsonPrimitive)?.content }
            val plainMessage = detail ?: (root["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val effectiveCode = if (!response.isSuccessful) response.code else code
            throw mapApiError(effectiveCode, plainMessage, response)
        }
        return root
    }

    private fun mapApiError(code: Int, message: String, response: SiteHttpResponse): SiteException {
        val detail = message.ifBlank { "HTTP $code" }
        return if (code in setOf(401, 403, 404, 429)) {
            response.copy(code = code).toSiteException(
                siteId = SiteId.COPYNOVEL,
                displayName = "拷贝轻小说",
                bodyText = message,
                challengeDetector = { _, _ -> false },
                customError = { status, resp, _ ->
                    when (status) {
                        401 -> SiteException.AuthRequired("登录已过期，请重新登录：$detail", siteId = SiteId.COPYNOVEL)
                        403 -> SiteException.Forbidden(isChallenge = false, message = "访问被拒绝：$detail", siteId = SiteId.COPYNOVEL)
                        404 -> SiteException.NotFound("目标轻小说或分卷不存在 (HTTP 404)", siteId = SiteId.COPYNOVEL)
                        429 -> SiteException.RateLimited(resp.retryAfterSeconds, siteId = SiteId.COPYNOVEL)
                        else -> null
                    }
                },
            )
        } else {
            CopyAppProtocol.parseApiErrorOrNull(code, message, SiteId.COPYNOVEL)
                ?: SiteException.ParseError("接口返回 $code：$detail", siteId = SiteId.COPYNOVEL)
        }
    }

    val accountWriter = copyShelfWriter(
        SiteId.COPYNOVEL, sessionStore, httpClient, CopyAppProtocol.COPY_API_HOSTS.first(),
        CopynovelDescriptor.BASE_URL + "/book", ::buildCopyHeaders, book = true,
    )

    suspend fun accountPage(section: SiteSectionSpec, request: FeedRequest): FeedPage =
        readCopyAccountList(sessionStore, httpClient, CopyAppProtocol.COPY_API_HOSTS, section, request, "books", ::buildCopyHeaders) {
            CopynovelParsers.parseBookSummary(it)
        }

    private fun buildCopyHeaders(token: String?): Map<String, String> {
        val (device, pseudo) = CopyAppProtocol.stableDeviceIdentity(sessionStore, SiteId.COPYNOVEL)
        return CopyAppProtocol.buildCopyAppHeaders(
            version = dynamicConfig.appVersion, device = device, pseudoId = pseudo, token = token, epochMillis = clockMs(),
        )
    }

    private companion object {
        private const val BASE36 = "0123456789abcdefghijklmnopqrstuvwxyz"
    }
}
