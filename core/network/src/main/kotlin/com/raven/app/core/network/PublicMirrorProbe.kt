package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.MirrorProbePlan
import com.raven.app.core.sitespi.MirrorProbeResponse
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only fixed, per-origin probe requests. Never derive a second origin's headers from the first. */
internal fun MirrorProbePlan.accepts(requests: List<SiteHttpRequest>, plugin: SitePlugin): Boolean {
    if (requests.size !in 2..8 || requests.size != hosts.size || hosts != plugin.hostRouter.candidateHosts()) return false
    val first = requests.first()
    val base = first.url.toHttpUrlOrNull() ?: return false
    return requests.indices.all { i ->
        val request = requests[i]
        val url = request.url.toHttpUrlOrNull() ?: return false
        val host = hosts[i]
        request.siteId == plugin.id && request.kind == SiteRequestKind.PROBE && request.method == SiteHttpMethod.GET &&
            request.sessionScope == RequestSessionScope.SITE && request.authEpoch == null &&
            !request.allowCookies && !request.allowCache && !request.allowRetry && !request.followRedirects &&
            request.body == null && request.rangeHeader == null && request.contentType == null &&
            request.maxResponseBytes == first.maxResponseBytes && request.timeoutMs == first.timeoutMs &&
            request.headers == mapOf("Referer" to "https://$host/") &&
            url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
            url.host == host && plugin.descriptor.matchesRequestHost(host) &&
            url.encodedPath == base.encodedPath && url.encodedQuery == base.encodedQuery
    }
}

internal fun preparePublicProbes(
    context: CoroutineContext,
    requests: List<SiteHttpRequest>,
    pool: RavenOkHttpPool,
    sessions: SiteSessionStore,
): List<RavenHttpClient.PreparedNativePacket>? {
    val packets = requests.map { request ->
        context.ensureActive()
        var packet: RavenHttpClient.PreparedNativePacket? = null
        try {
            NativeSiteExchange(request, request.url, sessions, signed = false) { built, route, timeout, _ ->
                val client = pool.clientFor(request, route)
                if (client === pool.probeClient && built.tag(NativePublicRead::class.java) != null) {
                    packet = client.preparePublicProbe(built, timeout)
                }
            }.enqueue()
        } catch (failure: IOException) {
            // No sockets were opened. A single failed DNS lookup must not discard the healthy hosts.
            RavenLog.d("MirrorProbe", "Packet preparation unavailable: ${failure.javaClass.simpleName}")
            return null
        }
        packet ?: return null
    }
    return packets.takeIf { it.all { packet -> packet.rootsDer.contentEquals(packets.first().rootsDer) } }
}

internal suspend fun fetchMirrorProbes(
    plan: MirrorProbePlan,
    requests: List<SiteHttpRequest>,
    parseOp: Int,
    prefix: ByteArray,
    suffix: ByteArray,
    peers: PeerTracker,
    current: () -> Boolean,
    prepare: (CoroutineContext) -> List<RavenHttpClient.PreparedNativePacket>?,
): MirrorProbeResponse? = suspendCancellableCoroutine { continuation ->
    val call = NativeHttpBridge.MirrorCall()
    RavenHttpClient.activeProbes.add(call)
    continuation.invokeOnCancellation { call.cancel() }
    RavenHttpClient.submitDispatch(plan.hosts.toSet()) {
        try {
            if (!continuation.isActive) return@submitDispatch
            val first = requests.first()
            if (!current()) throw SiteException.Cancelled("探测前网络或会话已变更", first.siteId)
            val packets = prepare(continuation.context)
            continuation.context.ensureActive()
            if (!current()) throw SiteException.Cancelled("探测期间网络或会话已变更", first.siteId)
            if (packets == null) return@submitDispatch continuation.resume(null)
            val projection = NativeHttpBridge.fetchPublicMirrors(
                mirrors = packets.mapIndexed { i, packet -> NativeHttpBridge.Mirror(packet.packet, plan.cooldownUntil[i]) },
                now = plan.now, lease = -1, leaseUntil = 0, parseOp = parseOp,
                rootsDer = packets.first().rootsDer,
                maxBodyBytes = first.maxResponseBytes ?: SiteHttpClient.maxResponseBytesFor(SiteRequestKind.PROBE),
                prefix = prefix, suffix = suffix, call = call,
            )
            val index = projection.attempted.last()
            val result = projection.result
            if (result.peer.isNotBlank()) peers.record(result.peer, packets[index].proxied)
            val response = SiteHttpResponse(
                result.statusCode, requests[index].url,
                decodeNativeHeaders(ByteBuffer.wrap(result.headersRaw)).toMultimap(),
                result.fallbackBody ?: NativeHttpBridge.EMPTY_BYTES,
            )
            continuation.resume(MirrorProbeResponse(projection.attempted, SiteParsedResponse(response, result.parsedFrame)))
        } catch (error: Throwable) {
            continuation.resumeWithException(error)
        } finally {
            RavenHttpClient.activeProbes.remove(call)
            call.close()
        }
    }
}
