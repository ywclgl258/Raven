package com.raven.app.core.network

import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.Request
import okhttp3.Response

/** Opts an anonymous external GET or HEAD into Rust HTTPS. Zero keeps the body streaming without a native cap. */
class NativeExternalRead(
    val limit: Int = 0,
    val allowRange: Boolean = false,
    val followRedirects: Boolean = true,
)

class NativeExternalExchange(val limit: Int = 0, val followRedirects: Boolean = false)

private fun RavenHttpClient.exchangeClient(follow: Boolean): RavenHttpClient =
    copy(
        cookieJar = CookieJar.NO_COOKIES,
        retryOnConnectionFailure = false,
        followRedirects = follow,
        followSslRedirects = false,
    )

private fun Request.forExternalExchange(limit: Int, follow: Boolean): Request =
    newBuilder().tag(NativeExternalExchange::class.java, NativeExternalExchange(limit, follow)).build()

suspend fun <T> executeExternalExchange(
    client: RavenHttpClient,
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
    client: RavenHttpClient,
    request: Request,
    followRedirects: Boolean = false,
): Response {
    val tagged = request.forExternalExchange(0, followRedirects)
    return client.exchangeClient(followRedirects).open(tagged).awaitResponse()
}

/** Keep the caller's cancellable response consumer in charge of the entire body read. */
suspend inline fun <T> executePublicCall(
    client: RavenHttpClient,
    request: Request,
    timeoutMs: Long? = null,
    consume: (RavenHttpCall) -> T,
): T {
    val call = client.open(request, timeoutMs)
    val lifetime = Job(currentCoroutineContext()[Job])
    lifetime.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
    return try {
        consume(call)
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        throw error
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
    client: RavenHttpClient,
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
    val transport = if (followRedirects) client else client.copy(followRedirects = false, followSslRedirects = false)
    return executePublicCall(transport, tagged, timeoutMs) { call ->
        val response = try {
            call.awaitResponse()
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw mapOpenFailure(error)
        }
        response.use(read)
    }
}
