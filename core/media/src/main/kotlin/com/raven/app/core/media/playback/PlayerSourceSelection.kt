@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.exoplayer.source.MediaSource
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.sourceId
import java.io.File

/** The active source parameters shared by replacement, LAN cast and local seek preview. */
internal data class PlayerSourceSelection(
    val siteId: SiteId,
    val mediaId: String,
    val stream: VideoStream,
    val title: String,
    val artworkUrl: String,
    val download: Download? = null,
    val localFile: File? = null,
    val streamCacheEnabled: Boolean = false,
    val seekCacheEnabled: Boolean = false,
) {
    data class Download(val key: String, val sourceRoot: String)

    val onlineCacheKey: String
        get() {
            val quality = stream.quality.ifBlank { stream.label }
            val key = stream.sourceId?.let { "source:$it:$quality" } ?: quality
            return PlayerSessionController.cacheKey(siteId, mediaId, key)
        }

    fun assemble(sources: PlayerMediaSourceAssembler, incognito: Boolean): MediaSource {
        localFile?.let { return sources.local(siteId, mediaId, it, title, artworkUrl) }
        download?.let { return sources.offline(siteId, mediaId, stream, it.key, it.sourceRoot, title, artworkUrl) }
        return sources.online(
            siteId = siteId,
            mediaId = mediaId,
            stream = stream,
            cacheKey = onlineCacheKey,
            streamCacheEnabled = streamCacheEnabled && !incognito,
            seekCacheEnabled = seekCacheEnabled && !incognito,
            title = title,
            artworkUrl = artworkUrl,
            incognito = incognito,
        )
    }

    fun castSource(snapshot: PlayerEngineState): LanCastSource? {
        val current = snapshot.currentStream ?: return null
        return when {
            snapshot.isLocal -> localFile?.let { LanCastSource.LocalFile(it.absolutePath, current.mimeTypeHint) }
            snapshot.isOffline -> download?.let { LanCastSource.Cached(it.key, it.sourceRoot, current.mimeTypeHint) }
            else -> LanCastSource.Remote(current.url, snapshot.siteId, current.headers, current.isHls, current.mimeTypeHint)
        }
    }

    fun seekPreview(caches: DownloadCaches, dispatchers: AppDispatchers, offline: Boolean): LocalSeekPreviewDecoder? {
        val file = localFile
        if (file != null && file.isFile && file.canRead()) return LocalSeekPreviewDecoder.forLocalFile(file, dispatchers)
        val cached = download ?: return null
        if (!offline || cached.key.isBlank()) return null
        return LocalSeekPreviewDecoder.forOfflineMp4(caches, cached.key, cached.sourceRoot, dispatchers)
    }
}
