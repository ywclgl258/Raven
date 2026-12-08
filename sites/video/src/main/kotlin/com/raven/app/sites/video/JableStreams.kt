package com.raven.app.sites.video

import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import org.jsoup.Jsoup
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Jable MacCMS player HLS stream extraction.
 */
internal object JableStreams {
    private val playerUrlRegex = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"")
    private val playerEncryptRegex = Regex("\"encrypt\"\\s*:\\s*\"?(\\d+)\"?")

    /**
     * Extracts the `player_aaaa` JS object via string-aware brace balancing ([JsExtractor.extractBraceObject]),
     * decodes MacCMS `encrypt` modes (0 plain, 1 URL-encoded, 2 Base64 + URL-encoded),
     * and falls back to `hlsUrl` JS var or `<video><source>` if absent.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun extractStreams(html: String): List<VideoStream> {
        val playerObj = JsExtractor.extractBraceObject(html, "player_aaaa")
        val candidateUrl = if (playerObj != null) {
            val rawUrl = playerUrlRegex.find(playerObj)?.groupValues?.get(1)
            val encryptMode = playerEncryptRegex.find(playerObj)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            rawUrl?.let { decodeMacCmsUrl(JsExtractor.unescapeJsString(it).trim(), encryptMode) }
        } else {
            null
        } ?: JsExtractor.extractJsStringVar(html, "hlsUrl")?.trim()
            ?: Jsoup.parse(html).selectFirst("video source[src], video[src]")?.attr("src")?.trim()

        if (candidateUrl.isNullOrBlank()) return emptyList()
        if (!candidateUrl.startsWith("http://") && !candidateUrl.startsWith("https://")) return emptyList()
        val isHls = candidateUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
            candidateUrl.contains(".m3u8", ignoreCase = true)
        return listOf(
            VideoStream(
                quality = "auto",
                label = "自动",
                url = candidateUrl,
                isHls = isHls,
                mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
            ),
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeMacCmsUrl(raw: String, encryptMode: Int): String = when (encryptMode) {
        1 -> HtmlUrlCleaner.decodeUrlComponent(raw)
        2 -> runCatching {
            val decoded = String(Base64.decode(raw), Charsets.UTF_8)
            HtmlUrlCleaner.decodeUrlComponent(decoded)
        }.getOrElse { raw }
        else -> raw
    }
}
