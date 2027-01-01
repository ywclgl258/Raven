package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Shared CopyManga 3.1.1 protocol primitives, request signing, 210 risk classification,
 * host selection, and session logout helpers reused by both `:sites:comic` and `:sites:novel`.
 */
object CopyAppProtocol {

    const val DEFAULT_COPY_APP_VERSION: String = "3.1.1"
    const val DEFAULT_COPY_VERSION_CODE: String = "85"
    const val COPY_OFFICIAL_CERT_MD5: String = "3af08590311032efe0660550a0563a53"

    val COPY_API_HOSTS: List<String> = listOf(
        "api.copy202601.com",
        "api.copy202602.com",
        "api.copy4000.com",
        "api.copy5000.com",
        "api.copy3000.com",
        "api.2026copy.com",
        "api.mangacopy.com",
        "mapi.mangacopy.com",
    )

    val COPY_WEB_LOGIN_HOSTS: List<String> = listOf(
        "www.copy20.com",
        "www.mangacopy.com",
        "www.copymanga.com",
        "www.copy4000.com",
        "www.copy5000.com",
    )

    val COPY_MIRROR_HOSTS: List<String> = listOf(
        "copymanga.com",
        "www.copymanga.com",
        "www.copy4000.com",
        "copy4000.com",
        "www.copy5000.com",
        "copy5000.com",
        "www.copy3000.com",
        "copy3000.com",
        "copy20.com",
        "2025copy.com",
        "copymanga.fun",
    )

    val COPY_MEDIA_DOMAINS: Set<String> = setOf(
        "mangafunb.fun",
        "mangafuna.xyz",
        "mangafunc.fun",
        "copy4000.com",
        "copy5000.com",
        "copy3000.com",
        "2026copy.com",
    )

    val COPY_UM_STRING: String = md5Hex(COPY_OFFICIAL_CERT_MD5)
    val COVER_SIZE_REGEX = Regex("""\.\d+x\d+\.\w+$""")

    private const val DEVICE_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val SECRET_KEY_DEVICE = "copy_device_id"
    private const val SECRET_KEY_PSEUDO = "copy_pseudo_id"

    private val DISCOVERED_HOSTNAME_REGEX =
        Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
    private val IPV4_HOST_REGEX = Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$")

    private val processIdentityLock = Any()
    private var processIdentity: Pair<String, String>? = null

    private val IP_BLOCKED_KEYWORDS = listOf(
        "請到官網更新最新APP",
        "請到官网更新最新APP",
        "下載過破解版本",
        "下载过破解版本",
        "限制會自動解除",
        "限制会自动解除",
        "copy4000.com/download",
    )

    private val WRONG_CREDENTIAL_KEYWORDS = listOf(
        "密码错误",
        "密碼錯誤",
        "用户名或密码",
        "用戶名或密碼",
        "账号不存在",
        "帳號不存在",
        "invalid password",
        "incorrect password",
    )

    private const val COPY_WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"

