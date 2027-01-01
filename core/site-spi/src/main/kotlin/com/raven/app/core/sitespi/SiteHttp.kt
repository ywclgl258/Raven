package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import kotlin.coroutines.cancellation.CancellationException

/**
 * Coroutine-safe replacement for [runCatching] inside `suspend` blocks that always rethrows
 * [CancellationException] instead of swallowing structured concurrency cancellations.
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (ce: CancellationException) {
    throw ce
} catch (t: Throwable) {
    Result.failure(t)
}

internal fun encodeForm(fields: Map<String, String>): String =
    fields.entries.joinToString("&") { (key, value) ->
        "${HtmlUrlCleaner.encodeQueryParam(key)}=${HtmlUrlCleaner.encodeQueryParam(value)}"
    }

/** Host-provided toggle allowing site plugins to switch to verified backup media CDNs. */
fun interface BackupMediaCdnPolicy {
    fun isEnabled(): Boolean
}

enum class SiteHttpMethod {
    GET,
    POST,
    HEAD,
    PUT,
    DELETE,
}

enum class SiteRequestKind {
    PAGE,
    API,
    IMAGE,
    MEDIA,
    PROBE,
}

/**
 * Per-request credential scope.
 *
 * - [SITE]: normal behaviour — the site cookie jar supplies `Cookie`, response `Set-Cookie`
 *   values are merged into the encrypted session store, and [SiteHttpRequest.authEpoch] guards
 *   against stale sessions.
 * - [ISOLATED]: candidate/credential-handshake path — the cookie jar is bypassed entirely for the
 *   outgoing hop (the caller passes an explicit `Cookie` header), and no response cookie is ever
 *   persisted. Used so probing a login candidate can never mutate (or epoch-bump) the live session.
 */
enum class RequestSessionScope {
    SITE,
    ISOLATED,
}

/**
 * Cancellation signalled from inside the OkHttp interceptor chain (e.g. Iwara's per-request
 * `authEpoch` guard in [AuthProvider.decorateRequestHeaders]).
 *
 * It intentionally derives from [java.io.IOException]: OkHttp only handles [java.io.IOException]
 * through its interceptor/route machinery, and a checked [SiteException] thrown from an interceptor
 * escapes as an arbitrary throwable that callers written against `catch (IOException)` (Coil 3,
 * Media3 datasources, download workers) would not catch. `:core:network`'s `SiteHttpErrorMapper`
 * converts this back into `SiteException.Cancelled`, so both layers see the right semantics.
 */
class SiteAuthCancelledException(
    message: String = "会话状态已变更",
    val siteId: SiteId? = null,
) : java.io.IOException(message)

/**
 * Outcome of one in-Rust fetch-and-parse call (`op 635`).
 * [parsedFrame] is null when the HTTP status is non-2xx or Rust declined to parse the body.
 */
class SiteParsedResponse(
    val response: SiteHttpResponse,
    val parsedFrame: ByteArray?,
) {
    constructor(code: Int, headers: Map<String, List<String>>, parsedFrame: ByteArray?) :
        this(SiteHttpResponse(code, "", headers), parsedFrame)

    val code: Int get() = response.code
    val headers: Map<String, List<String>> get() = response.headers
    val isSuccessful: Boolean get() = response.isSuccessful
    val retryAfterSeconds: Long? get() = response.retryAfterSeconds
}

class MirrorProbeResponse(val attempted: List<Int>, val page: SiteParsedResponse)

/**
 * A public page parser and its optional request prefix. Both paths use the same
 * frame decoder. Cache hits, redirects, challenges and HTTP errors keep their
 * original response, so a declined parse never replays an upstream GET.
 */
class SitePageParser(
    private val operation: Int,
    private val large: Boolean = false,
    private val suffix: (RustParsers.Packet.() -> Unit)? = null,
    private val prefix: (RustParsers.Packet.() -> Unit)? = null,
) {
    private fun encodePart(part: (RustParsers.Packet.() -> Unit)?): ByteArray? =
        if (part == null) ByteArray(0) else RustParsers.encodePacket(part)

    suspend fun probeMirrors(
        http: HttpClientAdapter,
        plan: MirrorProbePlan,
        requests: List<SiteHttpRequest>,
    ): MirrorProbeResponse? {
        if (!RustParsers.available) return null
        val encoded = encodePart(prefix)
        val tail = encodePart(suffix)
        if (encoded == null || tail == null) return null
        return http.probePublicMirrors(plan, requests, operation, encoded, tail)
    }

    suspend fun fetch(http: HttpClientAdapter, request: SiteHttpRequest, argument: Long = 0L): SiteParsedResponse {
        val encoded = encodePart(prefix)
        val tail = encodePart(suffix)
        if (encoded != null && tail != null && RustParsers.available) {
            http.fetchAndParse(
                request, operation, bodyMode = if (prefix == null && suffix == null) 0 else 1,
                parsePrefix = encoded, parseSuffix = tail, parseArgument = argument,
            )?.let { return it }
        }
        return SiteParsedResponse(http.execute(request), null)
    }

    fun <T> decode(
        html: String,
        parsedFrame: ByteArray?,
        read: RustParsers.Frame.() -> T,
    ): T? = when {
        parsedFrame != null -> RustParsers.decodeFrame(operation, parsedFrame, read)
        large && prefix == null && suffix == null -> RustParsers.largeText(operation, html, read)
        prefix == null && suffix == null -> RustParsers.parseText(operation, html, read)
        else -> {
            val write: RustParsers.Packet.() -> Unit = {
                prefix?.invoke(this)
                text(html)
                suffix?.invoke(this)
            }
            if (large) RustParsers.largeRequest(operation, write, read)
            else RustParsers.request(operation, write, read)
        }
    }
}

