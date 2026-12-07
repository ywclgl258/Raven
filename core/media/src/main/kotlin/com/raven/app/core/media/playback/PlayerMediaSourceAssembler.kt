@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import java.io.File

internal class PlayerMediaSourceAssembler(
    private val context: Context,
    private val caches: DownloadCaches,
    private val transport: MediaTransportDataSourceFactory,
) {
    private var hlsSeekSession: HlsSeekSession? = null

    fun online(
        siteId: SiteId,
        mediaId: String,
        stream: VideoStream,
        cacheKey: String,
        streamCacheEnabled: Boolean,
        seekCacheEnabled: Boolean,
        title: String,
        artworkUrl: String,
        incognito: Boolean = false,
    ): MediaSource {
        close()
        val effectiveStreamCache = streamCacheEnabled && !incognito
        val effectiveSeekCache = seekCacheEnabled && !incognito
        val mimeHint = transport.resolveMimeTypeHint(siteId, stream.url, stream.mimeTypeHint)
        val mediaItem = mediaItem(siteId, mediaId, stream.url.toUri(), title, artworkUrl)
            .setCustomCacheKey(cacheKey)
            .setMimeType(mimeHint)
            .build()
        val isDash = mimeHint == MimeTypes.APPLICATION_MPD || stream.url.substringBefore('?').endsWith(".mpd", ignoreCase = true)
        if (isDash) {
            val factory = caches.createPlaybackDataSourceFactory(
                offline = false,
                siteId = siteId,
                cacheStreaming = effectiveStreamCache,
                sessionKey = if (effectiveSeekCache) seekSessionKey(cacheKey, stream.url) else null,
                extraHeaders = stream.headers,
                incognito = incognito,
            )
            return DashMediaSource.Factory(factory).createMediaSource(
                mediaItem.buildUpon().setMimeType(MimeTypes.APPLICATION_MPD).build(),
            )
        }
        if (stream.isHls || mimeHint == MimeTypes.APPLICATION_M3U8) {
            val hlsSeek = if (effectiveSeekCache) {
                caches.openHlsSeekSession().also { hlsSeekSession = it }
            } else {
                null
            }
            val factory = caches.createHlsDataSourceFactory(
                offline = false,
                siteId = siteId,
                hlsKey = cacheKey,
                cacheStreaming = effectiveStreamCache,
                hlsSeek = hlsSeek,
                extraHeaders = stream.headers,
                incognito = incognito,
            )
            return HlsMediaSource.Factory(factory).apply {
                setAllowChunklessPreparation(true)
                if (hlsSeek != null) setPlaylistParserFactory(hlsSeek.playlistParserFactory)
            }.createMediaSource(mediaItem)
        }
        val factory = caches.createPlaybackDataSourceFactory(
            offline = false,
            siteId = siteId,
            cacheStreaming = effectiveStreamCache,
            sessionKey = if (effectiveSeekCache) seekSessionKey(cacheKey, stream.url) else null,
            extraHeaders = stream.headers,
            incognito = incognito,
        )
        return DefaultMediaSourceFactory(factory).createMediaSource(mediaItem)
    }

    fun offline(
        siteId: SiteId,
        mediaId: String,
        stream: VideoStream,
        cacheKey: String,
        sourceRoot: String,
        title: String,
        artworkUrl: String,
    ): MediaSource {
        close()
        val item = mediaItem(siteId, mediaId, stream.url.toUri(), title, artworkUrl)
        return if (stream.isHls) {
            val factory = caches.createHlsDataSourceFactory(
                offline = true,
                siteId = siteId,
                sourceRoot = sourceRoot,
                hlsKey = cacheKey,
            )
            HlsMediaSource.Factory(factory).createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
        } else {
            val factory = caches.createPlaybackDataSourceFactory(
                offline = true,
                siteId = siteId,
                sourceRoot = sourceRoot,
            )
            DefaultMediaSourceFactory(factory).createMediaSource(item.setCustomCacheKey(cacheKey).build())
        }
    }

    fun local(siteId: SiteId, mediaId: String, file: File, title: String, artworkUrl: String): MediaSource {
        close()
        return DefaultMediaSourceFactory(DefaultDataSource.Factory(context))
            .createMediaSource(mediaItem(siteId, mediaId, Uri.fromFile(file), title, artworkUrl).build())
    }

    fun withSubtitle(video: MediaSource, document: PlayerSubtitleDocument?): MediaSource {
        if (document == null) return video
        val subtitleItem = MediaItem.fromUri(document.configuration.uri)
        val format = document.format()
        // Serve the validated snapshot locally. Online headers and cache factories belong to the video only.
        val subtitle = ProgressiveMediaSource.Factory(
            DataSource.Factory { ByteArrayDataSource(document.bytes) },
            ExtractorsFactory {
                arrayOf(SubtitleExtractor(DefaultSubtitleParserFactory().create(format), format))
            },
        ).createMediaSource(subtitleItem)
        return MergingMediaSource(video, subtitle)
    }

    fun close() {
        val session = hlsSeekSession ?: return
        try {
            tryMediaOperation("Player", "Could not close HLS seek session", session::close)
        } finally {
            hlsSeekSession = null
        }
    }

    private fun mediaItem(
        siteId: SiteId,
        mediaId: String,
        uri: Uri,
        title: String,
        artworkUrl: String,
    ): MediaItem.Builder = MediaItem.Builder()
        .setUri(uri)
        .setMediaId("${siteId.value}:$mediaId")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title.ifBlank { mediaId })
                .setArtist(siteId.value)
                .setArtworkUri(playbackArtworkUri(artworkUrl))
                .build(),
        )
}

internal fun playbackArtworkUri(url: String): Uri? = url.toUri().takeIf {
    it.scheme.equals("https", ignoreCase = true) ||
        it.scheme.equals("http", ignoreCase = true) ||
        it.scheme.equals("file", ignoreCase = true)
}

private fun seekSessionKey(cacheKey: String, streamUrl: String): String =
    "$cacheKey#${streamUrl.hashCode().toUInt().toString(16)}"
