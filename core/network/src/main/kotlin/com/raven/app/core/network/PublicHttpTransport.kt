package com.raven.app.core.network

import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.cert.CertificateEncodingException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSink
import okio.Source
import okio.Timeout
import okio.buffer

/** Media and image adapters can opt into public reads only. */
class NativePublicRead internal constructor(val limit: Int, internal val siteExchange: Boolean) {
    constructor(limit: Int) : this(limit, siteExchange = false)
}

internal val SiteRequestKind.allowsNativeRange: Boolean
    get() = this == SiteRequestKind.IMAGE || this == SiteRequestKind.MEDIA

private val publicKinds = setOf(
    SiteRequestKind.PAGE,
    SiteRequestKind.API,
    SiteRequestKind.PROBE,
    SiteRequestKind.IMAGE,
    SiteRequestKind.MEDIA,
)

internal fun SiteHttpRequest.allowsPublicRead(request: Request): Boolean =
    authEpoch == null && (sessionScope == RequestSessionScope.SITE ||
        (sessionScope == RequestSessionScope.ISOLATED && !allowCookies)) &&
        kind in publicKinds && (kind.allowsNativeRange || rangeHeader.isNullOrBlank()) &&
        !request.cacheControl.onlyIfCached && request.isPublicRead(allowRange = kind.allowsNativeRange)

internal fun SiteHttpRequest.allowsSiteExchange(request: Request): Boolean {
    if (allowCookies || authEpoch != null || method.name != request.method || !request.allowsExchange() ||
        (!kind.allowsNativeRange && (!rangeHeader.isNullOrBlank() || request.header("Range") != null))
    ) return false
    return when (method) {
        SiteHttpMethod.POST -> request.body != null && (body?.size ?: 0) <= MAX_UPLOAD_BYTES &&
            request.headers.none { (name, _) -> CrossHostCredentialGuardInterceptor.isCredentialHeader(name) }
        SiteHttpMethod.GET, SiteHttpMethod.HEAD -> sessionScope == RequestSessionScope.ISOLATED &&
            request.body == null && request.header("Authorization") != null
        else -> false
    }
}

