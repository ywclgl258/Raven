@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.raven.app.core.model.VideoStream

internal fun buildAudioMediaSource(
    context: Context,
    transportFactory: MediaTransportDataSourceFactory,
    request: AudioWorkPlayback,
    index: Int,
    stream: VideoStream,
): MediaSource {
    val mimeHint = transportFactory.resolveMimeTypeHint(request.siteId, stream.url, stream.mimeTypeHint)
    val label = request.trackLabels.getOrNull(index)?.takeIf { it.isNotBlank() }
        ?: if (request.streams.size > 1) "音轨 ${index + 1}" else request.title
    val item = MediaItem.Builder()
        .setUri(stream.url.toUri())
        .setMediaId("${request.mediaId}:$index")
        .setMimeType(mimeHint)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(label)
                .setArtist(request.title)
                .setArtworkUri(playbackArtworkUri(request.coverUrl))
                .build(),
        )
        .build()
    val localFile = stream.url.toUri().scheme?.lowercase() == "file"
    val factory = if (localFile) DefaultDataSource.Factory(context) else transportFactory.createFactory(request.siteId, stream.headers)
    val isHls = stream.isHls || mimeHint == MimeTypes.APPLICATION_M3U8
    return if (isHls) {
        HlsMediaSource.Factory(factory)
            .setAllowChunklessPreparation(true)
            .createMediaSource(item)
    } else {
        DefaultMediaSourceFactory(factory).createMediaSource(item)
    }
}
