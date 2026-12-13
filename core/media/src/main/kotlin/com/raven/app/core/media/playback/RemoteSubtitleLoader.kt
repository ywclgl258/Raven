package com.raven.app.core.media.playback

import androidx.core.net.toUri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Downloads a site-declared remote subtitle over HTTPS into validated bytes plus a resolved MIME type.
 * Parsing is left to [PlayerSubtitleSession] so it stays on the same path as a local pick.
 */
internal class RemoteSubtitleLoader(
    private val client: HttpClientAdapter,
    private val dispatchers: AppDispatchers,
) {
    suspend fun fetch(siteId: SiteId, subtitle: StreamSubtitle, headers: Map<String, String>): RemoteSubtitleBytes =
        withContext(dispatchers.io) {
            if (!UrlSanitizer.isHttpsUrl(subtitle.url)) throw IOException("字幕地址无效")
            val response = client.execute(
                SiteHttpRequest(
                    url = subtitle.url,
                    siteId = siteId,
                    kind = SiteRequestKind.MEDIA,
                    sessionScope = RequestSessionScope.ISOLATED,
                    allowCookies = false,
                    allowCache = false,
                    headers = headers,
                    rangeHeader = "bytes=0-$MAX_SUBTITLE_BYTES",
                ),
            )
            if (!response.isSuccessful) throw IOException("字幕请求失败（HTTP ${response.code}）")
            val bytes = response.body
            if (bytes.size > MAX_SUBTITLE_BYTES) throw IOException("字幕文件过大")
            RemoteSubtitleBytes(subtitle.url, bytes, resolveMime(subtitle, bytes))
        }

    /** Parses already-downloaded bytes; separated so it stays off the network coroutine and remains testable. */
    fun parse(bytes: RemoteSubtitleBytes, label: String): PlayerSubtitleDocument = try {
        PlayerSubtitleDocument(
            bytes.url.toUri(),
            bytes.mime,
            bytes.bytes,
            parseSubtitleDocument(label.ifBlank { "在线字幕" }, bytes.mime, bytes.bytes),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: UnsupportedSubtitleException) {
        RavenLog.w("PlayerSubtitle", "Site subtitle could not be parsed", error)
        throw error
    }

    private fun resolveMime(subtitle: StreamSubtitle, bytes: ByteArray): String {
        val ext = subtitle.format.lowercase().removePrefix(".")
        subtitleMimeTypes[ext]?.let { return it }
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart('\uFEFF')
        return when {
            head.startsWith("[Script Info]") || head.startsWith("[V4+ Styles]") -> "text/x-ssa"
            head.startsWith("WEBVTT") -> "text/vtt"
            else -> "application/x-subrip"
        }
    }
}

internal data class RemoteSubtitleBytes(
    val url: String,
    val bytes: ByteArray,
    val mime: String,
)