/** Runs after the site's headers and epoch scope, before the OkHttp connection interceptors. */
internal class PublicHttpTransport(
    private val base: OkHttpClient,
    private val hasCache: Boolean,
    private val mediaRedirectCache: MediaRedirectCache? = null,
    private val sessions: () -> SiteSessionStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val tag = request.tag(SiteRequestTag::class.java)
        val exchange = if (tag == null) request.tag(NativeExternalExchange::class.java) else null
        val site = tag?.siteId
        val call = chain.call()
        val noImageRedirects = request.tag(NoImageRedirects::class.java) != null
        val limit: Int
        val allowRange: Boolean
        val allowRetry: Boolean
        val followRedirects: Boolean
        val timeoutNanos: Long
        var siteUpload: ByteArray? = null
        if (exchange != null) {
            if (!request.allowsExchange()) return chain.proceed(request)
            limit = exchange.limit
            allowRange = true
            allowRetry = request.body == null && request.method in READ_METHODS
            followRedirects = exchange.followRedirects && chain.followRedirects && !noImageRedirects
            timeoutNanos = call.timeout().timeoutNanos()
        } else if (tag == null) {
            val external = request.tag(NativeExternalRead::class.java) ?: return chain.proceed(request)
            if (request.cacheControl.onlyIfCached || !request.isPublicRead(external.allowRange)) {
                return chain.proceed(request)
            }
            limit = external.limit
            allowRange = external.allowRange
            allowRetry = true
            followRedirects = external.followRedirects && chain.followRedirects && !noImageRedirects
            timeoutNanos = call.timeout().timeoutNanos()
        } else {
            val native = request.tag(NativePublicRead::class.java) ?: return chain.proceed(request)
            val policy = tag.siteRequest ?: return chain.proceed(request)
            if (site == null || !site.isLive) return chain.proceed(request)
            if (native.siteExchange) {
                if (!policy.allowsSiteExchange(request)) return chain.proceed(request)
                // Leave SingleUseRequestBody untouched if Rust declines before dispatch.
                siteUpload = policy.body ?: EMPTY_BODY
            } else if (!policy.allowsPublicRead(request)) return chain.proceed(request)
            followRedirects = policy.followRedirects && !noImageRedirects
            val cacheable = hasCache && (policy.kind == SiteRequestKind.PAGE || policy.kind == SiteRequestKind.API) &&
                policy.allowCache && policy.allowRetry && followRedirects && !request.cacheControl.noStore
            if (cacheable) return chain.proceed(request)
            limit = native.limit
            allowRange = policy.kind.allowsNativeRange
            allowRetry = policy.allowRetry && policy.method != SiteHttpMethod.POST
            timeoutNanos = call.timeout().timeoutNanos().takeIf { it > 0L }
                ?: ((policy.timeoutMs ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()) * 1_000_000L)
        }
        if (!RustParsers.available || base.proxy != null ||
            base.proxySelector !is SystemProxySelector || base.dns !is Ipv4FirstDns
        ) return chain.proceed(request)
        val vault = if (tag?.siteRequest?.sessionScope == RequestSessionScope.SITE) sessions() else null
        if (vault != null && site != null && (vault.hasSession(site) || vault.getChallengeSession(site) != null)) {
            return chain.proceed(request)
        }
        // The request timeout covers the whole call, including every redirect hop and the body.
        val deadlineNanos = timeoutNanos.takeIf { it > 0L }?.let { System.nanoTime() + it }
        val upload = if (exchange != null) request.bufferUpload() ?: return chain.proceed(request) else siteUpload
        val contentType = if (upload != null && request.header("Content-Type") == null) {
            request.body?.contentType()
        } else null
        var current = if (contentType == null) request else {
            request.newBuilder().header("Content-Type", contentType.toString()).build()
        }
        var redirects = 0
        while (true) {
            // A session or challenge that appeared mid-call changes the credential scope, so
            // that hop returns to the guarded client instead of staying on the anonymous read.
            if (vault != null && site != null && (chain.cookieJar.loadForRequest(current.url).isNotEmpty() ||
                    vault.hasSession(site) || vault.getChallengeSession(site) != null)
            ) {
                return chain.proceed(current)
            }
            if (deadlineNanos != null && deadlineNanos - System.nanoTime() <= 0L) {
                throw InterruptedIOException("HTTPS request cancelled")
            }
            // Every hop re-reads the system proxy and DNS: a redirect can change the route.
            val packet = packet(chain, current, limit, allowRetry, followRedirects, deadlineNanos)
                ?: return chain.proceed(current)
            val transport = NativePublicHttp(base, call)
            val response = if (upload == null) {
                transport.open(packet, current)
            } else {
                transport.openExchange(packet, if (current.body == null) EMPTY_BODY else upload, current)
            } ?: return chain.proceed(current)
            if (vault != null && tag?.siteRequest?.allowCookies == true) {
                try {
                    val cookies = Cookie.parseAll(current.url, response.headers)
                    if (cookies.isNotEmpty()) chain.cookieJar.saveFromResponse(current.url, cookies)
                } catch (error: Throwable) {
                    // A failing cookie jar must not leave the background read running.
                    response.close()
                    throw error
                }
            }
            if (noImageRedirects && response.isRedirect) {
                response.close()
                throw ProtocolException("原图地址发生了额外跳转")
            }
            if (!followRedirects || !response.isRedirect) {
                mediaRedirectCache?.recordRedirect(current, response)
                return response
            }
            val next = response.header("Location")?.let(current.url::resolve) ?: return response
            if (!next.isHttps || next.username.isNotEmpty() || next.password.isNotEmpty()) return response
            if (upload != null && (next.fragment != null ||
                    (current.method !in READ_METHODS && response.code in 307..308))
            ) return response
            redirects++
            if (redirects > MAX_REDIRECTS) {
                response.close()
                throw ProtocolException("Too many follow-up requests: " + redirects)
            }
            // Close before the next hop's cookie lookup can fail.
            response.close()
            val builder = current.newBuilder().url(next)
            if (upload != null) {
                if (next.host != current.url.host || next.port != current.url.port) {
                    builder.removeHeader("Authorization")
                }
                // Follow ordinary POST redirects as GET. Never replay the upload.
                if (current.method !in READ_METHODS) builder.get().removeHeader("Content-Type")
            }
            current = builder.build()
            if (upload == null && !current.isPublicRead(allowRange)) {
                return chain.proceed(current)
            }
        }
    }

    /** Builds one native hop packet after re-evaluating the system proxy and DNS addresses. */
    private fun packet(
        chain: Interceptor.Chain,
        request: Request,
        limit: Int,
        allowRetry: Boolean,
        followRedirects: Boolean,
        deadlineNanos: Long?,
    ): ByteArray? {
        // The generation is fixed before the addresses are resolved: a route change during the
        // lookup makes the snapshot stale and Rust rejects it instead of relabelling it.
        val generation = NativePublicHttp.currentGeneration()
        // PAC and system proxy errors propagate. A selected proxy never falls back to direct.
        val route = base.proxySelector.select(request.url.toUri()).singleOrNull() ?: return null
        val endpoint = when (route.type()) {
            Proxy.Type.DIRECT -> ""
            Proxy.Type.HTTP -> {
                val proxy = route.address() as? InetSocketAddress ?: return null
                val address = proxy.address ?: base.dns.lookup(proxy.hostString).firstOrNull()
                    ?: throw IOException("System proxy address unavailable")
                val ip = address.hostAddress ?: throw IOException("Missing proxy address")
                if (':' in ip) "[" + ip + "]:" + proxy.port else ip + ":" + proxy.port
            }
            else -> return null
        }
        val addresses = if (endpoint.isEmpty()) base.dns.lookup(request.url.host) else emptyList()
        // The budget covers the name resolution above, so it is measured after the lookup.
        val totalMs = deadlineNanos?.let { (it - System.nanoTime() + 999_999L) / 1_000_000L } ?: 0L
        if (deadlineNanos != null && totalMs <= 0L) {
            throw InterruptedIOException("HTTPS request cancelled")
        }
        // A call cancelled while the name was resolved must not open a connection.
        if (chain.call().isCanceled()) {
            throw InterruptedIOException("HTTPS request cancelled")
        }
        return RustParsers.encodePacket {
            text(request.url.toString())
            text(request.method)
            int(chain.connectTimeoutMillis())
            int(chain.readTimeoutMillis())
            int(limit)
            flag(followRedirects)
            flag(allowRetry)
            long(generation)
            text(endpoint)
            int(addresses.size)
            addresses.forEach { text(requireNotNull(it.hostAddress)) }
            int(request.headers.size)
            request.headers.forEach { (name, value) -> text(name); text(value) }
            int(totalMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        }
    }

    private companion object {
        const val MAX_REDIRECTS: Int = 20
        val READ_METHODS = setOf("GET", "HEAD")
    }
}

