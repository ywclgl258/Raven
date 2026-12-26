package com.raven.app.feature.settings

import com.raven.app.core.common.RustParsers
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.executeExternalPublicGet
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request
import okhttp3.Response

internal fun channelDigest(bytes: ByteArray): String =
    requireNotNull(RustParsers.binary(651, bytes) { text() }) { "Invalid signed channel payload" }

internal const val GITHUB_SITE_ROOT =
    "https://raw.githubusercontent.com/ywclgl258/Raven-Plugins/main/android/v1"
internal val VPS_SITE_ROOT = RavenAppInfo.DEFAULT_MIRROR_RELEASES_API_BASE_URL.substringBeforeLast('/') + "/sites"

internal class SiteSources(client: RavenHttpClient, pacer: HostPacer, vararg endpoints: String?) {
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
internal class SignedChannel(client: RavenHttpClient, private val pacer: HostPacer, endpoint: String) {
    val manifestUrl = endpoint.toHttpUrl()
    private val transport = client.copy(
        cookieJar = CookieJar.NO_COOKIES,
        followRedirects = false,
        followSslRedirects = false,
    )

    data class Download(val code: Int, val bytes: ByteArray, val etag: String?)

    private fun read(response: Response, limit: Int): Download {
        val code = response.code
        if (code == 304 || code == 404) return Download(code, byteArrayOf(), null)
        if (code >= 500 || code == 429) throw IOException("Update service HTTP $code")
        require(code == 200) { "Update endpoint HTTP $code" }
        val source = response.body.source()
        require(!source.request(limit + 1L)) { "Update response exceeds limit" }
        return Download(code, source.readByteArray(), response.header("ETag")?.takeIf { it.length <= 256 })
    }

    suspend fun fetch(url: String, limit: Int, etag: String? = null): Download {
        require(url.toHttpUrl().let { it.scheme == manifestUrl.scheme && it.host == manifestUrl.host && it.port == manifestUrl.port })
        pacer.pace(manifestUrl.host, 400L)
        val request = Request.Builder().url(url).apply { etag?.let { header("If-None-Match", it) } }.build()
        return withContext(Dispatchers.IO) {
            // Let read enforce the limit so an oversized package remains a validation failure.
            executeExternalPublicGet(transport, request, limit = 0, followRedirects = false) { read(it, limit) }
        }
    }
}
