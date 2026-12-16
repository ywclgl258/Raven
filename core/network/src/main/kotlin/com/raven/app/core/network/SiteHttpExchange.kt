package com.raven.app.core.network

import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Converts a Raven [SiteHttpRequest] into an OkHttp [Request] with cache/auth-scope guards. */
internal fun buildSiteHttpRequest(
    request: SiteHttpRequest,
    url: String,
    sessionStore: SiteSessionStore,
): Request {
    val builder = Request.Builder()
        .url(url)
        .tag(SiteRequestTag::class.java, SiteRequestTag(siteId = request.siteId, siteRequest = request))
    if (request.kind == SiteRequestKind.API && !request.followRedirects && !request.allowRetry) {
        builder.tag(SiteExchangePermit::class.java, SiteExchangePermit())
    }

    for ((name, value) in request.headers) {
        builder.header(name, value)
    }
    request.rangeHeader?.takeIf { it.isNotBlank() }?.let { range ->
        builder.header("Range", range)
    }
    // Account-scoped requests (authEpoch present) must never be answered from the shared
    // OkHttp response cache: that cache is keyed by URL only, so a personalized PAGE/API body
    // fetched for account A would otherwise be replayed to account B or after a logout.
    // Plugin-level `allowCache = false` is honoured as well.
    val siteId = request.siteId
    val scopedSiteId = siteId?.takeIf { request.sessionScope == RequestSessionScope.SITE }
    val hasSiteSession = scopedSiteId != null && request.allowCookies && sessionStore.hasSession(scopedSiteId)
    val hasChallengeSession = scopedSiteId != null && sessionStore.getChallengeSession(scopedSiteId) != null
    if (!request.allowCache || request.authEpoch != null || hasSiteSession || hasChallengeSession) {
        builder.cacheControl(CacheControl.Builder().noCache().noStore().build())
    }

    when (request.method) {
        SiteHttpMethod.GET -> builder.get()
        SiteHttpMethod.HEAD -> builder.head()
        SiteHttpMethod.POST, SiteHttpMethod.PUT, SiteHttpMethod.DELETE -> {
            val mediaType = request.contentType?.toMediaTypeOrNull()
            val rawBody = (request.body ?: ByteArray(0)).toRequestBody(mediaType)
            val body = if (!request.allowRetry) SingleUseRequestBody(rawBody) else rawBody
            builder.method(request.method.name, body)
        }
    }
    return builder.build()
}

/** Enqueues [request] on [client], returning a fully-buffered bounded [SiteHttpResponse]. */
internal suspend fun executeSiteCallCancellable(
    client: okhttp3.OkHttpClient,
    request: Request,
    timeoutMs: Long?,
    maxResponseBytes: Long,
): SiteHttpResponse = suspendCancellableCoroutine { continuation ->
    val call = client.newCall(request)
    if (timeoutMs != null && timeoutMs > 0L) {
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
    }
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            if (!continuation.isActive) {
                response.close()
                return
            }
            try {
                val result = response.use { res ->
                    val bytes = readBoundedBytes(res.body, maxResponseBytes, continuation)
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
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        }
    })
}
