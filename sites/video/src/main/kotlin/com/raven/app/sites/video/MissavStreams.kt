package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.Base62Packer

/**
 * MissAV single-pass Base62 HLS playlist / VTT sprite extraction.
 */
internal object MissavStreams {
    fun extractStreams(html: String): List<VideoStream> =
        extractStreamsAndVtt(html, MissavSitePlugin.BASE_URL).first

    fun extractStreamsAndVtt(
        html: String,
        assetOrigin: String = MissavSitePlugin.BASE_URL,
    ): Pair<List<VideoStream>, String?> {
        val candidates = Base62Packer.unpackAll(html) + html
        return checkNotNull(RustParsers.largeRequest(110, { strings(candidates) }) {
            fun resolveVtt(raw: String) = VideoSiteSupport.resolveAbsolute(assetOrigin, raw).ifBlank { null }
            var vtt = resolveVtt(text())
            val sources = buildList<VideoStream> {
                while (hasRemaining()) {
                    val quality = text()
                    val url = text()
                    if (quality.isEmpty()) {
                        if (vtt == null) vtt = resolveVtt(url)
                        continue
                    }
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
        }) { "Rust op 110 unavailable" }
    }
}
