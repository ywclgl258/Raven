package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Rust chooses the route and queues the call. Account headers stay on the JVM.
 * The transport rechecks the assembled headers before native dispatch.
 */
internal class NativeSiteExchange(
    private val request: SiteHttpRequest,
    url: String,
    sessions: SiteSessionStore,
    private val signed: Boolean,
    private val queue: (Request, String, Long, Long) -> Unit,
) {
    private val builder = Request.Builder()
        .url(url)
        .tag(SiteRequestTag::class.java, SiteRequestTag(siteId = request.siteId, siteRequest = request))
    private val site = request.siteId?.takeIf { request.sessionScope == RequestSessionScope.SITE }
    private val active = site != null && request.allowCookies && sessions.hasSession(site)
    private val challenge = site != null && sessions.getChallengeSession(site) != null
    private val hasRange = !request.rangeHeader.isNullOrBlank()

    private external fun enqueueV1(policy: ByteArray, signed: Boolean, headers: Boolean, range: Boolean)

    fun enqueue() {
        val bytes = checkNotNull(RustParsers.encodePacket { request.writePolicy(this, active, challenge) }) {
            "Rust HTTP dispatch (op 801) unavailable"
        }
        require(bytes.size in 1..128)
        // An exception from a JVM callback may follow dispatch. Never replay this request.
        enqueueV1(bytes, signed, request.headers.isNotEmpty(), hasRange)
    }

    private fun singleExchange() {
        builder.tag(SiteExchangePermit::class.java, SiteExchangePermit())
    }

    private fun copyHeaders() {
        request.headers.forEach { (name, value) -> builder.header(name, value) }
    }

    private fun applyRange() {
        builder.header("Range", requireNotNull(request.rangeHeader))
    }

    private fun disableCache() {
        val control = CacheControl.Builder().noCache().noStore()
        // Replacing Cache-Control must not turn a cache-only lookup into a network read.
        if (request.headers.keys.any { it.equals("Cache-Control", ignoreCase = true) } &&
            builder.build().cacheControl.onlyIfCached
        ) control.onlyIfCached()
        builder.cacheControl(control.build())
    }

    private fun publicRead(limit: Long) {
        val allowRange = request.kind.allowsNativeRange
        check(!signed && !active && !challenge && (allowRange || !hasRange) && request.authEpoch == null)
        check(request.sessionScope == RequestSessionScope.SITE)
        check(request.method == SiteHttpMethod.GET || request.method == SiteHttpMethod.HEAD)
        check(limit in 0..(32L shl 20))
        builder.tag(NativePublicRead::class.java, NativePublicRead(limit.toInt()))
    }

    private fun applyMethod(method: String, hasBody: Boolean, oneShot: Boolean) {
        require(method == request.method.name)
        require(hasBody == (request.method != SiteHttpMethod.GET && request.method != SiteHttpMethod.HEAD))
        require(!hasBody || request.allowRetry || oneShot)
        val body = if (hasBody) {
            val raw = (request.body ?: ByteArray(0)).toRequestBody(request.contentType?.toMediaTypeOrNull())
            if (oneShot) SingleUseRequestBody(raw) else raw
        } else null
        builder.method(method, body)
    }

    private fun submit(route: String, timeoutMs: Long, maxBytes: Long) {
        require(signed == (route == "signed"))
        require(maxBytes in 1L..(32L shl 20) && timeoutMs >= 0L)
        val built = builder.build()
        if (!request.allowCache || request.authEpoch != null || active || challenge) {
            check(built.cacheControl.noCache && built.cacheControl.noStore)
        }
        // The Rust planner already tags public SITE reads. Only this planner knows whether
        // the origin is signed, so media/image budget tags alone cannot enable exchanges.
        val budget = when {
            signed || challenge || request.siteId?.isLive != true || !RustParsers.available -> null
            request.allowsSiteExchange(built) -> NativePublicRead(maxBytes.toInt(), siteExchange = true)
            request.sessionScope == RequestSessionScope.ISOLATED && request.allowsPublicRead(built) ->
                NativePublicRead(maxBytes.toInt())
            else -> null
        }
        val queued = if (budget == null) built else built.newBuilder().tag(NativePublicRead::class.java, budget).build()
        queue(queued, route, timeoutMs, maxBytes)
    }
}

private val publicPageHeaders = setOf(
    "accept", "accept-language", "user-agent", "referer", "origin", "x-requested-with", "cache-control",
)

