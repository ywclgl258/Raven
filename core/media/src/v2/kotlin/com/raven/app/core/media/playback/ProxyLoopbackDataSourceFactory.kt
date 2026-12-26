@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.RavenHttpClient
import java.net.URI

/**
 * Builds Media3 [MediaSource] instances strictly routed through:
 * 1. Read-only [LegacyMedia3OfflineBridge] for `raven-legacy-cache:///` URIs,
 * 2. Authenticated `http://127.0.0.1:<port>/...` loopback streams served by Rust `raven-media-proxy`,
 * 3. Direct local `file://` / `content://` / absolute paths.
 *
 * Refuses any direct external HTTP(S) URI so online traffic never bypasses `raven-media-proxy`.
 */
class ProxyLoopbackDataSourceFactory(
    private val context: Context,
    private val mediaHttpClient: RavenHttpClient,
    private val legacyOfflineBridge: LegacyMedia3OfflineBridge,
) {
    fun createLoopbackHttpFactory(): DataSource.Factory = DataSource.Factory {
        RustMediaDataSource(mediaHttpClient, SiteNetworkProfile.DEFAULT_MOBILE_UA, emptyMap(), tagRequest = { request ->
            require(isLoopbackProxyUrl(request.url.toString()))
            request
        })
    }

    fun buildMediaSource(
        uri: String,
        subtitles: List<MediaItem.SubtitleConfiguration> = emptyList(),
        sourceRoot: String = "",
        forceHls: Boolean = false,
    ): MediaSource {
        LegacyMedia3OfflineBridge.parseLegacyCacheKey(uri)?.let { cacheKey ->
            return buildLegacyOfflineSource(cacheKey, sourceRoot, subtitles)
        }
        val mediaItem = MediaItem.Builder()
            .setUri(uri.toUri())
            .setSubtitleConfigurations(subtitles)
            .build()
        return when {
            isLoopbackProxyUrl(uri) -> {
                val httpFactory = createLoopbackHttpFactory()
                if (forceHls || looksLikeHls(uri)) {
                    HlsMediaSource.Factory(httpFactory).createMediaSource(mediaItem)
                } else {
                    DefaultMediaSourceFactory(httpFactory).createMediaSource(mediaItem)
                }
            }
            isLocalFileUri(uri) -> {
                DefaultMediaSourceFactory(DefaultDataSource.Factory(context)).createMediaSource(mediaItem)
            }
            else -> throw IllegalArgumentException(
                "Refusing non-loopback network URI on Media3 proxy path: $uri",
            )
        }
    }

    private fun buildLegacyOfflineSource(
        cacheKey: String,
        sourceRoot: String,
        subtitles: List<MediaItem.SubtitleConfiguration>,
    ): MediaSource {
        val spec = legacyOfflineBridge.openReadOnlyPlayback(cacheKey, sourceRoot)
            ?: error("Legacy offline cache entry not found or incomplete: $cacheKey")
        val item = MediaItem.Builder()
            .setUri(spec.uri.toUri())
            .setCustomCacheKey(spec.cacheKey)
            .setSubtitleConfigurations(subtitles)
            .build()
        val hlsFactory = spec.hlsDataSourceFactory
        return if (spec.isHls && hlsFactory != null) {
            HlsMediaSource.Factory(hlsFactory).createMediaSource(item)
        } else {
            ProgressiveMediaSource.Factory(spec.dataSourceFactory).createMediaSource(item)
        }
    }

    companion object {
        fun isLoopbackProxyUrl(url: String): Boolean {
            val parsed = runCatching { URI(url) }.getOrNull() ?: return false
            return parsed.scheme.equals("http", ignoreCase = true) &&
                parsed.host == "127.0.0.1" &&
                parsed.port in 1..65535 &&
                !parsed.path.isNullOrBlank()
        }

        fun looksLikeHls(url: String): Boolean {
            val path = url.substringBefore('?').substringBefore('#')
            return path.endsWith(".m3u8", ignoreCase = true)
        }

        private fun isLocalFileUri(uri: String): Boolean =
            uri.startsWith("file://") || uri.startsWith("content://") || uri.startsWith("/")
    }
}
