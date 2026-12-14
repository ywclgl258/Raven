package com.raven.app.sites.video

import com.raven.app.core.model.VideoStream
import org.jsoup.nodes.Element

internal const val HLS_VIDEO_MIME = "application/vnd.apple.mpegurl"
private val videoMimeByExtension = mapOf("m3u8" to HLS_VIDEO_MIME, "mp4" to "video/mp4", "webm" to "video/webm")
private val videoMimeByType = videoMimeByExtension.values.associateWith { it } + ("application/x-mpegurl" to HLS_VIDEO_MIME)

internal data class NativeVideoSource(val url: String, val declaredType: String = "", val quality: String = "")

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
