package com.raven.app.core.network

import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer

/**
 * Coil 3 [NetworkClient] backed exclusively by [RavenHttpClient] (Rust transport).
 *
 * Bridges the internal [SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER] into [SiteRequestTag]
 * and strips the synthetic header before dispatch.
 */
internal class RustCoilNetworkClient(
    private val imageLoadStats: ImageLoadStats? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val clientProvider: () -> RavenHttpClient,
) : NetworkClient {
    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (response: NetworkResponse) -> T,
    ): T {
        val built = request.toOkHttpRequest()
        val startMs = clockMs()
        val call = clientProvider().open(built)
        val response = try {
            call.awaitResponse()
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            imageLoadStats?.record((clockMs() - startMs).coerceAtLeast(0L), succeeded = false)
            throw error
        }
        return response.use { res ->
            val networkResponse = NetworkResponse(
                code = res.code,
                requestMillis = startMs,
                responseMillis = clockMs(),
                headers = res.headers.toCoilHeaders(),
                body = NetworkResponseBody(res.body.source()),
                delegate = res,
            )
            val result = try {
                block(networkResponse)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                imageLoadStats?.record((clockMs() - startMs).coerceAtLeast(0L), succeeded = false)
                throw error
            }
            imageLoadStats?.record((clockMs() - startMs).coerceAtLeast(0L), succeeded = res.isSuccessful)
            result
        }
    }
}

private const val MAX_COVER_BYTES: Int = 32 * 1024 * 1024

private suspend fun NetworkRequest.toOkHttpRequest(): Request {
    val builder = Request.Builder().url(url)
    var rawSiteId: String? = null
    headers.asMap().forEach { (name, values) ->
        if (name.equals(SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER, ignoreCase = true)) {
            rawSiteId = values.firstOrNull()
        } else {
            values.forEach { value -> builder.addHeader(name, value) }
        }
    }
    val reqBody = body?.let { body ->
        val buffer = Buffer()
        body.writeTo(buffer)
        buffer.readByteArray().toRequestBody(headers["Content-Type"]?.toMediaTypeOrNull())
    }
    builder.method(method, reqBody)
    val siteId = rawSiteId?.takeIf { it.isNotBlank() }?.let { runCatching { SiteId.of(it) }.getOrNull() }
    if (siteId != null) {
        builder.tag(
            SiteRequestTag::class.java,
            SiteRequestTag(
                siteId = siteId,
                siteRequest = SiteHttpRequest(
                    url = url,
                    siteId = siteId,
                    kind = SiteRequestKind.IMAGE,
                    allowCookies = false,
                    allowCache = false,
                ),
            ),
        )
        if (siteId.isLive) {
            builder.tag(NativePublicRead::class.java, NativePublicRead(MAX_COVER_BYTES))
        }
    }
    return builder.build()
}

private fun okhttp3.Headers.toCoilHeaders(): NetworkHeaders {
    val builder = NetworkHeaders.Builder()
    for (i in 0 until size) {
        builder.add(name(i), value(i))
    }
    return builder.build()
}