private const val MAX_UPLOAD_BYTES = 32L shl 20
private val EMPTY_BODY = ByteArray(0)
private val EXCHANGE_METHODS = setOf("GET", "HEAD", "POST", "PUT", "PROPFIND", "DELETE")
private val FORBIDDEN_HEADERS = setOf("Cookie", "Host", "Content-Length", "Proxy-Authorization", "Transfer-Encoding")

private fun Request.allowsExchange(): Boolean =
    url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        method in EXCHANGE_METHODS && !cacheControl.onlyIfCached && FORBIDDEN_HEADERS.none { header(it) != null }

private class UploadTooLarge : IOException()

private fun Request.bufferUpload(): ByteArray? {
    val upload = body ?: return EMPTY_BODY
    if (upload.isOneShot() || upload.isDuplex() || upload.contentLength() !in 0L..MAX_UPLOAD_BYTES) return null
    val bytes = Buffer()
    // A file in a multipart upload can grow after contentLength() was measured.
    val sink = object : ForwardingSink(bytes) {
        override fun write(source: Buffer, byteCount: Long) {
            if (byteCount > MAX_UPLOAD_BYTES - bytes.size) throw UploadTooLarge()
            super.write(source, byteCount)
        }
    }.buffer()
    return try {
        upload.writeTo(sink)
        sink.flush()
        bytes.readByteArray()
    } catch (_: UploadTooLarge) {
        RavenLog.d("PublicHttpTransport", "Upload body exceeds $MAX_UPLOAD_BYTES bytes, using OkHttp")
        null
    }
}

internal fun Request.isPublicRead(allowRange: Boolean = false): Boolean =
    (method == "GET" || method == "HEAD") && body == null && url.isHttps &&
        url.username.isEmpty() && url.password.isEmpty() &&
        (allowRange || header("Range") == null) &&
        (header("If-Range") == null || header("Range") != null) &&
        header("Content-Length") == null && header("Transfer-Encoding") == null &&
        (header("Accept-Encoding")?.equals("identity", ignoreCase = true) != false) &&
        headers.none { (name, _) -> CrossHostCredentialGuardInterceptor.isCredentialHeader(name) }