internal fun SiteHttpRequest.isPublicParseCandidate(): Boolean {
    if (kind != SiteRequestKind.PAGE && kind != SiteRequestKind.API) return false
    if (method != SiteHttpMethod.GET || body != null || authEpoch != null || !rangeHeader.isNullOrBlank() ||
        sessionScope != RequestSessionScope.SITE || headers.keys.any { it.lowercase() !in publicPageHeaders }
    ) return false
    val target = url.toHttpUrlOrNull() ?: return false
    return target.isHttps && target.username.isEmpty() && target.password.isEmpty()
}

/** One instance per call. The frame is published before the continuation resumes. */
internal class PublicStreamParser(
    private val operation: Int,
    private val mode: Int,
    private val prefix: ByteArray,
    private val suffix: ByteArray,
    private val argument: Long,
    private val limit: Int,
    private val ascending: Boolean,
) {
    var frame: ByteArray? = null
        private set

    fun read(response: Response, original: SiteHttpRequest, maxBytes: Long): ByteArray? {
        val stream = response.body as? RavenHttpBody ?: return null
        if (!response.isSuccessful || !stream.canDrainDirectly ||
            response.request.url != original.url.toHttpUrlOrNull() ||
            !original.allowsPublicRead(response.request) ||
            response.header("cf-mitigated") != null || response.header("Set-Cookie") != null ||
            maxBytes > (16L shl 20)
        ) return null
        return stream.parsePublicStream(this, maxBytes)
    }

    fun consume(handle: Long, maxBytes: Long): ByteArray {
        val result = NativeHttpBridge.fetchAndParse(
            packet = NativeHttpBridge.EMPTY_BYTES, parseOp = operation, bodyMode = mode,
            parsePrefix = prefix, parseSuffix = suffix, parseArgument = argument,
            parseLimit = limit, parseAscending = ascending, maxBodyBytes = maxBytes,
            openedStream = handle,
        )
        frame = result.parsedFrame
        return result.fallbackBody ?: NativeHttpBridge.EMPTY_BYTES
    }
}

internal suspend fun executeSiteCallCancellable(
    pool: RavenOkHttpPool,
    request: SiteHttpRequest,
    url: String,
    sessions: SiteSessionStore,
    signed: Boolean,
    parser: PublicStreamParser? = null,
): SiteHttpResponse = suspendCancellableCoroutine { continuation ->
    NativeSiteExchange(request, url, sessions, signed) { built, route, timeoutMs, limit ->
        val client = if (signed) pool.signedSiteClient else pool.clientFor(request, route)
        val call = client.open(built, timeoutMs.takeIf { it > 0L })
        // Recheck the actual queued headers and session after host pacing.
        val site = request.siteId
        val eligible = parser != null && !signed && site != null && !sessions.hasSession(site) &&
            sessions.getChallengeSession(site) == null && request.allowsPublicRead(built)
        call.enqueueResponse(continuation, limit, request, if (eligible) parser else null)
    }.enqueue()
}

