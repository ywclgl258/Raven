package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.nio.ByteBuffer
import java.security.cert.CertificateEncodingException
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

/** Only the native request planner may opt a site read into this transport. */
internal class NativePublicRead(val limit: Int)

/** Runs after the site's headers and epoch scope, before the OkHttp connection interceptors. */
internal class PublicHttpTransport(
    private val base: OkHttpClient,
    private val hasCache: Boolean,
    private val sessions: () -> SiteSessionStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val tag = request.tag(SiteRequestTag::class.java)
        val policy = tag?.siteRequest
        val site = tag?.siteId
        val native = request.tag(NativePublicRead::class.java) ?: return chain.proceed(request)
        if (policy == null || site == null ||
            !site.isLive || !RustParsers.available || !request.isPublicRead() ||
            policy.authEpoch != null || policy.sessionScope != RequestSessionScope.SITE ||
            policy.kind !in publicKinds || !policy.rangeHeader.isNullOrBlank() ||
            base.proxy != null || base.proxySelector !is SystemProxySelector || base.dns !is Ipv4FirstDns
        ) return chain.proceed(request)

        val cacheable = hasCache && policy.kind != SiteRequestKind.PROBE &&
            policy.allowCache && policy.allowRetry && policy.followRedirects && !request.cacheControl.noStore
        if (cacheable || request.cacheControl.onlyIfCached) return chain.proceed(request)
        val vault = sessions()
        if (vault.hasSession(site) || vault.getChallengeSession(site) != null ||
            chain.cookieJar.loadForRequest(request.url).isNotEmpty()
        ) return chain.proceed(request)

        val call = chain.call()
        var current = request
        var redirects = 0
        while (true) {
            // A session or challenge that appeared mid-call changes the credential scope, so
            // that hop returns to the guarded client instead of staying on the anonymous read.
            if (vault.hasSession(site) || vault.getChallengeSession(site) != null) {
                return chain.proceed(current)
            }
            // Every hop re-reads the system proxy and DNS: a redirect can change the route.
            val packet = packet(chain, current, policy, native) ?: return chain.proceed(current)
            val response = NativePublicHttp(base, call).read(packet, current) ?: return chain.proceed(current)
            val cookies = Cookie.parseAll(current.url, response.headers)
            if (cookies.isNotEmpty()) chain.cookieJar.saveFromResponse(current.url, cookies)
            if (!policy.followRedirects || !response.isRedirect) return response
            val next = response.header("Location")?.let(current.url::resolve) ?: return response
            if (!next.isHttps || next.username.isNotEmpty() || next.password.isNotEmpty()) return response
            redirects++
            if (redirects > MAX_REDIRECTS) {
                response.close()
                throw ProtocolException("Too many follow-up requests: " + redirects)
            }
            val followUp = current.newBuilder().url(next).build()
            // A cookie set by this hop or a host guard change returns the request to OkHttp.
            if (!followUp.isPublicRead() || chain.cookieJar.loadForRequest(next).isNotEmpty()) {
                response.close()
                return chain.proceed(followUp)
            }
            response.close()
            current = followUp
        }
    }

    /** Builds one native hop packet after re-evaluating the system proxy and DNS addresses. */
    private fun packet(
        chain: Interceptor.Chain,
        request: Request,
        policy: SiteHttpRequest,
        native: NativePublicRead,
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
        return RustParsers.encodePacket {
            text(request.url.toString())
            text(request.method)
            int(chain.connectTimeoutMillis())
            int(chain.readTimeoutMillis())
            int(native.limit)
            flag(policy.followRedirects)
            flag(policy.allowRetry)
            long(generation)
            text(endpoint)
            int(addresses.size)
            addresses.forEach { text(requireNotNull(it.hostAddress)) }
            int(request.headers.size)
            request.headers.forEach { (name, value) -> text(name); text(value) }
        }
    }

    private companion object {
        val publicKinds = setOf(SiteRequestKind.PAGE, SiteRequestKind.API, SiteRequestKind.PROBE)
        const val MAX_REDIRECTS: Int = 20
    }
}

internal fun Request.isPublicRead(): Boolean =
    (method == "GET" || method == "HEAD") && body == null && url.isHttps &&
        url.username.isEmpty() && url.password.isEmpty() && header("Range") == null &&
        headers.none { (name, _) -> CrossHostCredentialGuardInterceptor.isCredentialHeader(name) }

/** Rust already bounded and decoded these bytes. Avoid a second full Okio/JNI read. */
internal class PublicResponseBody(val payload: ByteArray, private val type: MediaType?) : ResponseBody() {
    private val buffered = lazy { Buffer().write(payload) }
    override fun contentType(): MediaType? = type
    override fun contentLength(): Long = payload.size.toLong()
    override fun source(): BufferedSource = buffered.value
    override fun close() {
        if (buffered.isInitialized()) buffered.value.close()
    }
}

/** No JVM references survive readV1. A null can only be returned before opening a socket. */
internal class NativePublicHttp(private val client: OkHttpClient, private val call: Call) {
    private external fun readV1(packet: ByteArray): ByteArray?
    private val result = Response.Builder()

    fun read(packet: ByteArray, request: Request): Response? {
        val bytes = readV1(packet) ?: return null
        val type = contentType?.toMediaTypeOrNull()
        return result.request(request).message("").body(PublicResponseBody(bytes, type)).build()
    }

    private var contentType: String? = null

    private fun cancelled() = call.isCanceled()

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

    private fun received(code: Int, h2: Boolean, packet: ByteArray) {
        val buffer = ByteBuffer.wrap(packet)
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
        val built = headers.build()
        contentType = built["Content-Type"]
        result.code(code).headers(built).protocol(if (h2) Protocol.HTTP_2 else Protocol.HTTP_1_1)
    }

    companion object {
        /** The network generation of the newest resolved route. A stale one is rejected by Rust. */
        private val generation = java.util.concurrent.atomic.AtomicLong(1L)

        fun evictIdle() {
            generation.incrementAndGet()
            if (RustParsers.available) evictV1()
        }

        internal fun currentGeneration(): Long = generation.get()

        @JvmStatic private external fun evictV1()
    }
}
