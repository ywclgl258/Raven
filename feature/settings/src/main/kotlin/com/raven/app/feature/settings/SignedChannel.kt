package com.raven.app.feature.settings

import com.raven.app.core.network.HostPacer
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.toByteString

internal fun channelDigest(bytes: ByteArray): String = bytes.toByteString().sha256().hex()

/** Update channels never share site cookies, authorization or redirects. */
internal class SignedChannel(client: OkHttpClient, private val pacer: HostPacer, endpoint: String) {
    val manifestUrl = endpoint.toHttpUrl()
    private val transport = client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .followRedirects(false)
        .build()

    data class Download(val code: Int, val bytes: ByteArray, val etag: String?)

    private fun read(response: Response, limit: Int): Download = response.use {
        if (it.code == 304 || it.code == 404) return@use Download(it.code, byteArrayOf(), null)
        if (it.code >= 500 || it.code == 429) throw IOException("Update service HTTP ${it.code}")
        require(it.code == 200) { "Update endpoint HTTP ${it.code}" }
        val source = it.body.source()
        require(!source.request(limit + 1L)) { "Update response exceeds limit" }
        Download(it.code, source.readByteArray(), it.header("ETag")?.takeIf { tag -> tag.length <= 256 })
    }

    suspend fun fetch(url: String, limit: Int, etag: String? = null): Download {
        require(url.toHttpUrl().let { it.scheme == manifestUrl.scheme && it.host == manifestUrl.host && it.port == manifestUrl.port })
        pacer.pace(manifestUrl.host, 400L)
        val request = Request.Builder().url(url).apply { etag?.let { header("If-None-Match", it) } }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        continuation.resume(read(response, limit))
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }
    }
}