private const val EVENT_PENDING: Int = 0
private const val EVENT_HEAD: Int = 1
private const val EVENT_CHUNK: Int = 2
private const val EVENT_DONE: Int = 3
private const val EVENT_FAILED: Int = 4
private const val STREAM_POLL_MS: Int = 50
private const val FAILURE_TIMEOUT: Int = 0
private const val FAILURE_CANCELLED: Int = 1
private const val FAILURE_LIMIT: Int = 2
private const val FAILURE_TRANSPORT: Int = 3
private const val FAILURE_TLS: Int = 4
private const val FAILURE_SETUP: Int = 5

/** Maps one encoded native failure to the exception the native read has always thrown. */
internal fun nativeFailure(code: Int): IOException = when (code) {
    FAILURE_TIMEOUT -> SocketTimeoutException("HTTPS read timeout")
    FAILURE_CANCELLED -> InterruptedIOException("HTTPS request cancelled")
    FAILURE_LIMIT -> ResponseLimitExceeded("HTTPS response exceeds configured limit")
    FAILURE_TLS -> SSLException("HTTPS TLS handshake failed")
    FAILURE_TRANSPORT -> IOException("HTTPS transport failed")
    else -> IOException("Cannot initialize HTTPS transport")
}

/**
 * A streamed response body. Blocks are pulled from the Rust background read on demand, so the
 * first bytes reach the consumer before the whole body has been read.
 */
internal class NativePublicBody(
    private val exchange: NativePublicHttp,
    private val handle: Long,
    private val type: MediaType?,
    private val length: Long = -1L,
) : ResponseBody() {
    private val stream = NativeStreamSource()
    private val buffered = stream.buffer()

    override fun contentType(): MediaType? = type

    /**
     * Exposes exact byte length only when the response is uncompressed/identity (such as 200/206
     * media streams); compressed or unknown responses keep `-1L` so readers enforce limits.
     */
    override fun contentLength(): Long = length

    override fun source(): BufferedSource = buffered

    override fun close() {
        buffered.close()
    }

    /** Reads the body without routing streamed chunks back through the generic byte-array reader. */
    fun readBounded(maxBytes: Long, isCancelled: () -> Boolean): ByteArray {
        val out = ByteArrayOutputStream(if (maxBytes in 1L..64L * 1024L) maxBytes.toInt() else 8 * 1024)
        val input = buffered.inputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (isCancelled()) throw CancellationException("Request cancelled during body read")
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            if (count == 0) continue
            if (count > maxBytes - out.size()) {
                throw ResponseLimitExceeded("HTTPS response exceeds configured limit")
            }
            out.write(buffer, 0, count)
        }
    }

    private inner class NativeStreamSource : Source {
        private var pending: ByteArray? = null
        private var offset = 0
        private var closed = false
        private var finished = false

        override fun timeout(): Timeout = Timeout.NONE

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (closed) throw IllegalStateException("closed")
            require(byteCount >= 0L) { "byteCount < 0: " + byteCount }
            if (byteCount == 0L) return 0L
            // A cancelled call must stop the read even while blocks keep arriving.
            if (exchange.cancelled()) {
                finished = true
                exchange.close(handle)
                throw InterruptedIOException("HTTPS request cancelled")
            }
            while (true) {
                val chunk = pending
                if (chunk != null) {
                    if (offset < chunk.size) {
                        val take = minOf(byteCount, (chunk.size - offset).toLong()).toInt()
                        sink.write(chunk, offset, take)
                        offset += take
                        if (offset == chunk.size) {
                            pending = null
                            offset = 0
                        }
                        return take.toLong()
                    }
                    pending = null
                    offset = 0
                }
                if (finished) return -1L
                val event = exchange.next(handle) ?: throw IOException("HTTPS stream closed")
                when (event.firstOrNull()?.toInt() ?: -1) {
                    EVENT_PENDING -> if (exchange.cancelled()) {
                        finished = true
                        exchange.close(handle)
                        throw InterruptedIOException("HTTPS request cancelled")
                    }
                    EVENT_CHUNK -> {
                        pending = event
                        offset = 1
                    }
                    EVENT_DONE -> {
                        finished = true
                        return -1L
                    }
                    EVENT_FAILED -> {
                        finished = true
                        throw nativeFailure(event.getOrNull(1)?.toInt() ?: FAILURE_SETUP)
                    }
                    else -> throw IOException("Invalid HTTPS stream event")
                }
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            if (!finished) {
                finished = true
                exchange.close(handle)
            }
        }
    }
}

/** No JVM references survive a stream. Zero from openV1 means ineligible before dispatch. */
internal class NativePublicHttp(private val client: OkHttpClient, private val call: Call) {
    private external fun openV1(packet: ByteArray): Long
    private external fun nextV1(handle: Long, waitMs: Int): ByteArray?
    private external fun closeV1(handle: Long)

