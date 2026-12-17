package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal fun canaryClient(localProxyPort: Int? = null): OkHttpClient {
    val proxy = localProxyPort?.let {
        require(it in 1..65535)
        Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", it))
    } ?: Proxy.NO_PROXY
    return OkHttpClient.Builder()
        .proxy(proxy)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).filter(::isPublicAddress).ifEmpty { throw UnknownHostException() }
        })
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .readTimeout(MAX_PAGE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .connectTimeout(requestTimeoutMs(), TimeUnit.MILLISECONDS)
        .callTimeout(requestTimeoutMs(), TimeUnit.MILLISECONDS)
        .build()
}

/** Per-call timeout; the fuzzy comparison raises it so slow sites are not counted as empty. */
private fun requestTimeoutMs(): Long =
    System.getProperty("raven.canary.requestTimeoutMs")?.toLongOrNull() ?: REQUEST_TIMEOUT_MS

private const val REQUEST_TIMEOUT_MS = 10_000L
private const val MAX_PAGE_TIMEOUT_MS = 40_000L

internal class CanaryHttpClient(
    private val client: OkHttpClient = canaryClient(),
) : HttpClientAdapter, AutoCloseable {
    private val hosts = ConcurrentHashMap<String, HostGate>()

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        val trace = checkNotNull(currentCoroutineContext()[ProbeTrace]) { "Canary request must be part of a probe" }
        if (request.kind == SiteRequestKind.MEDIA || request.kind == SiteRequestKind.IMAGE) {
            throw SiteException.Unsupported("Canary only fetches page and API data", trace.descriptor.id)
        }
        var url = request.url.toHttpUrlOrNull()
            ?: throw SiteException.ParseError("Invalid probe URL", trace.descriptor.id)
        val initialHost = url.host
        var method = request.method

        for (hop in 0..MAX_REDIRECTS) {
            requireAllowedUrl(url, trace)
            trace.reserveRequest()
            val gate = hosts.computeIfAbsent(url.host) { HostGate() }
            gate.pace(trace.descriptor.networkProfile.pageIntervalMs.coerceAtLeast(MIN_INTERVAL_MS))
            val response = try {
                fetch(request, url, method, trace, sameHost = url.host == initialHost)
            } catch (error: SSLException) {
                throw SiteException.TlsError("TLS failure", trace.descriptor.id, error)
            } catch (error: IOException) {
                throw SiteException.Network("Request failed", trace.descriptor.id, error)
            }
            if (response.code == 429) gate.penalize(response.retryAfterSeconds)
            if (!request.followRedirects || response.code !in REDIRECT_CODES) return response
            val target = response.header("Location")?.let(url::resolve) ?: return response
            if (method == SiteHttpMethod.POST) {
                if (response.code == 307 || response.code == 308) return response
                method = SiteHttpMethod.GET
            }
            url = target
        }
        throw SiteException.Network("Canary redirect limit reached", trace.descriptor.id)
    }

    private fun requireAllowedUrl(url: HttpUrl, trace: ProbeTrace) {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            !trace.descriptor.matchesMediaHost(url.host)
        ) {
            throw SiteException.Forbidden(message = "Canary request outside the site's HTTPS hosts", siteId = trace.descriptor.id)
        }
    }

    private suspend fun fetch(
        request: SiteHttpRequest,
        url: HttpUrl,
        method: SiteHttpMethod,
        trace: ProbeTrace,
        sameHost: Boolean,
    ): SiteHttpResponse {
        val profile = trace.descriptor.networkProfile
        val outgoing = Request.Builder().url(url)
            .header("User-Agent", profile.userAgent)
            .header("Accept", if (request.kind == SiteRequestKind.API) "*/*" else HTML_ACCEPT)
        if (sameHost) {
            if (profile.referer.isNotBlank()) outgoing.header("Referer", profile.referer)
            for ((name, value) in request.headers) {
                if (name.lowercase(Locale.ROOT) in PUBLIC_HEADERS) outgoing.header(name, value)
            }
        }
        request.rangeHeader?.let { outgoing.header("Range", it) }
        when (method) {
            SiteHttpMethod.GET -> outgoing.get()
            SiteHttpMethod.HEAD -> outgoing.head()
            SiteHttpMethod.PUT, SiteHttpMethod.DELETE -> error("Canary does not write accounts")
            SiteHttpMethod.POST -> outgoing.post(
                (request.body ?: ByteArray(0)).toRequestBody(request.contentType?.toMediaTypeOrNull()),
            )
        }

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(outgoing.build())
            request.timeoutMs?.takeIf { it > 0L }?.let {
                val cap = if (request.kind == SiteRequestKind.PAGE) MAX_PAGE_TIMEOUT_MS else REQUEST_TIMEOUT_MS
                call.timeout().timeout(it.coerceAtMost(cap), TimeUnit.MILLISECONDS)
            }
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (!continuation.isActive) return
                            trace.record(url.host, response.code)
                            val redirect = request.followRedirects && response.code in REDIRECT_CODES
                            SiteHttpResponse(
                                code = response.code,
                                finalUrl = url.toString(),
                                headers = response.headers.toMultimap().filterKeys { name ->
                                    !name.equals("Set-Cookie", ignoreCase = true)
                                },
                                body = if (redirect) ByteArray(0) else readBody(response),
                            )
                        }
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                        return
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun readBody(response: Response): ByteArray {
        val body = response.body
        val type = body.contentType()?.type
        if (type == "image" || type == "video" || type == "audio") {
            throw IOException("Unexpected media response")
        }
        val source = body.source()
        if (body.contentLength() > MAX_BODY_BYTES || source.request(MAX_BODY_BYTES + 1)) {
            throw IOException("Response exceeds the canary byte limit")
        }
        return source.readByteArray()
    }

    override fun close() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    private class HostGate {
        private val mutex = Mutex()
        private var nextStartMs: Long? = null

        suspend fun pace(intervalMs: Long) = mutex.withLock {
            val now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
            val next = maxOf(now, nextStartMs ?: now)
            delay(next - now)
            nextStartMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) + intervalMs
        }

        suspend fun penalize(retryAfterSeconds: Long?) = mutex.withLock {
            val now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
            val cooldown = (retryAfterSeconds ?: 5L).coerceIn(1L, 900L) * 1_000L
            nextStartMs = maxOf(now + cooldown, nextStartMs ?: now)
        }
    }

    private companion object {
        private const val MIN_INTERVAL_MS = 500L
        private const val MAX_BODY_BYTES = 8L * 1024L * 1024L
        private const val MAX_REDIRECTS = 4
        private const val HTML_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val PUBLIC_HEADERS = setOf(
            "accept", "accept-language", "cache-control", "origin", "referer", "user-agent",
            "x-requested-with", "x-site", "x-version",
            // Anonymous Copy Manga and Hotmanga client metadata. Device values are generated in memory by the plugin.
            "source", "version", "versioncode", "platform", "region", "webp", "dt",
            "device", "deviceinfo", "pseudoid", "umstring", "x-auth-timestamp", "x-auth-signature",
        )
    }
}

private fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    return if (bytes.size == 4) first in 1..223 && !(first == 100 && second in 64..127)
    else first in 0x20..0x3f
}
