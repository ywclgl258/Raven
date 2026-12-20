package com.raven.app.feature.settings

import com.raven.app.core.network.HostPacer
import java.io.IOException
import java.security.MessageDigest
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

private val HEX_DIGITS = "0123456789abcdef".toCharArray()

/** Hashes [bytes] in place without copying multi-megabyte package buffers into an intermediate ByteString. */
internal fun channelDigest(bytes: ByteArray): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
    val chars = CharArray(hash.size * 2)
    for (i in hash.indices) {
        val v = hash[i].toInt() and 0xff
        chars[i * 2] = HEX_DIGITS[v ushr 4]
        chars[i * 2 + 1] = HEX_DIGITS[v and 0x0f]
    }
    return String(chars)
}

internal const val GITHUB_SITE_ROOT =
    "https://raw.githubusercontent.com/ywclgl258/Raven-Plugins/main/android/v1"
internal val VPS_SITE_ROOT = RavenAppInfo.DEFAULT_MIRROR_RELEASES_API_BASE_URL.substringBeforeLast('/') + "/sites"

internal class SiteSources(client: OkHttpClient, pacer: HostPacer, vararg endpoints: String?) {
    private val channels = endpoints.filterNotNull().distinct().map { SignedChannel(client, pacer, it) }
    val hosts = channels.mapTo(mutableSetOf()) { it.manifestUrl.host }

    suspend fun <T : Any> firstAvailable(read: suspend (SignedChannel) -> T?): T? {
        var failure: Exception? = null
        for (channel in channels) {
            try {
                read(channel)?.let { return it }
            } catch (error: IOException) {
                failure = error
            } catch (error: IllegalArgumentException) {
                failure = error
            }
        }
        failure?.let { throw it }
        return null
    }
}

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