    fun md5Hex(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun hmacSha256Hex(key: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun utc8Date(epochMillis: Long): String {
        val fmt = SimpleDateFormat("yyyy.MM.dd", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("GMT+8")
        }
        return fmt.format(epochMillis)
    }

    fun stableDeviceIdentity(sessionStore: SiteSessionStore?, siteId: SiteId): Pair<String, String> {
        if (sessionStore != null) {
            val savedDevice = sessionStore.getSecret(siteId, SECRET_KEY_DEVICE)?.takeIf { it.isNotBlank() }
            val savedPseudo = sessionStore.getSecret(siteId, SECRET_KEY_PSEUDO)?.takeIf { it.isNotBlank() }
            if (savedDevice != null && savedPseudo != null) return savedDevice to savedPseudo
            synchronized(processIdentityLock) {
                val recheckDevice = sessionStore.getSecret(siteId, SECRET_KEY_DEVICE)?.takeIf { it.isNotBlank() }
                val recheckPseudo = sessionStore.getSecret(siteId, SECRET_KEY_PSEUDO)?.takeIf { it.isNotBlank() }
                if (recheckDevice != null && recheckPseudo != null) return recheckDevice to recheckPseudo
                val generated = processIdentity ?: (randomToken(16) to randomToken(16)).also {
                    processIdentity = it
                }
                sessionStore.saveSecret(siteId, SECRET_KEY_DEVICE, generated.first)
                sessionStore.saveSecret(siteId, SECRET_KEY_PSEUDO, generated.second)
                return generated
            }
        }
        return synchronized(processIdentityLock) {
            processIdentity ?: (randomToken(16) to randomToken(16)).also { processIdentity = it }
        }
    }

    private fun randomToken(length: Int): String {
        val rng = SecureRandom()
        return buildString(length) {
            repeat(length) { append(DEVICE_ALPHABET[rng.nextInt(DEVICE_ALPHABET.length)]) }
        }
    }

    fun buildCopyAppHeaders(
        version: String = DEFAULT_COPY_APP_VERSION,
        versionCode: String = DEFAULT_COPY_VERSION_CODE,
        device: String,
        pseudoId: String,
        token: String? = null,
        epochMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> {
        val tsSeconds = (epochMillis / 1_000L).coerceAtLeast(0L).toString()
        val sig = hmacSha256Hex(COPY_OFFICIAL_CERT_MD5, tsSeconds)
        return buildMap {
            put("User-Agent", "COPY/$version")
            put("source", "copyApp")
            put("version", version)
            put("versioncode", versionCode)
            put("platform", "3")
            put("region", "1")
            put("webp", "1")
            put("device", device)
            put("deviceinfo", "Android-generic")
            put("pseudoid", pseudoId)
            put("umstring", COPY_UM_STRING)
            put("Referer", "com.copymanga.app-$version")
            put("Accept", "application/json")
            put("Accept-Language", "")
            put("dt", utc8Date(epochMillis))
            put("X-Auth-Timestamp", tsSeconds)
            put("X-Auth-Signature", sig)
            if (!token.isNullOrBlank()) {
                put("Authorization", "Token $token")
            }
        }
    }

    fun isPinnedApiHost(host: String, pinnedHosts: List<String> = COPY_API_HOSTS): Boolean {
        val normalized = host.trim()
        return pinnedHosts.any { it.equals(normalized, ignoreCase = true) }
    }

    /**
     * Hard safety invariant shared across CopyManga, Relamanhua, and CopyNovel:
     * non-pinned hosts (e.g. runtime-discovered mirrors) must never receive `Authorization` or `Cookie`.
     */
    fun assertPinnedCredentialHost(
        host: String,
        headers: Map<String, String>,
        pinnedHosts: List<String> = COPY_API_HOSTS,
    ) {
        if (isPinnedApiHost(host, pinnedHosts)) return
        require(
            headers.keys.none { it.equals("Authorization", ignoreCase = true) || it.equals("Cookie", ignoreCase = true) },
        ) {
            "Refusing to send credentials to non-pinned host: $host"
        }
    }

    /**
     * Posts a credential form (e.g. `/api/v3/login`) across ordered pinned hosts, failing over only on
     * retryable transport/rate-limit errors while strictly rejecting non-pinned hosts.
     */
    suspend fun postAcrossHosts(
        httpClient: HttpClientAdapter,
        hosts: List<String>,
        path: String,
        fields: Map<String, String>,
        siteId: SiteId,
        displayName: String,
        headers: Map<String, String>,
        pinnedHosts: List<String> = COPY_API_HOSTS,
    ): SiteHttpResponse {
        var lastFailure: SiteException? = null
        for (host in hosts) {
            require(isPinnedApiHost(host, pinnedHosts)) {
                "Refusing to post credentials to non-pinned host: $host"
            }
            assertPinnedCredentialHost(host, headers, pinnedHosts)
            try {
                return httpClient.postForm(
                    url = "https://$host$path",
                    fields = fields,
                    siteId = siteId,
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
                    message = "${displayName}登录请求失败：${e.message ?: "未知错误"}",
                    siteId = siteId,
                    cause = e,
                )
            }
        }
        throw lastFailure ?: SiteException.Network("${displayName}登录请求失败", siteId = siteId)
    }

    /**
     * Shared mirror failover loop for Copy API reads with cooldown accounting and repeated non-object
     * payload short-circuiting.
     */
    suspend fun <T> requestAcrossHosts(
        selector: CopyAppHostSelector,
        routeKey: String,
        hosts: List<String>,
        siteId: SiteId,
        unavailableMessage: String,
        isTerminalError: ((Throwable) -> Boolean)? = null,
        execute: suspend (host: String) -> T,
    ): T {
        var lastError: Throwable? = null
        var previous: Throwable? = null
        for (host in hosts) {
            try {
                val result = execute(host)
                selector.router.reportHostSuccess(host, routeKey)
                return result
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (error is SiteException.Cancelled) throw error
                if (isTerminalError?.invoke(error) == true) throw error
                val stop = repeatedInvalidResponse(previous, error)
                previous = error
                lastError = selector.recordFailure(host, routeKey, lastError, error)
                if (stop) break
            }
        }
        throw lastError ?: SiteException.Network(unavailableMessage, siteId = siteId)
    }

    fun supportsDirectRouting(id: SiteId?): Boolean = id == SiteId.MANGACOPY || id == SiteId.COPYNOVEL

    // Never expand this device preference to dynamically discovered or third-party fallback hosts.
    private val directHosts = buildSet {
        addAll(COPY_API_HOSTS)
        addAll(COPY_MIRROR_HOSTS)
        SiteId.MANGACOPY.manifestPreconnectHost?.let {
            add(it)
            add(it.removePrefix("www."))
        }
    }

    fun isDirectHost(host: String): Boolean =
        host in directHosts || COPY_MEDIA_DOMAINS.any { host == it || host.endsWith(".$it") }

    fun accountHeaders(
        store: SiteSessionStore?,
        siteId: SiteId,
        expectedEpoch: Long?,
        isPinnedHost: Boolean,
        switchedMessage: String,
    ): Map<String, String> {
        if (store == null) return emptyMap()
        if (expectedEpoch != null && expectedEpoch != store.authEpoch(siteId)) {
            throw SiteException.Cancelled(switchedMessage, siteId = siteId)
        }
        if (!isPinnedHost) return emptyMap()
        val token = store.getBearerToken(siteId)?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return mapOf("Authorization" to "Token $token")
    }

    fun encodeLoginPassword(password: String, salt: Int): String =
        Base64.encode("$password-$salt".toByteArray(Charsets.UTF_8))

    fun stripCoverSize(cover: String): String =
        cover.trim().replace(COVER_SIZE_REGEX, "")

    /** Only object-valued API reads. Never replay a login, a write or a request with a session. */
    suspend fun getApiObject(
        client: HttpClientAdapter,
        request: SiteHttpRequest,
        displayName: String,
        sessionStore: SiteSessionStore?,
    ): SiteHttpResponse {
        require(request.method == SiteHttpMethod.GET && request.kind == SiteRequestKind.API)
        val siteId = requireNotNull(request.siteId)
        fun checkSession() {
            if (request.authEpoch == null) return
            // Bind every mirror attempt to the original account even if a previous
            // host failed before returning a response and the epoch was re-read.
            val token = sessionStore?.getBearerToken(siteId)
            if (token.isNullOrBlank() || sessionStore.authEpoch(siteId) != request.authEpoch ||
                request.headers["Authorization"] != "Token $token"
            ) {
                throw SiteException.Cancelled("${displayName}会话已切换", siteId)
            }
        }
        checkSession()
        val response = client.execute(request)
        checkSession()
        if (response.code != 200 || response.hasObjectPrefix()) return response
        if (response.fromCache && request.allowCache && request.authEpoch == null && sessionStore?.hasSession(siteId) != true &&
            request.headers.keys.none { it.equals("Authorization", true) || it.equals("Cookie", true) }
        ) {
            val fresh = client.execute(request.copy(allowCache = false))
            if (fresh.code != 200 || fresh.hasObjectPrefix()) return fresh
        }
        throw SiteException.Network(
            "${displayName}接口未返回 JSON 对象，请检查网络或稍后重试", request.siteId, NonObjectResponse(),
        )
    }

    private class NonObjectResponse : java.io.IOException("Expected an API object")

    /** Two nodes returning invalid transport payloads are enough to stop a mirror sweep. */
    fun repeatedInvalidResponse(previous: Throwable?, current: Throwable): Boolean =
        previous?.cause is NonObjectResponse && current.cause is NonObjectResponse

    private fun SiteHttpResponse.hasObjectPrefix(): Boolean {
        val start = if (body.size >= 3 && body[0] == 0xef.toByte() && body[1] == 0xbb.toByte() &&
            body[2] == 0xbf.toByte()
        ) 3 else 0
        for (index in start until body.size) {
            when (body[index].toInt()) {
                9, 10, 13, 32 -> continue
                else -> return body[index].toInt() == '{'.code
            }
        }
        return false
    }

    fun isIpOrClientBlocked210(code: Int, message: String): Boolean =
        code == 210 || IP_BLOCKED_KEYWORDS.any { message.contains(it, ignoreCase = true) }

    fun isIpBlockedMessage(message: String?): Boolean {
        val text = message.orEmpty()
        return text.isNotEmpty() && (
            "出口 IP 触发风控限制" in text ||
                IP_BLOCKED_KEYWORDS.any { text.contains(it, ignoreCase = true) }
            )
    }

    fun formatCopyLoginError(
        code: Int,
        message: String,
        siteId: SiteId,
        displayName: String,
    ): SiteException {
        if (isIpOrClientBlocked210(code, message)) {
            return SiteException.Forbidden(
                isChallenge = true,
                message = "${displayName}出口 IP 触发风控限制（非账号密码错误），请切换代理或节点后重试：${message.ifBlank { "HTTP $code" }}",
                siteId = siteId,
            )
        }
        return parseApiErrorOrNull(code, message, siteId)
            ?: SiteException.AuthRequired("${displayName}登录失败：${message.ifBlank { "HTTP $code" }}", siteId = siteId)
    }

    fun shouldFallbackToWebLogin(error: Throwable): Boolean {
        if (error is CancellationException || error is SiteException.Cancelled) return false
        val msg = error.message.orEmpty()
        if (WRONG_CREDENTIAL_KEYWORDS.any { msg.contains(it, ignoreCase = true) }) return false
        return error is SiteException.Network ||
            error is SiteException.TlsError ||
            error is SiteException.RateLimited ||
            error is SiteException.Forbidden ||
            error is SiteException.ParseError ||
            error is SiteException.AuthRequired
    }

    fun buildCopyWebLoginHeaders(host: String): Map<String, String> = mapOf(
        "User-Agent" to COPY_WEB_UA,
        "Accept" to "application/json, text/plain, */*",
        "platform" to "2",
        "Origin" to "https://$host",
        "Referer" to "https://$host/web/login/loginByAccount?url=person%2Fhome",
        "Sec-Fetch-Site" to "same-origin",
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Dest" to "empty",
        "Cookie" to "webp=1",
        "Accept-Language" to "zh-CN,zh;q=0.9,en-US;q=0.8",
    )

    /**
     * Fallback desktop web login channel (`POST https://{host}/api/kb/web/login`),
     * strictly confined to pinned [COPY_WEB_LOGIN_HOSTS]. Returns `(displayName, token)`.
     */
    suspend fun postCopyWebLogin(
        httpClient: HttpClientAdapter,
        username: String,
        password: String,
        siteId: SiteId,
        displayName: String,
        json: Json,
        hosts: List<String> = COPY_WEB_LOGIN_HOSTS,
    ): Pair<String, String> {
        val salt = SecureRandom().nextInt(900_000) + 100_000
        val encoded = encodeLoginPassword(password, salt)
        var lastFailure: SiteException? = null
        for (host in hosts) {
            require(isPinnedApiHost(host, COPY_WEB_LOGIN_HOSTS)) {
                "Refusing to post web login credentials to non-pinned host: $host"
            }
            val headers = buildCopyWebLoginHeaders(host)
            assertPinnedCredentialHost(host, headers.filterKeys { !it.equals("Cookie", ignoreCase = true) }, COPY_WEB_LOGIN_HOSTS)
            val response = try {
                httpClient.postForm(
                    url = "https://$host/api/kb/web/login",
                    fields = mapOf(
                        "username" to username,
                        "password" to encoded,
                        "salt" to salt.toString(),
                        "platform" to "2",
                        "version" to "2025.12.10",
                        "source" to "freeSite",
                    ),
                    siteId = siteId,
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
                    message = "${displayName}网页通道登录失败：${e.message ?: "未知错误"}",
                    siteId = siteId,
                    cause = e,
                )
                continue
            }
            val root = runCatching { json.parseToJsonElement(response.bodyText()).jsonObject }.getOrNull()
            val code = root?.safeInt("code")
            val msg = root?.safeString("message")?.ifBlank { root.safeString("detail") }.orEmpty()
            val effectiveCode = if (response.isSuccessful) code ?: 200 else response.code
            if (response.isSuccessful && effectiveCode == 200 && root != null) {
                val results = root.safeObject("results")
                    ?: throw SiteException.ParseError("${displayName}网页登录结果为空", siteId = siteId)
                val token = results.safeString("token").takeIf { it.isNotBlank() }
                    ?: throw SiteException.AuthRequired("${displayName}网页登录未返回有效令牌", siteId = siteId)
                val resolvedName = results.safeString("nickname")
                    .ifBlank { results.safeString("username") }
                    .ifBlank { username }
                return resolvedName to token
            }
            val mapped = formatCopyLoginError(effectiveCode, msg, siteId, displayName)
            lastFailure = mapped
            if (response.code == 429 || response.code in 500..599) continue
            throw mapped
        }
        throw lastFailure ?: SiteException.Network("${displayName}网页通道登录失败", siteId = siteId)
    }

    fun parseApiErrorOrNull(code: Int, message: String, siteId: SiteId): SiteException? {
        if (code == 200) return null
        if (code == 401) {
            return SiteException.AuthRequired("登录已过期，请重新登录：${message.ifBlank { "HTTP 401" }}", siteId = siteId)
        }
        if (code == 403) {
            return SiteException.Forbidden(
                isChallenge = false,
                message = "接口访问被拒绝 (HTTP 403)：${message.ifBlank { "无权访问" }}",
                siteId = siteId,
            )
        }
        if (code == 404) {
            return SiteException.NotFound(
                message = "接口目标不存在 (HTTP 404)：${message.ifBlank { "资源不存在或已移除" }}",
                siteId = siteId,
            )
        }
        if (code == 429) {
            return SiteException.RateLimited(
                message = "接口请求过于频繁 (HTTP 429)：${message.ifBlank { "请稍后重试" }}",
                siteId = siteId,
            )
        }
        if (code in 500..599) {
            return SiteException.Network(
                message = "接口服务异常 (HTTP $code)：${message.ifBlank { "请稍后重试" }}",
                siteId = siteId,
            )
        }
        if (isIpOrClientBlocked210(code, message)) {
            return SiteException.Forbidden(
                isChallenge = true,
                message = "上游风控限制 ($code)：当前网络/客户端暂受限制，请切换节点或稍后重试",
                siteId = siteId,
            )
        }
        return SiteException.ParseError("接口返回 $code：${message.ifBlank { "未知错误" }}", siteId = siteId)
    }

    /**
     * Maps a Copy API response using the HTTP status whenever the transport rejected the call,
     * even if the JSON envelope still carries `"code": 200`.
     */
    fun parseApiErrorOrNull(
        response: SiteHttpResponse,
        code: Int? = null,
        message: String = "",
        siteId: SiteId,
    ): SiteException? {
        val effectiveCode = if (response.isSuccessful) code ?: 200 else response.code
        return parseApiErrorOrNull(effectiveCode, message, siteId)
    }

    fun isValidDiscoveredHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (!DISCOVERED_HOSTNAME_REGEX.matches(host)) return false
        return !IPV4_HOST_REGEX.matches(host)
    }

    fun loginResult(username: String, token: String, headers: Map<String, String>) = SiteLoginResult(
        username, token, secrets = buildMap {
            headers["device"]?.let { put(SECRET_KEY_DEVICE, it) }
            headers["pseudoid"]?.let { put(SECRET_KEY_PSEUDO, it) }
        },
    )

    suspend fun logoutCopyAccount(
        httpClient: HttpClientAdapter,
        siteId: SiteId,
        store: SiteSessionStore?,
        apiHosts: Iterable<String> = COPY_API_HOSTS,
        headers: (String) -> Map<String, String>,
    ) {
        if (store == null) return
        val token = store.getBearerToken(siteId)
        val signed = token?.takeIf { it.isNotBlank() }?.let(headers)
        val epoch = store.authEpoch(siteId)
        if (store.getBearerToken(siteId) != token) throw SiteException.Cancelled(siteId = siteId)
        if (signed != null) revokeToken(httpClient, siteId, apiHosts, signed)
        if (!store.clearIfCurrent(siteId, epoch)) throw SiteException.Cancelled(siteId = siteId)
    }

    private suspend fun revokeToken(
        httpClient: HttpClientAdapter, siteId: SiteId, apiHosts: Iterable<String>, headers: Map<String, String>,
    ) {
        val signedOut = apiHosts.any { host ->
            suspendRunCatching {
                httpClient.postForm(
                    url = "https://$host/api/v3/logout",
                    fields = emptyMap(),
                    siteId = siteId,
                    headers = headers,
                    followRedirects = false,
                    sessionScope = RequestSessionScope.ISOLATED,
                ).isSuccessful
            }.getOrDefault(false)
        }
        if (!signedOut) RavenLog.w(siteId.value, "远端登出未获确认，本机仍将退出登录")
    }
}

/** The comic and novel APIs share the same two public discovery endpoints. */
class CopyAppConfiguration(
    private val siteId: SiteId,
    private val httpClient: HttpClientAdapter,
    @Suppress("UNUSED_PARAMETER") json: Json, // Preserve the constructor used by both site plugins.
    private val clockMs: () -> Long,
) {
    private val mutex = Mutex()
    @Volatile private var lastRefreshMs = 0L
    @Volatile var dynamicHosts: List<String> = emptyList()
        private set
    @Volatile var appVersion = CopyAppProtocol.DEFAULT_COPY_APP_VERSION
        private set

    suspend fun maybeRefresh(activeHost: String, headers: Map<String, String>, authEpoch: Long?) {
        if (!CopyAppProtocol.isPinnedApiHost(activeHost) || !mutex.tryLock()) return
        try {
            val now = clockMs()
            if (now - lastRefreshMs < 10 * 60 * 1_000L) return
            lastRefreshMs = now
            val publicHeaders = headers.filterKeys { key ->
                !key.equals("Authorization", true) && !key.equals("Cookie", true)
            }
            coroutineScope {
                launch {
                    val hosts = probe(activeHost, "system/network2", publicHeaders, authEpoch)?.hosts.orEmpty()
                        .filter(CopyAppProtocol::isValidDiscoveredHost)
                    if (hosts.isNotEmpty()) dynamicHosts = hosts
                }
                launch {
                    val version = probe(activeHost, "system/appVersion/last", publicHeaders, authEpoch)?.version
                    if (!version.isNullOrBlank() && version.none(Char::isISOControl)) appVersion = version
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    private data class Config(val version: String, val hosts: List<String>)

    private suspend fun probe(
        host: String, path: String, headers: Map<String, String>, authEpoch: Long?,
    ): Config? {
        try {
            val response = httpClient.execute(
                SiteHttpRequest(
                    url = "https://$host/api/v3/$path?platform=3", siteId = siteId,
                    kind = SiteRequestKind.API, headers = headers,
                    allowCookies = false, sessionScope = RequestSessionScope.ISOLATED, followRedirects = false,
                    allowCache = authEpoch == null, authEpoch = authEpoch, timeoutMs = 4_000L,
                ),
            )
            if (response.code != 200) return null
            val body = response.bodyText().removePrefix("\uFEFF")
            if (body.firstOrNull { !it.isWhitespace() } != '{') return null
            return RustParsers.parseText(333, body) {
                Config(text(), buildList { while (hasRemaining()) add(text()) })
            }?.takeUnless { it.version.isEmpty() && it.hosts.isEmpty() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (error is SiteException.Cancelled) throw error
            RavenLog.w(siteId.value, "配置探测失败 (${error.javaClass.simpleName})")
            return null
        }
    }
}
