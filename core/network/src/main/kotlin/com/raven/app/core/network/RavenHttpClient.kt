package com.raven.app.core.network

import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.NativeFileDrainResult
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.requireSignedUrl
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.HashMap
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer

/** Callback delivered on the shared HTTP dispatch executor when an async [RavenHttpCall] finishes. */
interface RavenHttpCallback {
    fun onFailure(call: RavenHttpCall, e: IOException)
    fun onResponse(call: RavenHttpCall, response: Response)
}

/**
 * Pure Rust-backed HTTP/HTTPS client replacing `OkHttpClient` across Raven.
 *
 * Uses `okhttp3.Request`, `Response`, `Headers`, `HttpUrl`, and `Cookie` purely as in-memory
 * immutable value objects; every socket, TLS handshake, HTTP framing, and body stream executes
 * inside Rust (`NativeHttpBridge`).
 */
open class RavenHttpClient(
    val connectTimeoutMillis: Int = 5_000,
    val readTimeoutMillis: Int = 15_000,
    val callTimeoutMillis: Int = 25_000,
    val followRedirects: Boolean = true,
    val followSslRedirects: Boolean = true,
    val retryOnConnectionFailure: Boolean = true,
    val cookieJar: CookieJar = CookieJar.NO_COOKIES,
    val cache: RavenHttpCache? = null,
    val dns: Dns = Dns.SYSTEM,
    val proxySelector: ProxySelector = ProxySelector.getDefault() ?: NO_PROXY_SELECTOR,
    val proxy: Proxy? = null,
    val trustManager: X509TrustManager? = null,
    val peerTracker: PeerTracker? = null,
    val mediaRedirectCache: MediaRedirectCache? = null,
    val siteRegistryProvider: (() -> SiteRegistry)? = null,
    val sessionStoreProvider: (() -> SiteSessionStore)? = null,
    val defaultKind: SiteRequestKind? = null,
    val isolated: Boolean = false,
    val networkHandle: Long = 0L,
    val directRouteClosed: (() -> Boolean)? = null,
    val directRouteOnly: Boolean = false,
    val signedOriginGuard: Boolean = false,
    val credentialGuard: Boolean = false,
    val cookieEpochGuard: Boolean = false,
    val unwrapImages: Boolean = false,
    val imageRedirectGuard: Boolean = false,
    val singleExchangeGuard: Boolean = false,
    val lanMode: Boolean = false,
    val publicOnly: Boolean = false,
) {
    /** Creates a cancellable call executed exclusively by the Rust transport. */
    fun open(request: Request, timeoutMs: Long? = null): RavenHttpCall =
        RavenHttpCall(this, request, timeoutMs)

    fun copy(
        connectTimeoutMillis: Int = this.connectTimeoutMillis,
        readTimeoutMillis: Int = this.readTimeoutMillis,
        callTimeoutMillis: Int = this.callTimeoutMillis,
        followRedirects: Boolean = this.followRedirects,
        followSslRedirects: Boolean = this.followSslRedirects,
        retryOnConnectionFailure: Boolean = this.retryOnConnectionFailure,
        cookieJar: CookieJar = this.cookieJar,
        cache: RavenHttpCache? = this.cache,
        dns: Dns = this.dns,
        proxySelector: ProxySelector = this.proxySelector,
        proxy: Proxy? = this.proxy,
        trustManager: X509TrustManager? = this.trustManager,
        peerTracker: PeerTracker? = this.peerTracker,
        mediaRedirectCache: MediaRedirectCache? = this.mediaRedirectCache,
        siteRegistryProvider: (() -> SiteRegistry)? = this.siteRegistryProvider,
        sessionStoreProvider: (() -> SiteSessionStore)? = this.sessionStoreProvider,
        defaultKind: SiteRequestKind? = this.defaultKind,
        isolated: Boolean = this.isolated,
        networkHandle: Long = this.networkHandle,
        directRouteClosed: (() -> Boolean)? = this.directRouteClosed,
        directRouteOnly: Boolean = this.directRouteOnly,
        signedOriginGuard: Boolean = this.signedOriginGuard,
        credentialGuard: Boolean = this.credentialGuard,
        cookieEpochGuard: Boolean = this.cookieEpochGuard,
        unwrapImages: Boolean = this.unwrapImages,
        imageRedirectGuard: Boolean = this.imageRedirectGuard,
        singleExchangeGuard: Boolean = this.singleExchangeGuard,
        lanMode: Boolean = this.lanMode,
        publicOnly: Boolean = this.publicOnly,
    ): RavenHttpClient = RavenHttpClient(
        connectTimeoutMillis = connectTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
        callTimeoutMillis = callTimeoutMillis,
        followRedirects = followRedirects,
        followSslRedirects = followSslRedirects,
        retryOnConnectionFailure = retryOnConnectionFailure,
        cookieJar = cookieJar,
        cache = cache,
        dns = dns,
        proxySelector = proxySelector,
        proxy = proxy,
        trustManager = trustManager,
        peerTracker = peerTracker,
        mediaRedirectCache = mediaRedirectCache,
        siteRegistryProvider = siteRegistryProvider,
        sessionStoreProvider = sessionStoreProvider,
        defaultKind = defaultKind,
        isolated = isolated,
        networkHandle = networkHandle,
        directRouteClosed = directRouteClosed,
        directRouteOnly = directRouteOnly,
        signedOriginGuard = signedOriginGuard,
        credentialGuard = credentialGuard,
        cookieEpochGuard = cookieEpochGuard,
        unwrapImages = unwrapImages,
        imageRedirectGuard = imageRedirectGuard,
        singleExchangeGuard = singleExchangeGuard,
        lanMode = lanMode,
        publicOnly = publicOnly,
    )

    internal open fun executeCall(call: RavenHttpCall): Response {
        val original = call.originalRequest
        val accountScope = if (cookieEpochGuard && cookieJar is SiteCookieJar) {
            captureAccountScope(original)
        } else {
            null
        }
        val sitePolicy = original.tag(SiteRequestTag::class.java)?.siteRequest
        val effectiveJar = when {
            sitePolicy?.allowCookies == false || sitePolicy?.sessionScope == RequestSessionScope.ISOLATED -> CookieJar.NO_COOKIES
            cookieEpochGuard && cookieJar is SiteCookieJar && accountScope == null -> CookieJar.NO_COOKIES
            else -> cookieJar
        }
        return SiteCookieEpochScope.runScoped(accountScope) {
            val (prepared, effectiveReadMs) = prepareRequestHeaders(original)
            val cacheStore = if (directRouteOnly || signedOriginGuard) null else cache
            if (cacheStore != null) {
                val cached = cacheStore.get(prepared)
                if (cached != null && cached.isFresh(System.currentTimeMillis(), prepared)) {
                    return@runScoped maybeUnwrapImage(prepared, cached.toResponse(prepared))
                }
                if (prepared.cacheControl.onlyIfCached) {
                    return@runScoped cached?.toResponse(prepared) ?: Response.Builder()
                        .request(prepared)
                        .protocol(Protocol.HTTP_1_1)
                        .code(504)
                        .message("Unsatisfiable Request (only-if-cached)")
                        .body(ByteArray(0).toResponseBody())
                        .build()
                }
                val response = executeWithRedirectCache(call, prepared, effectiveJar, effectiveReadMs, cacheStore, cached)
                return@runScoped maybeUnwrapImage(prepared, response)
            }
            val response = executeWithRedirectCache(call, prepared, effectiveJar, effectiveReadMs, null, null)
            maybeUnwrapImage(prepared, response)
        }
    }

    private fun executeWithRedirectCache(
        call: RavenHttpCall,
        original: Request,
        jar: CookieJar,
        readMs: Int,
        cacheStore: RavenHttpCache?,
        cached: RavenHttpCache.CachedEntry?,
    ): Response {
        val redirectCache = mediaRedirectCache
        val policy = original.tag(SiteRequestTag::class.java)?.siteRequest
        val useRedirectCache = redirectCache != null &&
            (original.method == "GET" || original.method == "HEAD") &&
            policy?.followRedirects != false &&
            policy?.sessionScope != RequestSessionScope.ISOLATED &&
            redirectCache.eligible(original.url)
        if (!useRedirectCache) {
            return executeWithRedirects(call, original, original, jar, readMs, cacheStore, cached)
        }
        val key = original.url.toString()
        val lookup = redirectCache.lookupWithStats(original.url)
        val accountId = lookup.accountId
        val epoch = lookup.epoch
        val hit = lookup.targetUrl
        if (hit != null) {
            val crossHost = !hit.host.equals(original.url.host, ignoreCase = true)
            val directBuilder = original.newBuilder().url(hit)
            if (crossHost) {
                original.headers.names()
                    .filter { CrossHostCredentialGuardInterceptor.isCredentialHeader(it) }
                    .forEach(directBuilder::removeHeader)
            }
            val directRequest = directBuilder.build()
            val directResponse = executeWithRedirects(call, directRequest, original, jar, readMs, cacheStore, cached)
            if (directResponse.isSuccessful) return directResponse
            val action = redirectDecision(
                directResponse.code,
                policy?.allowRetry != false,
                current = accountId == null || runCatching { sessionStoreProvider?.invoke()?.authEpoch(accountId) }.getOrNull() == epoch,
                cancelled = call.isCanceled(),
            )
            if (!action.invalidate) return directResponse
            redirectCache.rejectAndInvalidate(original.url, lookup, directResponse.code, log = action.refresh)
            if (!action.refresh) return directResponse
            directResponse.close()
        }
        val response = executeWithRedirects(call, original, original, jar, readMs, cacheStore, cached)
        if (response.isSuccessful && !response.request.url.host.equals(original.url.host, ignoreCase = true)) {
            redirectCache.recordRedirect(
                response.request.newBuilder()
                    .tag(MediaRedirectCache.RedirectOriginTag::class.java, MediaRedirectCache.RedirectOriginTag(key, accountId, epoch))
                    .build(),
                response,
            )
        }
        return response
    }

    private fun executeWithRedirects(
        call: RavenHttpCall,
        initial: Request,
        original: Request,
        jar: CookieJar,
        readMs: Int,
        cacheStore: RavenHttpCache?,
        cached: RavenHttpCache.CachedEntry?,
    ): Response {
        val totalMs = call.effectiveTimeoutMs(callTimeoutMillis)
        val deadlineNanos = totalMs.takeIf { it > 0L }?.let { System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(it) }
        val initialBody = serializeBody(initial)
        var current = initial
        var currentBody = initialBody
        var currentMethod = initial.method
        val conditionalBuilder = if (cached != null && current.method == "GET") {
            val etag = cached.etag
            val lastModified = cached.lastModified
            current.newBuilder().apply {
                if (current.header("If-None-Match") == null && etag != null) {
                    header("If-None-Match", etag)
                } else if (current.header("If-Modified-Since") == null && lastModified != null) {
                    header("If-Modified-Since", lastModified)
                }
            }.build()
        } else current
        current = conditionalBuilder
        val noImageRedirects = initial.tag(NoImageRedirects::class.java) != null
        val allowRedirects = followRedirects && !noImageRedirects && !signedOriginGuard
        var hopCount = 0

        while (true) {
            if (call.isCanceled()) throw InterruptedIOException("HTTPS request cancelled")
            if (deadlineNanos != null && deadlineNanos - System.nanoTime() <= 0L) {
                throw SocketTimeoutException("HTTPS call timeout")
            }
            if (directRouteClosed?.invoke() == true) {
                throw IOException("拷贝直连网络已切换")
            }
            if (directRouteOnly && !useCopyDirect(true, original.tag(SiteRequestTag::class.java)?.siteId, current.url)) {
                throw IOException("拷贝直连请求范围无效")
            }
            val outgoing = applyHopGuards(current, original, currentMethod, jar)
            val sentAtMs = System.currentTimeMillis()
            val response = dispatchSingleHop(call, outgoing, currentBody, readMs, deadlineNanos, allowRedirects)
            val receivedAtMs = System.currentTimeMillis()

            if (jar !== CookieJar.NO_COOKIES) {
                try {
                    val cookies = Cookie.parseAll(outgoing.url, response.headers)
                    if (cookies.isNotEmpty()) jar.saveFromResponse(outgoing.url, cookies)
                } catch (error: Throwable) {
                    response.close()
                    throw error
                }
            }

            if (response.code == 304 && cached != null) {
                val merged = cacheStore?.mergeRevalidated(cached, response.headers) ?: cached.headers
                response.close()
                return cached.toResponse(outgoing, codeOverride = 200, mergedHeaders = merged)
            }

            if (imageRedirectGuard && response.isRedirect) {
                if (noImageRedirects) {
                    response.close()
                    throw IOException("Unexpected redirect for image request")
                }
                val target = response.header("Location")?.let(outgoing.url::resolve)
                if (target != null && outgoing.url.isHttps && !target.isHttps) {
                    response.close()
                    throw IOException("Image redirect downgraded HTTPS to HTTP")
                }
            }

            if (singleExchangeGuard && response.isRedirect) {
                return response
            }

            val isRedirect = response.code in REDIRECT_CODES && response.header("Location") != null
            if (isRedirect && directRouteOnly) {
                val location = response.header("Location").orEmpty()
                val nextUrl = outgoing.url.resolve(location)
                if (nextUrl != null && !useCopyDirect(true, original.tag(SiteRequestTag::class.java)?.siteId, nextUrl)) {
                    response.close()
                    throw IOException("拷贝直连不允许跳转至其他站点")
                }
            }
            if (!isRedirect || !allowRedirects) {
                if (cacheStore != null && cacheStore.isCacheable(outgoing, response.code, response.headers)) {
                    val contentLength = response.header("Content-Length")?.trim()?.toLongOrNull()
                    if (contentLength != null && contentLength > cacheStore.maxEntryBytes) {
                        return response
                    }
                    val bodyBytes = response.body.bytes()
                    cacheStore.put(outgoing, response.code, response.protocol, response.headers, sentAtMs, receivedAtMs, bodyBytes)
                    return response.newBuilder()
                        .body(bodyBytes.toResponseBody(response.body.contentType()))
                        .build()
                }
                return response
            }

            val location = response.header("Location").orEmpty()
            val nextUrl = outgoing.url.resolve(location) ?: return response
            if (!followSslRedirects && outgoing.url.scheme != nextUrl.scheme) {
                return response
            }
            if (outgoing.url.isHttps && !nextUrl.isHttps) {
                response.close()
                throw IOException("Refusing HTTPS to HTTP downgrade redirect")
            }
            if (++hopCount > MAX_REDIRECTS) {
                response.close()
                throw IOException("Too many follow-up requests: $hopCount")
            }
            val code = response.code
            response.close()
            if (currentMethod != "GET" && currentMethod != "HEAD") {
                if (code == 307 || code == 308) {
                    // Keep method & body
                } else {
                    currentMethod = "GET"
                    currentBody = ByteArray(0)
                }
            }
            val nextBuilder = outgoing.newBuilder().url(nextUrl)
            if (currentMethod == "GET" && outgoing.method != "GET") {
                nextBuilder.method("GET", null)
                nextBuilder.removeHeader("Content-Type")
                nextBuilder.removeHeader("Content-Length")
                nextBuilder.removeHeader("Transfer-Encoding")
            }
            if (!sameOrigin(outgoing.url, nextUrl)) {
                CrossHostCredentialGuardInterceptor_HEADERS.forEach(nextBuilder::removeHeader)
                val originalUa = original.header("User-Agent")
                if (originalUa == null) nextBuilder.removeHeader("User-Agent") else nextBuilder.header("User-Agent", originalUa)
            } else if (jar !== CookieJar.NO_COOKIES && original.header("Cookie") == null) {
                nextBuilder.removeHeader("Cookie")
            }
            current = nextBuilder.build()
        }
    }

    private fun applyHopGuards(request: Request, original: Request, method: String, jar: CookieJar): Request {
        val builder = request.newBuilder()
        if (signedOriginGuard) {
            val tag = request.tag(SiteRequestTag::class.java)
            val id = tag?.siteId ?: throw IOException("Missing signed site identity")
            val registry = siteRegistryProvider?.invoke() ?: throw IOException("Missing site registry")
            val catalog = registry.catalog.value
            val descriptor = catalog.identities[id] ?: throw IOException("Unknown signed site identity")
            val siteRequest = tag.siteRequest
            val media = siteRequest == null || siteRequest.kind in setOf(SiteRequestKind.MEDIA, SiteRequestKind.IMAGE)
            if (id !in catalog.signedOrigins || registry.get(id) == null || method !in setOf("GET", "HEAD")) {
                throw IOException("Invalid signed site request")
            }
            try {
                descriptor.requireSignedUrl(request.url.toString(), media)
                listOfNotNull(request.header("Referer"), request.header("Origin"))
                    .forEach { descriptor.requireSignedUrl(it) }
            } catch (invalid: IllegalArgumentException) {
                throw IOException("Origin is not declared by the signed plugin", invalid)
            }
            request.headers.names().filterNot { it.lowercase(Locale.ROOT) in SIGNED_ALLOWED_HEADERS }
                .forEach(builder::removeHeader)
        }
        val tag = original.tag(SiteRequestTag::class.java)
        val siteId = tag?.siteId
        val siteRequest = tag?.siteRequest
        val onOriginalOrigin = sameOrigin(request.url, original.url)
        val registry = siteId?.let { siteRegistryProvider?.invoke() }
        val descriptor = siteId?.let { registry?.get(it)?.descriptor }
        val isolatedReq = siteRequest?.sessionScope == RequestSessionScope.ISOLATED

        if (credentialGuard) {
            val hasCredentials = CrossHostCredentialGuardInterceptor_HEADERS.any { request.header(it) != null }
            val referer = request.header("Referer")
            val safeReferer = if (referer != null && siteRequest?.kind == SiteRequestKind.IMAGE) {
                imageRefererForTarget(referer, request.url)
            } else referer
            val hopHost = request.url.host
            val allowAccountHeaders = if (siteId == null) onOriginalOrigin else {
                hasCredentials && descriptor?.matchesRequestHost(original.url.host) == true &&
                    (descriptor.matchesRequestHost(hopHost) || registry?.findForHost(hopHost)?.id?.accountId == siteId.accountId) &&
                    (isolatedReq || isCurrentEpoch(siteId.accountId, siteRequest?.authEpoch))
            }
            if (hasCredentials && !allowAccountHeaders) {
                CrossHostCredentialGuardInterceptor_HEADERS.forEach(builder::removeHeader)
            }
            if (safeReferer != referer) {
                if (safeReferer == null) builder.removeHeader("Referer") else builder.header("Referer", safeReferer)
            }
            val challengeSite = siteId
            if (challengeSite != null && descriptor != null && onOriginalOrigin && !isolatedReq &&
                descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) &&
                siteRequest?.kind != SiteRequestKind.PROBE && descriptor.matchesMediaHost(hopHost)
            ) {
                val clearance = challengeFor(challengeSite, request.url)
                if (clearance != null) {
                    applyChallengeHeaders(builder, clearance)
                    val explicitCookie = if (allowAccountHeaders) request.header("Cookie") else null
                    val currentCookie = explicitCookie ?: if (jar !== CookieJar.NO_COOKIES) {
                        jar.loadForRequest(request.url)
                            .takeIf { it.isNotEmpty() }
                            ?.joinToString("; ") { "${it.name}=${it.value}" }
                    } else null
                    val merged = mergeChallengeCookie(currentCookie, clearance.clearanceCookie)
                    if (merged != null) builder.header("Cookie", merged)
                }
            }
        }
        val built = builder.build()
        if (jar !== CookieJar.NO_COOKIES && built.header("Cookie") == null) {
            val cookies = jar.loadForRequest(built.url)
            if (cookies.isNotEmpty()) {
                val cookieHeader = cookies.joinToString("; ") { "${it.name}=${it.value}" }
                return built.newBuilder().header("Cookie", cookieHeader).build()
            }
        }
        return built
    }

    internal data class PreparedNativePacket(
        val packet: ByteArray,
        val rootsDer: ByteArray,
        val proxied: Boolean,
    )

    private fun buildNativePacket(
        request: Request,
        body: ByteArray,
        readMs: Int,
        deadlineNanos: Long?,
        allowRedirects: Boolean,
        publicProbe: Boolean = false,
    ): PreparedNativePacket {
        val url = request.url
        val isHttps = url.isHttps
        val selectedProxy = when {
            signedOriginGuard || directRouteOnly || lanMode -> null
            publicProbe -> when (val route = proxy ?: proxySelector.select(url.toUri()).firstOrNull()) {
                null, Proxy.NO_PROXY -> null
                else -> if (route.type() == Proxy.Type.HTTP) route else {
                    throw SiteException.Network("镜像探测不支持当前代理类型", request.tag(SiteRequestTag::class.java)?.siteId)
                }
            }
            proxy != null -> proxy.takeIf { it.type() == Proxy.Type.HTTP }
            else -> proxySelector.select(url.toUri())
                ?.firstOrNull { it.type() == Proxy.Type.HTTP }
        }
        val proxyAddress = selectedProxy?.address() as? InetSocketAddress
        val proxyText = if (proxyAddress != null) {
            val host = proxyAddress.hostString ?: throw IOException("Invalid proxy host")
            if (proxyAddress.port !in 1..65535) throw IOException("Invalid proxy port")
            if (host.contains(':')) "[$host]:${proxyAddress.port}" else "$host:${proxyAddress.port}"
        } else ""
        val addresses = if (proxyText.isNotEmpty()) {
            emptyList()
        } else {
            val resolved = dns.lookup(url.host)
            val filtered = if (signedOriginGuard || publicProbe) resolved.filter(::isPublicAddress) else resolved
            filtered.mapNotNull { it.hostAddress }.ifEmpty { throw UnknownHostException(url.host) }
        }
        val mode = when {
            !isHttps -> {
                if (proxyText.isNotEmpty()) throw IOException("Cleartext HTTP over proxy is disallowed")
                if (!addresses.all(::isLanOrLoopbackAddress)) {
                    throw IOException("Cleartext HTTP is only allowed for loopback/LAN addresses")
                }
                NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP
            }
            signedOriginGuard -> NativeHttpBridge.MODE_SIGNED_ORIGIN_ISOLATED
            lanMode -> NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP
            publicOnly || publicProbe -> NativeHttpBridge.MODE_PUBLIC_HTTPS
            else -> NativeHttpBridge.MODE_SITE_AUTH_HTTPS
        }
        val remainingMs = deadlineNanos?.let {
            val left = TimeUnit.NANOSECONDS.toMillis(it - System.nanoTime())
            if (left <= 0L) throw SocketTimeoutException("HTTPS call timeout")
            left
        } ?: 0L
        val limit = request.tag(NativePublicRead::class.java)?.limit
            ?: request.tag(NativeExternalRead::class.java)?.limit
            ?: request.tag(NativeExternalExchange::class.java)?.limit
            ?: 0
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            fun writeText(value: String) {
                val bytes = value.encodeToByteArray()
                data.writeInt(bytes.size)
                data.write(bytes)
            }
            data.writeInt(mode)
            writeText(url.toString())
            writeText(request.method)
            data.writeInt(connectTimeoutMillis.coerceAtLeast(1))
            data.writeInt(readMs.coerceAtLeast(1))
            data.writeInt(limit.coerceIn(0, MAX_NATIVE_LIMIT))
            data.writeInt(if (allowRedirects) 1 else 0)
            val canRetry = retryOnConnectionFailure && !signedOriginGuard && (request.method == "GET" || request.method == "HEAD")
            data.writeInt(if (canRetry) 1 else 0)
            data.writeLong(NativeHttpBridge.currentGeneration())
            data.writeLong(networkHandle)
            data.writeInt(if (isolated || signedOriginGuard) 1 else 0)
            writeText(proxyText)
            data.writeInt(addresses.size)
            addresses.forEach(::writeText)
            val headerEntries = mutableListOf<Pair<String, String>>()
            for (i in 0 until request.headers.size) {
                val name = request.headers.name(i)
                val lower = name.lowercase(Locale.ROOT)
                if (lower in FORBIDDEN_HOP_HEADERS) continue
                if (lower == "accept-encoding" && !request.headers.value(i).equals("identity", ignoreCase = true)) continue
                headerEntries += name to request.headers.value(i)
            }
            if (body.isNotEmpty() && headerEntries.none { it.first.equals("Content-Type", ignoreCase = true) }) {
                request.body?.contentType()?.toString()?.let { headerEntries += "Content-Type" to it }
            }
            data.writeInt(headerEntries.size)
            headerEntries.forEach { (k, v) ->
                writeText(k)
                writeText(v)
            }
            data.writeInt(remainingMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        }
        val roots = if (isHttps) {
            trustManager?.let(::cachedTrustAnchors) ?: NativeHttpBridge.defaultTrustAnchorsForNative()
        } else {
            NativeHttpBridge.EMPTY_BYTES
        }
        return PreparedNativePacket(out.toByteArray(), roots, proxyText.isNotEmpty())
    }

    internal fun preparePublicProbe(request: Request, timeoutMs: Long): PreparedNativePacket? {
        if (cookieJar !== CookieJar.NO_COOKIES || cache != null || followRedirects || retryOnConnectionFailure ||
            signedOriginGuard || lanMode || directRouteOnly || defaultKind != SiteRequestKind.PROBE
        ) return null
        val policy = request.tag(SiteRequestTag::class.java)?.siteRequest ?: return null
        val (prepared, readMs) = prepareRequestHeaders(request)
        val outgoing = applyHopGuards(prepared, prepared, prepared.method, cookieJar)
        if (!policy.allowsPublicRead(outgoing) || !outgoing.cacheControl.noStore) return null
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(
            timeoutMs.takeIf { it > 0 } ?: callTimeoutMillis.toLong(),
        )
        return buildNativePacket(outgoing, NativeHttpBridge.EMPTY_BYTES, readMs, deadline, false, publicProbe = true)
    }

    /** Executes one public GET and parses its body inside Rust (`op 635`) without copying the body across JNI. */
    internal fun fetchAndParse(
        request: Request,
        parseOp: Int,
        bodyMode: Int = NativeHttpBridge.PIPELINE_BODY_RAW,
        parsePrefix: ByteArray = NativeHttpBridge.EMPTY_BYTES,
        parseSuffix: ByteArray = NativeHttpBridge.EMPTY_BYTES,
        parseArgument: Long = 0L,
        parseLimit: Int = 0,
        parseAscending: Boolean = false,
        maxBodyBytes: Long = -1L,
    ): com.raven.app.core.common.NativeFetchParseResult {
        val (preparedRequest, readMs) = prepareRequestHeaders(request)
        val deadlineNanos = callTimeoutMillis.takeIf { it > 0 }?.let { System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(it.toLong()) }
        val built = buildNativePacket(preparedRequest, NativeHttpBridge.EMPTY_BYTES, readMs, deadlineNanos, followRedirects)
        val result = NativeHttpBridge.fetchAndParse(
            packet = built.packet,
            parseOp = parseOp,
            rootsDer = built.rootsDer,
            bodyMode = bodyMode,
            parsePrefix = parsePrefix,
            parseSuffix = parseSuffix,
            parseArgument = parseArgument,
            parseLimit = parseLimit,
            parseAscending = parseAscending,
            maxBodyBytes = maxBodyBytes,
        )
        if (result.peer.isNotBlank()) peerTracker?.record(result.peer, built.proxied)
        return result
    }

    internal open fun dispatchSingleHop(
        call: RavenHttpCall,
        request: Request,
        body: ByteArray,
        readMs: Int,
        deadlineNanos: Long?,
        allowRedirects: Boolean,
    ): Response {
        val url = request.url
        val built = buildNativePacket(request, body, readMs, deadlineNanos, allowRedirects)
        val handle = NativeHttpBridge.open(built.packet, built.rootsDer, body)
        if (handle <= 0L) {
            throw IOException("Rust HTTPS transport rejected request for ${url.host}")
        }
        call.attachHandle(handle)
        try {
            while (true) {
                if (call.isCanceled()) throw InterruptedIOException("HTTPS request cancelled")
                val event = NativeHttpBridge.next(handle, STREAM_POLL_MS) ?: throw IOException("HTTPS stream closed")
                when (event.firstOrNull()?.toInt() ?: -1) {
                    NativeHttpBridge.EVENT_PENDING -> continue
                    NativeHttpBridge.EVENT_HEAD_V2 -> return decodeHeadV2(handle, call, request, event, built.proxied)
                    NativeHttpBridge.EVENT_DONE -> throw IOException("HTTPS read finished without a response")
                    NativeHttpBridge.EVENT_FAILED -> throw nativeFailure(event.getOrNull(1)?.toInt() ?: NativeHttpBridge.FAILURE_SETUP)
                    else -> throw IOException("Invalid HTTPS stream event")
                }
            }
        } catch (error: Throwable) {
            call.releaseHandle(handle)
            NativeHttpBridge.close(handle)
            throw error
        }
    }

    private fun decodeHeadV2(
        handle: Long,
        call: RavenHttpCall,
        request: Request,
        event: ByteArray,
        proxied: Boolean,
    ): Response {
        if (event.size < 10) throw IOException("Truncated response head")
        val buffer = ByteBuffer.wrap(event, 1, event.size - 1)
        val code = buffer.int
        val h2 = buffer.get().toInt() != 0
        val peerLen = buffer.int
        if (peerLen !in 0..buffer.remaining()) throw IOException("Invalid peer address length")
        val peer = String(event, buffer.position(), peerLen, Charsets.UTF_8)
        buffer.position(buffer.position() + peerLen)
        if (peer.isNotBlank()) peerTracker?.record(peer, proxied)
        val headers = decodeNativeHeaders(buffer)
        val type = headers["Content-Type"]?.toMediaTypeOrNull()
        val encoding = headers["Content-Encoding"]?.trim()
        val length = if (encoding.isNullOrEmpty() || encoding.equals("identity", ignoreCase = true)) {
            headers["Content-Length"]?.trim()?.toLongOrNull()?.takeIf { it >= 0L } ?: -1L
        } else {
            -1L
        }
        return Response.Builder()
            .request(request)
            .protocol(if (h2) Protocol.HTTP_2 else Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .headers(headers)
            .body(RavenHttpBody(call, handle, type, length))
            .build()
    }

    private fun prepareRequestHeaders(original: Request): Pair<Request, Int> {
        val kind = defaultKind ?: original.tag(SiteRequestTag::class.java)?.siteRequest?.kind ?: return original to readTimeoutMillis
        val registry = siteRegistryProvider?.invoke() ?: return original to readTimeoutMillis
        val host = original.url.host
        val tag = original.tag(SiteRequestTag::class.java)
        val plugin = tag?.siteId?.let { registry.record(it) } ?: registry.findForMediaHost(host)
        val descriptor = plugin?.descriptor
        val isolatedReq = tag?.siteRequest?.sessionScope == RequestSessionScope.ISOLATED
        val plan = BrowserHeaders.plan(
            BrowserHeaders.facts(original, descriptor, kind, tag?.siteRequest?.timeoutMs, readTimeoutMillis),
        )
        val builder = original.newBuilder()
        plan.applyDefaults(builder, original, descriptor)
        if (plugin != null && descriptor != null) {
            val isExplicitSiteTag = tag?.siteId == plugin.id
            if (!isolatedReq && (descriptor.matchesMediaHost(host) || isExplicitSiteTag)) {
                val siteReq = tag?.siteRequest ?: SiteHttpRequest(
                    url = original.url.toString(),
                    siteId = plugin.id,
                    method = SiteHttpMethod.entries.firstOrNull { it.name == original.method } ?: SiteHttpMethod.GET,
                    kind = kind,
                )
                val allowAuthCredentials = isExplicitSiteTag && descriptor.matchesRequestHost(host) &&
                    kind != SiteRequestKind.PROBE &&
                    (kind != SiteRequestKind.IMAGE || plugin.authProvider.requiresAuthGate)
                val decorated = try {
                    plugin.authProvider.decorateRequestHeaders(siteReq, host)
                } catch (e: SiteAuthCancelledException) {
                    throw e
                } catch (e: SiteException.Cancelled) {
                    throw SiteAuthCancelledException(e.message.orEmpty(), siteId = e.siteId ?: plugin.id)
                } catch (e: SiteException) {
                    throw IOException(e.message.orEmpty(), e)
                }
                for ((name, value) in decorated) {
                    if (CrossHostCredentialGuardInterceptor.isCredentialHeader(name) && !allowAuthCredentials) continue
                    if (original.header(name) == null) builder.header(name, value)
                }
            }
            if (plan.mediaHook && (kind == SiteRequestKind.MEDIA || kind == SiteRequestKind.IMAGE)) {
                for ((name, value) in plugin.mediaTransportHook.extraMediaHeaders(original.url.toString())) {
                    if (CrossHostCredentialGuardInterceptor.isCredentialHeader(name)) continue
                    if (original.header(name) == null) builder.header(name, value)
                }
            }
        }
        plan.applyShape(builder, original)
        val readMs = if (plan.readTimeout > 0) plan.readTimeout else readTimeoutMillis
        return builder.build() to readMs
    }

    private fun maybeUnwrapImage(request: Request, response: Response): Response {
        if (!unwrapImages || !request.method.equals("GET", ignoreCase = true) || !response.isSuccessful) {
            return response
        }
        val registry = siteRegistryProvider?.invoke() ?: return response
        val tag = request.tag(SiteRequestTag::class.java)
        val plugin = tag?.siteId?.let { registry.get(it) } ?: registry.findForMediaHost(request.url.host) ?: return response
        val hook = plugin.mediaTransportHook
        val urlString = request.url.toString()
        if (!hook.requiresFullResponseUnwrap(urlString)) return response
        val body = response.body
        if (body.contentLength() > MAX_IMAGE_UNWRAP_BYTES) return response
        val originalType = body.contentType()
        val raw = readBoundedBytes(body, MAX_IMAGE_UNWRAP_BYTES)
        val unwrapped = hook.unwrapMediaBytes(urlString, raw)
        return if (unwrapped != null) {
            response.newBuilder()
                .removeHeader("Content-Length")
                .removeHeader("Content-Encoding")
                .header("Content-Type", unwrapped.contentType)
                .body(unwrapped.bytes.toResponseBody(unwrapped.contentType.toMediaTypeOrNull() ?: originalType))
                .build()
        } else {
            response.newBuilder()
                .body(raw.toResponseBody(originalType))
                .build()
        }
    }

    private fun captureAccountScope(request: Request): SiteCookieEpochScope.Account? {
        val tag = request.tag(SiteRequestTag::class.java) ?: return null
        val siteRequest = tag.siteRequest
        if (siteRequest?.sessionScope == RequestSessionScope.ISOLATED ||
            siteRequest?.allowCookies == false || siteRequest?.kind == SiteRequestKind.PROBE
        ) return null
        val siteId = tag.siteId ?: return null
        val plugin = siteRegistryProvider?.invoke()?.get(siteId) ?: return null
        if (!plugin.descriptor.matchesRequestHost(request.url.host)) return null
        val accountId = siteId.accountId
        val epoch = siteRequest?.authEpoch
            ?: runCatching { sessionStoreProvider?.invoke()?.authEpoch(accountId) }.getOrNull()
            ?: return null
        return SiteCookieEpochScope.Account(accountId, epoch)
    }

    private fun isCurrentEpoch(accountId: SiteId, requestEpoch: Long?): Boolean {
        val epoch = requestEpoch ?: SiteCookieEpochScope.epochFor(accountId) ?: return true
        return runCatching { sessionStoreProvider?.invoke()?.authEpoch(accountId) }.getOrNull() == epoch
    }

    private fun challengeFor(siteId: SiteId, target: HttpUrl): ChallengeSession? {
        if (!target.isHttps) return null
        val session = sessionStoreProvider?.invoke()?.getChallengeSession(siteId)?.takeIf { it.isValid() } ?: return null
        val issuer = session.issuingOrigin?.toHttpUrlOrNull() ?: return null
        return session.takeIf {
            sameOrigin(issuer, target) && issuer.encodedPath == "/" && issuer.encodedQuery == null &&
                issuer.fragment == null && issuer.username.isEmpty() && issuer.password.isEmpty()
        }
    }

    private fun mergeChallengeCookie(existing: String?, clearance: String?): String? {
        if (existing == null && clearance == null) return null
        return buildString {
            existing?.splitToSequence(';')?.forEach { segment ->
                val pair = segment.trim()
                if (pair.isNotEmpty() && !pair.substringBefore('=').trim().equals(ChallengeSession.COOKIE_NAME, true)) {
                    if (isNotEmpty()) append("; ")
                    append(pair)
                }
            }
            if (clearance != null) {
                if (isNotEmpty()) append("; ")
                append(ChallengeSession.COOKIE_NAME).append('=').append(clearance)
            }
        }.ifEmpty { null }
    }

    private fun serializeBody(request: Request): ByteArray {
        val body = request.body ?: return ByteArray(0)
        val length = body.contentLength()
        if (length > MAX_NATIVE_LIMIT) throw IOException("Request body exceeds $MAX_NATIVE_LIMIT bytes")
        val buffer = Buffer()
        body.writeTo(buffer)
        if (buffer.size > MAX_NATIVE_LIMIT) throw IOException("Request body exceeds $MAX_NATIVE_LIMIT bytes")
        return buffer.readByteArray()
    }

    companion object {
        private const val MAX_REDIRECTS: Int = 20
        private const val MAX_NATIVE_LIMIT: Int = 32 * 1024 * 1024
        private const val MAX_IMAGE_UNWRAP_BYTES: Long = 32L * 1024L * 1024L
        private const val STREAM_POLL_MS: Int = 50
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
        private val SIGNED_ALLOWED_HEADERS = setOf("accept", "accept-language", "user-agent", "referer", "origin", "range")
        private val FORBIDDEN_HOP_HEADERS = setOf(
            "host", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "content-length",
        )
        private val CrossHostCredentialGuardInterceptor_HEADERS = listOf(
            "Authorization", "Cookie", "Proxy-Authorization",
            "X-Auth-Token", "X-Api-Key", "X-Access-Token", "X-Csrf-Token",
        )
        internal val NO_PROXY_SELECTOR: ProxySelector = object : ProxySelector() {
            override fun select(uri: java.net.URI?): MutableList<Proxy> = mutableListOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: IOException?) = Unit
        }

        internal const val CORE_DISPATCH_THREADS: Int = 8
        internal const val MAX_DISPATCH_THREADS: Int = 64
        internal const val MAX_DISPATCH_PER_HOST: Int = 8
        private const val DISPATCH_KEEP_ALIVE_SECONDS: Long = 60L

        private val customTrustAnchorCache = WeakHashMap<X509TrustManager, ByteArray>()

        private fun cachedTrustAnchors(trustManager: X509TrustManager): ByteArray {
            synchronized(customTrustAnchorCache) {
                customTrustAnchorCache[trustManager]?.let { return it }
            }
            val encoded = NativeHttpBridge.encodeTrustAnchors(trustManager)
            synchronized(customTrustAnchorCache) {
                return customTrustAnchorCache.getOrPut(trustManager) { encoded }
            }
        }

        private class ElasticDispatchQueue : LinkedBlockingQueue<Runnable>() {
            @Volatile
            var executor: ThreadPoolExecutor? = null

            override fun offer(e: Runnable): Boolean {
                val pool = executor ?: return super.offer(e)
                if (pool.poolSize < pool.maximumPoolSize && pool.activeCount >= pool.poolSize) {
                    return false
                }
                return super.offer(e)
            }

            fun forceEnqueue(e: Runnable): Boolean = super.offer(e)
        }

        private class QueuedDispatch(
            val hosts: Set<String>,
            val task: () -> Unit,
        )

        private val dispatchThreadSeq = AtomicInteger(0)

        internal val dispatchExecutor: ThreadPoolExecutor = ElasticDispatchQueue().let { queue ->
            ThreadPoolExecutor(
                CORE_DISPATCH_THREADS,
                MAX_DISPATCH_THREADS,
                DISPATCH_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                queue,
                ThreadFactory { task ->
                    Thread(task, "raven-http-dispatch-${dispatchThreadSeq.incrementAndGet()}").apply {
                        isDaemon = true
                    }
                },
                { task, _ ->
                    if (!queue.forceEnqueue(task)) {
                        throw RejectedExecutionException("HTTP dispatch queue rejected task")
                    }
                },
            ).apply {
                allowCoreThreadTimeOut(true)
                queue.executor = this
            }
        }

        private val dispatchLock = Any()
        private val readyDispatches = ArrayDeque<QueuedDispatch>()
        private val runningByHost = HashMap<String, Int>()
        private var runningDispatches: Int = 0

        internal fun submitDispatch(host: String, task: () -> Unit) =
            submitDispatch(setOf(host.lowercase(Locale.ROOT)), task)

        // A native probe may switch origin without another host callback.
        // Keep one dispatcher slot and reserve capacity for each candidate.
        internal fun submitDispatch(hosts: Set<String>, task: () -> Unit) {
            val toStart = synchronized(dispatchLock) {
                readyDispatches.addLast(QueuedDispatch(hosts, task))
                pollNextEligibleLocked()
            }
            if (toStart != null) {
                dispatchExecutor.execute { drainDispatchWorker(toStart) }
            }
        }

        private fun drainDispatchWorker(initial: QueuedDispatch) {
            var current: QueuedDispatch? = initial
            while (current != null) {
                val item = current
                try {
                    item.task()
                } finally {
                    current = synchronized(dispatchLock) {
                        runningDispatches--
                        item.hosts.forEach(::finishHostLocked)
                        pollNextEligibleLocked()
                    }
                }
            }
        }

        private fun pollNextEligibleLocked(): QueuedDispatch? {
            if (runningDispatches >= MAX_DISPATCH_THREADS || readyDispatches.isEmpty()) return null
            val iterator = readyDispatches.iterator()
            while (iterator.hasNext()) {
                val candidate = iterator.next()
                if (candidate.hosts.all { (runningByHost[it] ?: 0) < MAX_DISPATCH_PER_HOST }) {
                    iterator.remove()
                    runningDispatches++
                    candidate.hosts.forEach { runningByHost[it] = (runningByHost[it] ?: 0) + 1 }
                    return candidate
                }
            }
            return null
        }

        private fun finishHostLocked(host: String) {
            val count = runningByHost[host] ?: return
            if (count <= 1) runningByHost.remove(host) else runningByHost[host] = count - 1
        }

        private val activeCalls = ConcurrentHashMap.newKeySet<RavenHttpCall>()
        internal val activeProbes = ConcurrentHashMap.newKeySet<NativeHttpBridge.MirrorCall>()

        fun cancelAll() {
            activeCalls.forEach { it.cancel() }
            activeProbes.forEach { it.cancel() }
        }

        internal fun register(call: RavenHttpCall) {
            activeCalls.add(call)
        }

        internal fun unregister(call: RavenHttpCall) {
            activeCalls.remove(call)
        }
    }
}

