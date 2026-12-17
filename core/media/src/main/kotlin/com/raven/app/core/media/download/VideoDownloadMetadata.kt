@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.core.net.toUri
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Serialized metadata embedded in Media3 [DownloadRequest.data]. */
@Serializable
data class VideoDownloadMeta(
    val siteId: SiteId,
    val mediaId: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val durationSeconds: Int? = null,
    val quality: String,
    val groupName: String = "",
    val priority: Int = 0,
    val createdAt: Long = 0L,
    val headers: Map<String, String> = emptyMap(),
    /** Legacy requests have no recorded method. */
    val isSiteDownload: Boolean? = null,
    val tags: List<TagRef> = emptyList(),
    val authors: List<AuthorRef> = emptyList(),
    val description: String = "",
)

internal class VideoDownloadMetadata(private val transport: MediaTransportDataSourceFactory) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val malformedMetadataReported = AtomicBoolean(false)

    fun decode(download: Download): VideoDownloadMeta? = decode(download.request.data)

    fun decode(data: ByteArray): VideoDownloadMeta? {
        if (data.isEmpty()) return null
        return try {
            json.decodeFromString(VideoDownloadMeta.serializer(), String(data, Charsets.UTF_8))
        } catch (error: IllegalArgumentException) {
            // Bad persisted requests may be decoded every time a foreground notification refreshes.
            if (malformedMetadataReported.compareAndSet(false, true)) {
                RavenLog.w("VideoDownloadEngine", "Unable to decode persisted download metadata", error)
            }
            null
        }
    }

    fun createRequest(id: String, meta: VideoDownloadMeta, stream: VideoStream): DownloadRequest {
        val headers = stream.headers.filterKeys { !MediaTransportDataSourceFactory.isCredentialHeader(it) }
        val requestMeta = meta.copy(headers = headers, isSiteDownload = stream.isSiteDownload)
        val mimeHint = transport.resolveMimeTypeHint(meta.siteId, stream.url, stream.mimeTypeHint)
        val request = DownloadRequest.Builder(id, stream.url.toUri())
            .setData(json.encodeToString(VideoDownloadMeta.serializer(), requestMeta).toByteArray(Charsets.UTF_8))
        if (mimeHint == MimeTypes.APPLICATION_M3U8 || stream.isHls) {
            request.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else {
            request.setCustomCacheKey(id)
        }
        return request.build()
    }
}

internal fun parseVideoDownloadSiteId(id: String): SiteId? {
    val siteId = id.substringBefore(':').takeIf { it.isNotBlank() } ?: return null
    return try {
        SiteId.of(siteId)
    } catch (_: IllegalArgumentException) {
        RavenLog.d("VideoDownloadMetadata", "Discarded unknown persisted site ID")
        null // Malformed or unrecognized persisted ID.
    }
}
