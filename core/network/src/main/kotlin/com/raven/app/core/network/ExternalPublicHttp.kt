package com.raven.app.core.network

import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Opts an anonymous external GET or HEAD into Rust HTTPS. Zero keeps the body streaming without a native cap. */
class NativeExternalRead(
    val limit: Int = 0,
    val allowRange: Boolean = false,
    val followRedirects: Boolean = true,
)

class NativeExternalExchange(val limit: Int = 0, val followRedirects: Boolean = false)

private val exchangeClients = WeakHashMap<OkHttpClient, OkHttpClient>()

// The injected TTS client can also serve site traffic. Isolate OkHttp fallback as well.
private fun OkHttpClient.exchangeClient(follow: Boolean): OkHttpClient {
    val isolated = if (cookieJar === CookieJar.NO_COOKIES && !retryOnConnectionFailure) this else {
        synchronized(exchangeClients) {
            exchangeClients.getOrPut(this) {
                newBuilder().cookieJar(CookieJar.NO_COOKIES).retryOnConnectionFailure(false).build()
            }
        }
    }
    return if (follow) isolated else isolated.withoutRedirects()
}

private fun Request.forExternalExchange(limit: Int, follow: Boolean): Request =
    newBuilder().tag(NativeExternalExchange::class.java, NativeExternalExchange(limit, follow)).build()

suspend fun <T> executeExternalExchange(
    client: OkHttpClient,
    request: Request,
    limit: Int = 0,
    followRedirects: Boolean = false,
    timeoutMs: Long? = null,
    read: (Response) -> T,
): T {
    val tagged = request.forExternalExchange(limit, followRedirects)
    return executePublicCall(client.exchangeClient(followRedirects), tagged, timeoutMs) { call ->
        call.awaitResponse().use(read)
    }
}

/** The caller owns the response and validates each redirect before opening another hop. */
suspend fun openExternalExchangeResponse(
    client: OkHttpClient,
    request: Request,
    followRedirects: Boolean = false,
): Response {
    val tagged = request.forExternalExchange(0, followRedirects)
    return openCall(client.exchangeClient(followRedirects), tagged).awaitResponse()
}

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

/** Opens the call on the per-request client chosen by [route]. */
internal fun dispatchCallFactory(
    route: (Request) -> Pair<Call.Factory, Request>,
): Call.Factory = Call.Factory { request ->
    val (factory, outgoing) = route(request)
    openCall(factory, outgoing)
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
