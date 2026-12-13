package com.raven.app.core.sitespi

import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@kotlinx.serialization.Serializable
data class SiteHttpResponse(
    val code: Int,
    val finalUrl: String,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: ByteArray = ByteArray(0),
    val fromCache: Boolean = false,
) {
    val isSuccessful: Boolean get() = code in 200..299

    fun bodyText(charset: Charset = Charsets.UTF_8): String = String(body, charset)

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    fun headers(name: String): List<String> =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()

    val contentRange: String? get() = header("Content-Range")

    val retryAfterSeconds: Long?
        get() {
            val raw = header("Retry-After")?.trim() ?: return null
            raw.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
            return runCatching {
                val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
                val targetMs = parser.parse(raw)?.time ?: return null
                ((targetMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            }.getOrNull()
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SiteHttpResponse) return false
        return code == other.code &&
            finalUrl == other.finalUrl &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            fromCache == other.fromCache
    }

    override fun hashCode(): Int {
        var result = code
        result = 31 * result + finalUrl.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        result = 31 * result + fromCache.hashCode()
        return result
    }
}