internal fun decodeNativeHeaders(buffer: ByteBuffer): Headers {
    fun field(): String {
        if (buffer.remaining() < Int.SIZE_BYTES) throw IOException("Truncated response headers")
        val length = buffer.int
        if (length !in 0..buffer.remaining()) throw IOException("Invalid response header length")
        val value = String(buffer.array(), buffer.arrayOffset() + buffer.position(), length, Charsets.UTF_8)
        buffer.position(buffer.position() + length)
        return value
    }
    val headers = Headers.Builder()
    while (buffer.hasRemaining()) headers.addUnsafeNonAscii(field(), field())
    return headers.build()
}

private const val STREAM_READ_POLL_MS: Int = 50
private const val STREAM_READ_BUFFER_BYTES: Int = 64 * 1024

private fun isLanOrLoopbackAddress(raw: String): Boolean {
    val addr = runCatching { InetAddress.getByName(raw) }.getOrNull() ?: return false
    if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
    val bytes = addr.address
    if (bytes.size == 16) {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return (first and 0xfe) == 0xfc || (first == 0xfe && (second and 0xc0) == 0x80)
    }
    return false
}

/** One cancellable execution handle backed by a Rust `NativeHttpBridge` stream. */
class RavenHttpCall internal constructor(
    private val client: RavenHttpClient,
    val originalRequest: Request,
    initialTimeoutMs: Long?,
) {
    private val canceled = AtomicBoolean(false)
    private val executed = AtomicBoolean(false)
    private val activeHandle = AtomicLong(0L)
    @Volatile
    private var timeoutMs: Long = initialTimeoutMs ?: 0L

    fun setTimeout(ms: Long) {
        timeoutMs = ms.coerceAtLeast(0L)
    }

    internal fun effectiveTimeoutMs(defaultMs: Int): Long =
        timeoutMs.takeIf { it > 0L } ?: defaultMs.toLong()

    internal fun attachHandle(handle: Long) {
        activeHandle.set(handle)
        if (canceled.get()) NativeHttpBridge.close(handle)
    }

    internal fun releaseHandle(handle: Long) {
        activeHandle.compareAndSet(handle, 0L)
    }

    fun isCanceled(): Boolean = canceled.get()

    fun cancel() {
        if (canceled.compareAndSet(false, true)) {
            val handle = activeHandle.getAndSet(0L)
            if (handle > 0L) NativeHttpBridge.close(handle)
        }
    }

    fun execute(): Response {
        check(executed.compareAndSet(false, true)) { "Already Executed" }
        RavenHttpClient.register(this)
        try {
            return client.executeCall(this)
        } finally {
            RavenHttpClient.unregister(this)
        }
    }

    fun enqueue(callback: RavenHttpCallback) {
        check(executed.compareAndSet(false, true)) { "Already Executed" }
        RavenHttpClient.register(this)
        RavenHttpClient.submitDispatch(originalRequest.url.host) {
            try {
                if (canceled.get()) {
                    callback.onFailure(this, InterruptedIOException("HTTPS request cancelled"))
                    return@submitDispatch
                }
                val response = client.executeCall(this)
                callback.onResponse(this, response)
            } catch (e: IOException) {
                callback.onFailure(this, e)
            } catch (e: Throwable) {
                callback.onFailure(this, IOException(e.message ?: e.javaClass.simpleName, e))
            } finally {
                RavenHttpClient.unregister(this)
            }
        }
    }
}

