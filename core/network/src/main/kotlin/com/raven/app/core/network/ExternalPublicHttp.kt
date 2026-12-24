package com.raven.app.core.network

import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Opts an anonymous external GET or HEAD into Rust HTTPS. Zero keeps the body streaming without a native cap. */
class NativeExternalRead(
    val limit: Int = 0,
    val allowRange: Boolean = false,
    val followRedirects: Boolean = true,
)

// OkHttp fallback controls redirects on the client, including for cleartext requests.
private val noRedirectClients = WeakHashMap<OkHttpClient, OkHttpClient>()

@PublishedApi
internal fun OkHttpClient.withoutRedirects(): OkHttpClient =
    if (!followRedirects) this else synchronized(noRedirectClients) {
        noRedirectClients.getOrPut(this) { newBuilder().followRedirects(false).build() }
    }

@PublishedApi
internal fun openCall(factory: Call.Factory, request: Request): Call = factory.newCall(request)

fun taggedMediaCallFactory(
    delegate: Call.Factory,
    tagRequest: (Request) -> Request,
    onCall: ((Call) -> Unit)? = null,
): Call.Factory = Call.Factory { request ->
    openCall(delegate, tagRequest(request)).also { onCall?.invoke(it) }
}

/** Keep the caller's cancellable response consumer in charge of the entire body read. */
suspend inline fun <T> executePublicCall(
    client: Call.Factory,
    request: Request,
    timeoutMs: Long? = null,
    consume: (Call) -> T,
): T {
    val call = openCall(client, request)
    if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
    // awaitResponse stops listening for cancellation once headers arrive. A child job
    // can still cancel a blocking body read before the caller's own job completes.
    val lifetime = Job(currentCoroutineContext()[Job])
    lifetime.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
    return try {
        consume(call)
    } finally {
        lifetime.complete()
    }
}

fun Request.forPublicImageRead(limit: Int): Request {
    val site = tag(SiteRequestTag::class.java)
    return when {
        site == null -> newBuilder().tag(NativeExternalRead::class.java, NativeExternalRead(limit)).build()
        site.siteId?.isLive == true -> newBuilder().tag(NativePublicRead::class.java, NativePublicRead(limit)).build()
        else -> this
    }
}

/** Only opening the response uses [mapOpenFailure]. Readers retain their own stream and disk error handling. */
suspend inline fun <T> executeExternalPublicGet(
    client: OkHttpClient,
    request: Request,
    limit: Int = 0,
    allowRange: Boolean = false,
    mapOpenFailure: (IOException) -> IOException = { it },
    followRedirects: Boolean = true,
    timeoutMs: Long? = null,
    read: (Response) -> T,
): T {
    val tagged = request.newBuilder()
        .tag(NativeExternalRead::class.java, NativeExternalRead(limit, allowRange, followRedirects))
        .build()
    val transport = if (followRedirects) client else client.withoutRedirects()
    return executePublicCall(transport, tagged, timeoutMs) { call ->
        val response = try {
            call.awaitResponse()
        } catch (error: IOException) {
            throw mapOpenFailure(error)
        }
        response.use(read)
    }
}