internal fun RavenHttpCall.enqueueResponse(
    continuation: CancellableContinuation<SiteHttpResponse>,
    maxResponseBytes: Long,
    request: SiteHttpRequest,
    parser: PublicStreamParser? = null,
) {
    continuation.invokeOnCancellation { cancel() }
    if (!continuation.isActive) return
    enqueue(object : RavenHttpCallback {
        override fun onFailure(call: RavenHttpCall, e: IOException) {
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }

        override fun onResponse(call: RavenHttpCall, response: Response) {
            if (!continuation.isActive) {
                response.close()
                return
            }
            try {
                val result = response.use { res ->
                    val bytes = try {
                        if (res.shouldReadBody(request)) {
                            parser?.read(res, request, maxResponseBytes)
                                ?: readBoundedBytes(res.body, maxResponseBytes, continuation)
                        } else ByteArray(0)
                    } catch (failure: IOException) {
                        SiteBodyDiagnostics.record(request, res.code, continuation.isCancelled, call.isCanceled(), failure)
                        // Cancelling an in-progress HTTP/2 read unblocks it with a stream reset.
                        // A transport timeout may also cancel the call, but its caller is still active.
                        if (continuation.isCancelled) return
                        throw failure
                    }
                    if (!continuation.isActive) return
                    if (parser?.frame == null && request.kind == SiteRequestKind.API && res.code == 200) {
                        SiteBodyDiagnostics.inspectApi(request, bytes)
                    }
                    val headersMap = LinkedHashMap<String, MutableList<String>>()
                    val okHeaders = res.headers
                    for (i in 0 until okHeaders.size) {
                        val name = okHeaders.name(i)
                        val value = okHeaders.value(i)
                        headersMap.getOrPut(name) { mutableListOf() }.add(value)
                    }
                    SiteHttpResponse(
                        code = res.code,
                        finalUrl = res.request.url.toString(),
                        headers = headersMap,
                        body = bytes,
                        fromCache = res.networkResponse == null && res.cacheResponse != null,
                    )
                }
                if (continuation.isActive) {
                    continuation.resume(result)
                }
            } catch (e: Throwable) {
                // Resume the suspended caller with the original exception, including cancellation.
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        }
    })
}

private fun Response.shouldReadBody(policy: SiteHttpRequest): Boolean {
    val head = request.method == "HEAD"
    if (code == 200 && !head) return true
    val media = policy.kind == SiteRequestKind.MEDIA && request.method == "GET"
    val ranged = !policy.rangeHeader.isNullOrBlank()
    return checkNotNull(RustParsers.request(612, {
        int(code)
        flag(head)
        flag(media)
        flag(ranged)
        flag(policy.followRedirects)
    }) { flag() }) { "Rust response body policy (op 612) unavailable" }
}

/** Instrumented runs only. No host, path, user input, exception message or response is retained. */
object SiteBodyDiagnostics {
    private val instrumented by lazy { RustParsers.operationCounts() != null }
    private val interrupted = ConcurrentHashMap<String, AtomicInteger>()
    private val unexpectedApi = ConcurrentHashMap<String, AtomicInteger>()

    fun counts(): Map<String, Int> = interrupted.mapValues { it.value.get() }
    fun apiCounts(): Map<String, Int> = unexpectedApi.mapValues { it.value.get() }

    // An API may legitimately serve text. These coarse categories are diagnostic only.
    internal fun inspectApi(request: SiteHttpRequest, bytes: ByteArray) {
        if (!RustParsers.available || !instrumented || request.method != SiteHttpMethod.GET) return
        val site = request.siteId?.takeIf { it in SiteId.ALL_LIVE } ?: return
        val first = bytes.firstOrNull { it.toInt() !in 9..13 && it.toInt() != 32 }?.toInt()
        val shape = when (first) {
            123, 91 -> return
            60 -> "markup"
            null -> "empty"
            else -> "other"
        }
        val length = when (bytes.size) {
            in 0..8 -> "tiny"
            in 9..256 -> "short"
            else -> "large"
        }
        unexpectedApi.getOrPut("${site.value}|$shape|$length") { AtomicInteger() }.incrementAndGet()
    }

    internal fun record(
        request: SiteHttpRequest, status: Int, cancelled: Boolean, callCancelled: Boolean, error: IOException,
    ) {
        if (!RustParsers.available || !instrumented) return
        val key = readFailureKey(request, status, cancelled, callCancelled, error)
        interrupted.getOrPut(key) { AtomicInteger() }.incrementAndGet()
    }
}

/**
 * The read report key. A cancelled read needs evidence on both layers; otherwise the transport
 * failure category decides the bucket.
 */
internal fun readFailureKey(
    request: SiteHttpRequest, status: Int, cancelled: Boolean, callCancelled: Boolean, error: IOException,
): String {
    val reason = if (isCancelledRead(cancelled, callCancelled)) "cancelled" else readFailureReason(error)
    val site = request.siteId?.takeIf { it in SiteId.ALL_LIVE }?.value ?: "other"
    return "$site|${request.kind}|${request.method}|${status / 100}|$cancelled|$callCancelled|$reason"
}

/**
 * Transport failure category for the read report. The caller cancellation and the underlying
 * call cancellation are reported separately: only both layers count as a cancelled read.
 */
internal fun readFailureReason(error: IOException): String = when (error) {
    is ResponseLimitExceeded -> "limit"
    is java.net.SocketTimeoutException -> "timeout"
    is java.io.InterruptedIOException -> "interrupted"
    is java.net.ProtocolException -> "protocol"
    is java.io.EOFException -> "eof"
    is java.net.SocketException -> "socket"
    is javax.net.ssl.SSLException -> "tls"
    else -> if (error.javaClass.simpleName == "StreamResetException") "reset" else "io"
}

/** A read counts as cancelled only when the caller and the underlying call both cancelled. */
internal fun isCancelledRead(cancelled: Boolean, callCancelled: Boolean): Boolean =
    cancelled && callCancelled