/** An Android unwrap or an upstream that ignored Range may already have consumed bytes. */
fun ResponseBody.drainToCast(requestId: Long): Boolean =
    this is RavenHttpBody && drainCastStream(requestId)

internal class RavenHttpBody(
    private val call: RavenHttpCall,
    private val handle: Long,
    private val type: MediaType?,
    private val length: Long,
) : ResponseBody(), NativeDrainableResponseBody {
    private val stream = RustStreamSource()
    private val buffered = stream.buffer()
    private val handleClosed = AtomicBoolean(false)
    private val drainStarted = AtomicBoolean(false)

    override fun contentType(): MediaType? = type
    override fun contentLength(): Long = length
    override fun source(): BufferedSource = buffered

    override val canDrainDirectly: Boolean
        get() = !stream.started && !stream.closed && !drainStarted.get()

    fun drainCastStream(requestId: Long): Boolean {
        if (!canDrainDirectly) return false
        return consumeNative { handle ->
            val result = RustParsers.request(824, {
                long(requestId)
                long(handle)
            }) { flag() }
            if (result == null) throw IOException("Native cast drain unavailable")
            true
        }
    }

    fun <T> consumeNative(consume: (Long) -> T): T {
        check(canDrainDirectly && drainStarted.compareAndSet(false, true))
        return try {
            consume(handle)
        } finally {
            closeNativeHandle()
        }
    }

    fun parsePublicStream(parser: PublicStreamParser, maxBytes: Long): ByteArray =
        consumeNative { parser.consume(it, maxBytes) }

    override fun drainToFile(
        tempFile: File,
        maxBytes: Long,
        expectedBytes: Long?,
        computeSha256: Boolean,
        allowEmpty: Boolean,
        imageKey: ByteArray?,
        offlineDownload: Boolean,
    ): NativeFileDrainResult {
        check(canDrainDirectly) { "Response body has already been consumed" }
        check(drainStarted.compareAndSet(false, true)) { "Response body drain already started" }
        try {
            return NativeHttpBridge.drainToFile(
                handle = handle,
                tempPath = tempFile.absolutePath,
                maxBytes = maxBytes,
                expectedBytes = expectedBytes,
                computeSha256 = computeSha256,
                allowEmpty = allowEmpty,
                imageKey = imageKey,
                offlineDownload = offlineDownload,
            )
        } finally {
            closeNativeHandle()
        }
    }

    override fun cancelNativeDrain() {
        closeNativeHandle()
    }

    private fun closeNativeHandle() {
        if (handleClosed.compareAndSet(false, true)) {
            call.releaseHandle(handle)
            NativeHttpBridge.close(handle)
        }
    }

    override fun close() {
        buffered.close()
    }

    private inner class RustStreamSource : Source {
        private val buffer = ByteArray(STREAM_READ_BUFFER_BYTES)
        @Volatile
        var started = false
        @Volatile
        var closed = false
        private var finished = false

        override fun timeout(): Timeout = Timeout.NONE

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (closed) throw IllegalStateException("closed")
            require(byteCount >= 0L) { "byteCount < 0: $byteCount" }
            if (byteCount == 0L) return 0L
            started = true
            if (call.isCanceled()) {
                finishAndClose()
                throw InterruptedIOException("HTTPS request cancelled")
            }
            while (true) {
                if (finished) return -1L
                val want = minOf(byteCount, buffer.size.toLong()).toInt()
                val read = NativeHttpBridge.readInto(handle, buffer, 0, want, STREAM_READ_POLL_MS)
                when {
                    read > 0 -> {
                        sink.write(buffer, 0, read)
                        return read.toLong()
                    }
                    read == 0 -> {
                        finished = true
                        closeNativeHandle()
                        return -1L
                    }
                    read == -1 -> if (call.isCanceled()) {
                        finishAndClose()
                        throw InterruptedIOException("HTTPS request cancelled")
                    }
                    read == -2 -> {
                        val cancelled = call.isCanceled()
                        finishAndClose()
                        if (cancelled) throw InterruptedIOException("HTTPS request cancelled")
                        throw IOException("HTTPS stream closed")
                    }
                    else -> {
                        finished = true
                        closeNativeHandle()
                        throw nativeFailure(-10 - read)
                    }
                }
            }
        }

        private fun finishAndClose() {
            if (!finished) {
                finished = true
                closeNativeHandle()
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            finishAndClose()
        }
    }
}
