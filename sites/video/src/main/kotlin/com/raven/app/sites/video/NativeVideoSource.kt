package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.VideoStream
import org.jsoup.nodes.Element

internal const val HLS_VIDEO_MIME = "application/vnd.apple.mpegurl"
private val videoMimeByExtension = mapOf("m3u8" to HLS_VIDEO_MIME, "mp4" to "video/mp4", "webm" to "video/webm")
private val videoMimeByType = videoMimeByExtension.values.associateWith { it } + ("application/x-mpegurl" to HLS_VIDEO_MIME)

internal data class NativeVideoSource(
    val url: String,
    val declaredType: String = "",
    val quality: String = "",
    val isSiteDownload: Boolean = false,
)

/** The original URL, including any temporary signature, stays on the platform side. */
internal fun List<NativeVideoSource>.rankedStreams(operation: Int, originalHeight: Int = 0): List<VideoStream>? =
    RustParsers.request(operation, {
        int(originalHeight)
        int(size)
        forEach { source ->
            val path = source.url.substringBefore('?')
            text((if (operation == 125) path else path.substringBefore('#')).substringAfterLast('/'))
            text(source.quality)
            text(source.declaredType)
            int(if (source.isSiteDownload) 1 else 0)
        }
    }) {
        val sources = this@rankedStreams
        buildList {
            while (hasRemaining()) {
                val index = int()
                require(index in sources.indices)
                val source = sources[index]
                val quality = text()
                val label = text()
                val mime = text().ifBlank { null }
                add(
                    VideoStream(
                        quality = quality,
                        label = label,
                        url = source.url,
                        isHls = mime == HLS_VIDEO_MIME,
                        mimeTypeHint = mime,
                        isSiteDownload = source.isSiteDownload,
                    ),
                )
            }
        }
    }

internal fun Element.declaredVideoSources(): Sequence<NativeVideoSource> =
    (sequenceOf(this) + children().asSequence().filter { it.normalName() == "source" })
        .map { NativeVideoSource(it.attr("src"), it.attr("type")) }
        .filter { it.url.isNotBlank() }

/** Pass only URLs accepted by the calling site's existing media policy. */
internal fun nativeVideoStream(url: String, declaredType: String = "", quality: String = ""): VideoStream? {
    val path = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
    val mime = videoMimeByExtension[path.substringAfterLast('.', "").lowercase()]
        ?: videoMimeByType[declaredType.substringBefore(';').trim().lowercase()]
        ?: return null
    return VideoStream(
        quality = quality.ifBlank { "auto" },
        label = quality.ifBlank { "自动" },
        url = url,
        isHls = mime == HLS_VIDEO_MIME,
        mimeTypeHint = mime,
    )
}