    fun open(packet: ByteArray, request: Request): Response? {
        if (call.isCanceled()) throw InterruptedIOException("HTTPS request cancelled")
        return readHead(openV1(packet), request)
    }

    fun openExchange(packet: ByteArray, body: ByteArray, request: Request): Response? {
        if (call.isCanceled()) throw InterruptedIOException("HTTPS request cancelled")
        val roots = trustAnchors()
        if (call.isCanceled()) throw InterruptedIOException("HTTPS request cancelled")
        return readHead(openExchangeV1(packet, roots, body), request)
    }

    private fun readHead(handle: Long, request: Request): Response? {
        if (handle <= 0L) return null
        var head: Response? = null
        try {
            while (head == null) {
                val event = nextV1(handle, STREAM_POLL_MS) ?: throw IOException("HTTPS stream closed")
                when (event.firstOrNull()?.toInt() ?: -1) {
                    EVENT_PENDING -> if (call.isCanceled()) {
                        throw InterruptedIOException("HTTPS request cancelled")
                    }
                    EVENT_HEAD -> {
                        if (call.isCanceled()) {
                            throw InterruptedIOException("HTTPS request cancelled")
                        }
                        head = build(handle, request, event)
                    }
                    EVENT_DONE -> throw IOException("HTTPS read finished without a response")
                    EVENT_FAILED -> throw nativeFailure(event.getOrNull(1)?.toInt() ?: FAILURE_SETUP)
                    else -> throw IOException("Invalid HTTPS stream event")
                }
            }
            return head
        } catch (error: Throwable) {
            if (head == null) closeV1(handle)
            throw error
        }
    }

    fun next(handle: Long): ByteArray? = nextV1(handle, STREAM_POLL_MS)

    fun close(handle: Long) = closeV1(handle)

    fun cancelled(): Boolean = call.isCanceled()

    private fun build(handle: Long, request: Request, event: ByteArray): Response {
        if (event.size < 6) throw IOException("Truncated response head")
        val code = ByteBuffer.wrap(event, 1, 4).int
        val headers = headers(event, 6)
        val type = headers["Content-Type"]?.toMediaTypeOrNull()
        val encoding = headers["Content-Encoding"]?.trim()
        val length = if (encoding.isNullOrEmpty() || encoding.equals("identity", ignoreCase = true)) {
            headers["Content-Length"]?.trim()?.toLongOrNull()?.takeIf { it >= 0L } ?: -1L
        } else {
            -1L
        }
        return Response.Builder()
            .request(request)
            .protocol(if (event[5].toInt() != 0) Protocol.HTTP_2 else Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .headers(headers)
            .body(NativePublicBody(this, handle, type, length))
            .build()
    }

    private fun headers(packet: ByteArray, start: Int): Headers {
        val buffer = ByteBuffer.wrap(packet, start, packet.size - start)
        fun field(): String {
            if (buffer.remaining() < Int.SIZE_BYTES) throw IOException("Truncated response headers")
            val length = buffer.int
            if (length !in 0..buffer.remaining()) throw IOException("Invalid response header length")
            val text = String(packet, buffer.position(), length, Charsets.UTF_8)
            buffer.position(buffer.position() + length)
            return text
        }
        val headers = Headers.Builder()
        while (buffer.hasRemaining()) headers.addUnsafeNonAscii(field(), field())
        return headers.build()
    }

    private fun trustAnchors(): ByteArray {
        val roots = client.x509TrustManager?.acceptedIssuers ?: throw IOException("Missing platform trust anchors")
        val bytes = ByteArrayOutputStream()
        try {
            DataOutputStream(bytes).use { output ->
                roots.forEach { root ->
                    val der = root.encoded
                    output.writeInt(der.size)
                    output.write(der)
                }
            }
        } catch (error: CertificateEncodingException) {
            throw IOException("Cannot load platform trust anchors", error)
        }
        return bytes.toByteArray()
    }

    companion object {
        /** The network generation of the newest resolved route. A stale one is rejected by Rust. */
        private val generation = java.util.concurrent.atomic.AtomicLong(1L)

        fun evictIdle() {
            generation.incrementAndGet()
            if (RustParsers.available) evictV1()
        }

        internal fun currentGeneration(): Long = generation.get()

        @JvmStatic private external fun openExchangeV1(packet: ByteArray, roots: ByteArray, body: ByteArray): Long
        @JvmStatic private external fun evictV1()
    }
}
