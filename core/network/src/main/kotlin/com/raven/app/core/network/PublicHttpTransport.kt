package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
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

        // PAC and system proxy errors propagate. A selected proxy never falls back to direct.
        val route = base.proxySelector.select(request.url.toUri()).singleOrNull() ?: return chain.proceed(request)
        val endpoint = when (route.type()) {
            Proxy.Type.DIRECT -> ""
            Proxy.Type.HTTP -> {
                val proxy = route.address() as? InetSocketAddress ?: return chain.proceed(request)
                val address = proxy.address ?: base.dns.lookup(proxy.hostString).firstOrNull()
                    ?: throw IOException("System proxy address unavailable")
                val ip = address.hostAddress ?: throw IOException("Missing proxy address")
                if (':' in ip) "[$ip]:${proxy.port}" else "$ip:${proxy.port}"
            }
            else -> return chain.proceed(request)
        }
        val addresses = if (endpoint.isEmpty()) base.dns.lookup(request.url.host) else emptyList()
        val packet = RustParsers.encodePacket {
            text(request.url.toString())
            text(request.method)
            int(chain.connectTimeoutMillis())
            int(chain.readTimeoutMillis())
            int(native.limit)
            flag(policy.followRedirects)
            text(endpoint)
            int(addresses.size)
            addresses.forEach { text(requireNotNull(it.hostAddress)) }
            int(request.headers.size)
            request.headers.forEach { (name, value) -> text(name); text(value) }
        } ?: return chain.proceed(request)

        val exchange = NativePublicHttp(base, chain.call())
        val response = exchange.read(packet, request) ?: return chain.proceed(request)
        val cookies = Cookie.parseAll(request.url, response.headers)
        if (cookies.isNotEmpty()) chain.cookieJar.saveFromResponse(request.url, cookies)
        if (!policy.followRedirects || !response.isRedirect) return response
        val next = response.header("Location")?.let(request.url::resolve) ?: return response
        if (!next.isHttps || next.username.isNotEmpty() || next.password.isNotEmpty()) return response
        // A redirect can change the account scope and proxy. Only the next hop is dispatched.
        response.close()
        return chain.proceed(request.newBuilder().url(next).build())
    }

    private companion object {
        val publicKinds = setOf(SiteRequestKind.PAGE, SiteRequestKind.API, SiteRequestKind.PROBE)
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
        fun evictIdle() {
            if (RustParsers.available) evictV1()
        }

        @JvmStatic private external fun evictV1()
    }
}