/**
 * Transport abstraction injected into site plugins.
 * Implemented by `:core:network`'s `SiteHttpClient` in production and by lightweight fakes in pure-JVM tests.
 */
interface HttpClientAdapter {
    suspend fun execute(request: SiteHttpRequest): SiteHttpResponse

    /** Optional anonymous PROBE batch. Null is allowed only before any request has been sent. */
    suspend fun probePublicMirrors(
        plan: MirrorProbePlan,
        requests: List<SiteHttpRequest>,
        parseOp: Int,
        prefix: ByteArray,
        suffix: ByteArray,
    ): MirrorProbeResponse? = null

    /**
     * Optional zero-copy public GET + in-Rust parse pipeline (`op 635`).
     * Returns `null` when unavailable or ineligible so callers transparently fall back to [execute].
     */
    suspend fun fetchAndParse(
        request: SiteHttpRequest,
        parseOp: Int,
        bodyMode: Int = 0,
        parsePrefix: ByteArray = ByteArray(0),
        parseSuffix: ByteArray = ByteArray(0),
        parseArgument: Long = 0L,
        parseLimit: Int = 0,
        parseAscending: Boolean = false,
    ): SiteParsedResponse? = null

    /**
     * Route identity incorporating active network handle, route epoch, and proxy configuration.
     * Used by [MirrorLeaseRouter] to invalidate cached mirror leases on network/proxy changes.
     */
    fun currentRouteKey(urls: List<String> = emptyList()): String = "default"

    suspend fun getText(
        url: String,
        siteId: SiteId? = null,
        kind: SiteRequestKind = SiteRequestKind.PAGE,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        authEpoch: Long? = null,
    ): SiteHttpResponse = execute(
        SiteHttpRequest(
            url = url,
            siteId = siteId,
            method = SiteHttpMethod.GET,
            kind = kind,
            headers = headers,
            allowCache = allowCache,
            authEpoch = authEpoch,
        ),
    )

    suspend fun getBytes(
        url: String,
        siteId: SiteId? = null,
        kind: SiteRequestKind = SiteRequestKind.API,
        headers: Map<String, String> = emptyMap(),
        rangeHeader: String? = null,
        allowCache: Boolean = true,
    ): SiteHttpResponse = execute(
        SiteHttpRequest(
            url = url,
            siteId = siteId,
            method = SiteHttpMethod.GET,
            kind = kind,
            headers = headers,
            rangeHeader = rangeHeader,
            allowCache = allowCache,
        ),
    )

    suspend fun postForm(
        url: String,
        fields: Map<String, String>,
        siteId: SiteId? = null,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        sessionScope: RequestSessionScope = RequestSessionScope.SITE,
    ): SiteHttpResponse {
        val encoded = encodeForm(fields)
        return execute(
            SiteHttpRequest(
                url = url,
                siteId = siteId,
                method = SiteHttpMethod.POST,
                kind = SiteRequestKind.PAGE,
                headers = headers,
                body = encoded.toByteArray(Charsets.UTF_8),
                contentType = "application/x-www-form-urlencoded; charset=utf-8",
                followRedirects = followRedirects,
                allowCache = false,
                allowRetry = false,
                sessionScope = sessionScope,
            ),
        )
    }

    suspend fun postJson(
        url: String,
        jsonBody: String,
        siteId: SiteId? = null,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = false,
        sessionScope: RequestSessionScope = RequestSessionScope.SITE,
    ): SiteHttpResponse = execute(
        SiteHttpRequest(
            url = url,
            siteId = siteId,
            method = SiteHttpMethod.POST,
            kind = SiteRequestKind.API,
            headers = headers,
            body = jsonBody.toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            followRedirects = followRedirects,
            allowCache = false,
            allowRetry = false,
            sessionScope = sessionScope,
        ),
    )

    /**
     * Candidate-login probe: runs with [RequestSessionScope.ISOLATED] so [cookies] are the ONLY
     * credential the target sees and no response `Set-Cookie` reaches the site jar.
     */
    suspend fun probeWithCookies(
        url: String,
        cookies: Map<String, String>,
        siteId: SiteId? = null,
        kind: SiteRequestKind = SiteRequestKind.PAGE,
        headers: Map<String, String> = emptyMap(),
    ): SiteHttpResponse = execute(
        SiteHttpRequest(
            url = url,
            siteId = siteId,
            method = SiteHttpMethod.GET,
            kind = kind,
            headers = headers.filterKeys { !it.equals("Cookie", ignoreCase = true) } +
                ("Cookie" to formatCookieHeader(cookies)),
            allowCookies = false,
            allowCache = false,
            allowRetry = false,
            sessionScope = RequestSessionScope.ISOLATED,
        ),
    )
}
