package com.raven.app.tools.sitecanary

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class CanaryWireRequest(
    val url: HttpUrl,
    val method: SiteHttpMethod,
    val headers: Map<String, String>,
    val body: ByteArray,
    val contentType: String?,
    val timeoutMs: Long,
    val readTimeoutMs: Long,
)

internal data class CanaryWireResponse(
    val code: Int,
    val headers: Map<String, List<String>>,
    val body: ByteArray,
)

internal fun interface CanaryTransport {
    suspend fun send(request: CanaryWireRequest): CanaryWireResponse
}

internal fun canaryClient(localProxyPort: Int? = null): CanaryTransport {
    val proxy = localProxyPort?.let {
        require(it in 1..65535)
        "127.0.0.1:$it"
    } ?: ""
    return CanaryTransport { req ->
        val ctx = currentCoroutineContext()
        withContext(Dispatchers.IO) {
            ctx.ensureActive()
            val addresses = if (proxy.isNotEmpty()) {
                emptyList()
            } else {
                InetAddress.getAllByName(req.url.host)
                    .filter(::isPublicAddress)
                    .map { it.hostAddress ?: throw UnknownHostException() }
                    .ifEmpty { throw UnknownHostException() }
            }
            val headers = LinkedHashMap(req.headers)
            if (req.body.isNotEmpty() && !req.contentType.isNullOrBlank() &&
                headers.keys.none { it.equals("Content-Type", ignoreCase = true) }
            ) {
                headers["Content-Type"] = req.contentType
            }
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { data ->
                fun writeText(value: String) {
                    val bytes = value.encodeToByteArray()
                    data.writeInt(bytes.size)
                    data.write(bytes)
                }
                data.writeInt(NativeHttpBridge.MODE_SITE_AUTH_HTTPS)
                writeText(req.url.toString())
                writeText(req.method.name)
                data.writeInt(req.timeoutMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
                data.writeInt(req.readTimeoutMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
                data.writeInt(MAX_BODY_BYTES.toInt())
                data.writeInt(0) // follow handled manually per hop
                data.writeInt(0) // retry disabled
                data.writeLong(NativeHttpBridge.currentGeneration())
                data.writeLong(0L) // no Android network handle on JVM
                data.writeInt(0) // not signed-origin isolated
                writeText(proxy)
                data.writeInt(addresses.size)
                addresses.forEach(::writeText)
                data.writeInt(headers.size)
                headers.forEach { (k, v) ->
                    writeText(k)
                    writeText(v)
                }
                data.writeInt(req.timeoutMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
            }
            val roots = NativeHttpBridge.defaultTrustAnchorsForNative()
            val handle = NativeHttpBridge.open(out.toByteArray(), roots, req.body)
            if (handle <= 0L) throw IOException("Native canary transport rejected request")
            try {
                var code = 0
                var responseHeaders: Map<String, List<String>> = emptyMap()
                var headSeen = false
                val bodyOut = ByteArrayOutputStream()
                while (true) {
                    ctx.ensureActive()
                    val event = NativeHttpBridge.next(handle, 50) ?: throw IOException("Native canary stream closed")
                    when (event.firstOrNull()?.toInt() ?: -1) {
                        NativeHttpBridge.EVENT_PENDING -> continue
                        NativeHttpBridge.EVENT_HEAD_V2 -> {
                            val parsed = decodeHeadV2(event)
                            code = parsed.first
                            responseHeaders = parsed.second
                            val rawType = responseHeaders.entries
                                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                                ?.value?.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
                            if (rawType.startsWith("image/") || rawType.startsWith("video/") || rawType.startsWith("audio/")) {
                                throw IOException("Unexpected media response")
                            }
                            headSeen = true
                        }
                        NativeHttpBridge.EVENT_CHUNK -> {
                            if (!headSeen) throw IOException("Unexpected chunk before head")
                            val chunkSize = event.size - 1
                            if (bodyOut.size() + chunkSize > MAX_BODY_BYTES) {
                                throw IOException("Response exceeds the canary byte limit")
                            }
                            bodyOut.write(event, 1, chunkSize)
                        }
                        NativeHttpBridge.EVENT_DONE -> {
                            if (!headSeen) throw IOException("Native canary read finished without a response")
                            return@withContext CanaryWireResponse(code, responseHeaders, bodyOut.toByteArray())
                        }
                        NativeHttpBridge.EVENT_FAILED -> {
                            val reason = event.getOrNull(1)?.toInt() ?: NativeHttpBridge.FAILURE_SETUP
                            throw mapNativeFailure(reason)
                        }
                        else -> throw IOException("Invalid native canary stream event")
                    }
                }
                error("unreachable")
            } catch (ce: CancellationException) {
                NativeHttpBridge.close(handle)
                throw ce
            } catch (error: Throwable) {
                NativeHttpBridge.close(handle)
                throw error
            }
        }
    }
}

internal fun decodeHeadV2(event: ByteArray): Pair<Int, Map<String, List<String>>> {
    if (event.size < 10) throw IOException("Truncated response head")
    val buffer = ByteBuffer.wrap(event, 1, event.size - 1)
    val code = buffer.int
    buffer.get() // h2 flag
    val peerLen = buffer.int
    if (peerLen !in 0..buffer.remaining()) throw IOException("Invalid peer length")
    buffer.position(buffer.position() + peerLen)
    val headers = LinkedHashMap<String, MutableList<String>>()
    while (buffer.hasRemaining()) {
        if (buffer.remaining() < Int.SIZE_BYTES) throw IOException("Truncated response headers")
        val kLen = buffer.int
        if (kLen !in 0..buffer.remaining()) throw IOException("Invalid header key length")
        val key = String(event, buffer.position(), kLen, Charsets.UTF_8)
        buffer.position(buffer.position() + kLen)
        if (buffer.remaining() < Int.SIZE_BYTES) throw IOException("Truncated response header value")
        val vLen = buffer.int
        if (vLen !in 0..buffer.remaining()) throw IOException("Invalid header value length")
        val value = String(event, buffer.position(), vLen, Charsets.UTF_8)
        buffer.position(buffer.position() + vLen)
        headers.getOrPut(key) { mutableListOf() }.add(value)
    }
    return code to headers
}

internal fun mapNativeFailure(code: Int): IOException = when (code) {
    NativeHttpBridge.FAILURE_TIMEOUT -> java.net.SocketTimeoutException("HTTPS read timeout")
    NativeHttpBridge.FAILURE_CANCELLED -> InterruptedIOException("HTTPS request cancelled")
    NativeHttpBridge.FAILURE_LIMIT -> IOException("Response exceeds the canary byte limit")
    NativeHttpBridge.FAILURE_TLS -> SSLException("HTTPS TLS handshake failed")
    else -> IOException("HTTPS transport failed")
}

/** Per-call timeout; the fuzzy comparison raises it so slow sites are not counted as empty. */
private fun requestTimeoutMs(): Long =
    System.getProperty("raven.canary.requestTimeoutMs")?.toLongOrNull() ?: REQUEST_TIMEOUT_MS

private const val REQUEST_TIMEOUT_MS = 10_000L
private const val MAX_PAGE_TIMEOUT_MS = 40_000L
private const val MAX_BODY_BYTES = 8L * 1024L * 1024L

internal class CanaryHttpClient(
    private val transport: CanaryTransport = canaryClient(),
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
            } catch (ce: CancellationException) {
                throw ce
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
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = profile.userAgent
        headers["Accept"] = if (request.kind == SiteRequestKind.API) "*/*" else HTML_ACCEPT
        if (sameHost) {
            if (profile.referer.isNotBlank()) headers["Referer"] = profile.referer
            for ((name, value) in request.headers) {
                if (name.lowercase(Locale.ROOT) in PUBLIC_HEADERS) headers[name] = value
            }
        }
        request.rangeHeader?.let { headers["Range"] = it }
        val body = when (method) {
            SiteHttpMethod.GET, SiteHttpMethod.HEAD -> ByteArray(0)
            SiteHttpMethod.PUT, SiteHttpMethod.DELETE -> error("Canary does not write accounts")
            SiteHttpMethod.POST -> request.body ?: ByteArray(0)
        }
        val cap = if (request.kind == SiteRequestKind.PAGE) MAX_PAGE_TIMEOUT_MS else REQUEST_TIMEOUT_MS
        val timeout = request.timeoutMs?.takeIf { it > 0L }?.coerceAtMost(cap) ?: requestTimeoutMs()
        val wire = transport.send(
            CanaryWireRequest(
                url = url,
                method = method,
                headers = headers,
                body = body,
                contentType = request.contentType,
                timeoutMs = timeout,
                readTimeoutMs = MAX_PAGE_TIMEOUT_MS,
            ),
        )
        trace.record(url.host, wire.code)
        val redirect = request.followRedirects && wire.code in REDIRECT_CODES
        return SiteHttpResponse(
            code = wire.code,
            finalUrl = url.toString(),
            headers = wire.headers.filterKeys { name -> !name.equals("Set-Cookie", ignoreCase = true) },
            body = if (redirect) ByteArray(0) else wire.body,
        )
    }

    override fun close() = Unit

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

internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    return if (bytes.size == 4) first in 1..223 && !(first == 100 && second in 64..127)
    else first in 0x20..0x3f
}
