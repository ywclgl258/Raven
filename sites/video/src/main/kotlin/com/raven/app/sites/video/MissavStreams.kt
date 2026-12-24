package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.Base62Packer

/**
 * MissAV single-pass Base62 HLS playlist / VTT sprite extraction.
 */
internal object MissavStreams {
    private val playlistRegex = Regex("""(https?://[^'"\s]+?/[0-9a-f-]{32,36}/playlist\.m3u8)""")
    private val namedSourceRegex =
        Regex("""source(\d{3,4})\s*=\s*['"](https?://[^'"\s]+\.m3u8[^'"\s]*)['"]""", RegexOption.IGNORE_CASE)
    private val vttUrlRegex = Regex("""(https?://[^'"\s]+\.vtt(?:\?[^'"\s]*)?)""", RegexOption.IGNORE_CASE)

    fun extractStreams(html: String): List<VideoStream> =
        extractStreamsAndVtt(html, MissavSitePlugin.BASE_URL).first

    fun extractStreamsAndVtt(
        html: String,
        assetOrigin: String = MissavSitePlugin.BASE_URL,
    ): Pair<List<VideoStream>, String?> {
        val unpackedBlocks = Base62Packer.unpackAll(html)
        val candidates = unpackedBlocks + html
        // HTML plus unpacked blocks can exceed 2 MiB including 4 bytes per string and the count.
        RustParsers.request(110, { strings(candidates) }) {
            val vtt = text().takeIf { it.isNotEmpty() }?.let {
                VideoSiteSupport.resolveAbsolute(assetOrigin, it).also { url -> require(url.isNotBlank()) }
            }
            val sources = buildList {
                while (hasRemaining()) {
                    val quality = text()
                    val url = text()
                    require(url.startsWith("http://", true) || url.startsWith("https://", true))
                    add(
                        VideoStream(
                            quality = quality,
                            label = if (quality == "auto") "自动" else quality,
                            url = url,
                            isHls = true,
                            mimeTypeHint = "application/vnd.apple.mpegurl",
                        ),
                    )
                }
            }
            sources to vtt
        }?.let { return it }
        val streams = LinkedHashMap<String, VideoStream>()
        var vttUrl: String? = null

        for (text in candidates) {
            if (vttUrl == null) {
                vttUrl = vttUrlRegex.find(text)?.groupValues?.get(1)
                    ?.let { VideoSiteSupport.resolveAbsolute(assetOrigin, it) }
                    ?.ifBlank { null }
            }
            findPlaylistUrl(text)?.let { playlistUrl ->
                streams.putIfAbsent(
                    "auto",
                    VideoStream(
                        quality = "auto",
                        label = "自动",
                        url = playlistUrl,
                        isHls = true,
                        mimeTypeHint = "application/vnd.apple.mpegurl",
                    ),
                )
            }
            for (match in namedSourceRegex.findAll(text)) {
                val rawTier = match.groupValues[1].toIntOrNull() ?: continue
                val streamUrl = match.groupValues[2].trim()
                val height = when {
                    rawTier >= 1200 -> 720
                    rawTier >= 800 -> 480
                    rawTier in 144..2160 -> rawTier
                    else -> 0
                }
                val label = if (height > 0) "${height}p" else "${rawTier}p"
                if (streams.values.none { it.url == streamUrl }) {
                    streams.putIfAbsent(
                        label,
                        VideoStream(
                            quality = label,
                            label = label,
                            url = streamUrl,
                            isHls = true,
                            mimeTypeHint = "application/vnd.apple.mpegurl",
                        ),
                    )
                }
            }
            if (streams.isNotEmpty() && text !== html) break
        }

        val ordered = streams.values.sortedWith(
            compareByDescending<VideoStream> { it.quality == "auto" }
                .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
        )
        return ordered to vttUrl
    }

    private fun findPlaylistUrl(text: String): String? =
        playlistRegex.find(text)?.groupValues?.get(1)
}
