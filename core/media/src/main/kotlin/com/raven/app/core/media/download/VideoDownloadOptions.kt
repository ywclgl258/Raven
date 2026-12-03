package com.raven.app.core.media.download

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.media.playback.StreamSelector
import com.raven.app.core.model.VideoStream

/** Keeps the first eligible stream for each cache quality, giving site download links precedence. */
fun videoDownloadOptions(streams: List<VideoStream>): List<VideoStream> {
    if (streams.isEmpty()) return emptyList()
    val options = LinkedHashMap<String, VideoStream>()
    for (stream in streams) {
        if (!isVideoDownloadCandidate(stream)) continue
        val quality = videoDownloadQualityKey(stream)
        val existing = options[quality]
        if (existing == null || (stream.isSiteDownload && !existing.isSiteDownload)) {
            options[quality] = stream
        }
    }
    return options.values.toList()
}

fun preferredVideoDownloadOption(options: List<VideoStream>, preferredQuality: String): VideoStream? {
    val preferredSources = if (options.any(VideoStream::isSiteDownload)) {
        options.filter(VideoStream::isSiteDownload)
    } else {
        options
    }
    return StreamSelector.preferred(preferredSources, preferredQuality)
}

internal fun videoDownloadQualityKey(stream: VideoStream): String =
    stream.quality.ifBlank { stream.label.ifBlank { "default" } }

internal fun selectVideoDownloadRetryStream(
    streams: List<VideoStream>,
    quality: String,
    isSiteDownload: Boolean?,
): VideoStream? = streams.firstOrNull { stream ->
    val sameQuality = videoDownloadQualityKey(stream).equals(quality, ignoreCase = true)
    val matches = if (isSiteDownload == null) {
        sameQuality || stream.label.equals(quality, ignoreCase = true)
    } else {
        sameQuality && stream.isSiteDownload == isSiteDownload
    }
    matches && isVideoDownloadCandidate(stream)
}

private fun isVideoDownloadCandidate(stream: VideoStream): Boolean =
    !stream.isPreviewOnly && stream.url == stream.url.trim() && UrlSanitizer.isSafeHttpUrl(stream.url, allowHttp = true)
