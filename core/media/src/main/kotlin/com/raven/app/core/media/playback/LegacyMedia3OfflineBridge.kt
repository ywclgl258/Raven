@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.media.MediaDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsDataSourceFactory

/** Metadata snapshot for a complete v1 Media3 `SimpleCache` offline video entry. */
data class LegacyOfflineVideoDescriptor(
    val cacheKey: String,
    val sourceRoot: String,
    val isHls: Boolean,
    val hlsManifestUri: String?,
    val contentLengthBytes: Long,
)

/** Strictly read-only Media3 playback specification backed by an existing v1 `SimpleCache`. */
data class LegacyOfflinePlaybackSpec(
    val cacheKey: String,
    val uri: String,
    val isHls: Boolean,
    val dataSourceFactory: DataSource.Factory,
    val hlsDataSourceFactory: HlsDataSourceFactory?,
)

/** Narrow testable boundary over [DownloadCaches] so JVM unit tests need no Android `SimpleCache`. */
internal interface LegacySimpleCacheStore {
    fun probe(cacheKey: String, sourceRoot: String): LegacyOfflineVideoDescriptor?
    fun openReadOnlySpec(cacheKey: String, sourceRoot: String): LegacyOfflinePlaybackSpec?
    fun removeDownload(cacheKey: String)
    fun openOfflineMp4Preview(cacheKey: String, sourceRoot: String): MediaDataSource?
}

private class DownloadCachesLegacyStore(
    private val downloadCaches: DownloadCaches,
) : LegacySimpleCacheStore {
    private fun findComplete(cacheKey: String, sourceRoot: String): SimpleCache? =
        downloadCaches.readCompleteDownloadCache(cacheKey, sourceRoot)

    override fun probe(cacheKey: String, sourceRoot: String): LegacyOfflineVideoDescriptor? {
        val cache = findComplete(cacheKey, sourceRoot) ?: return null
        val hlsUri = HlsDownloadSupport.hlsUri(cache, cacheKey)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        return LegacyOfflineVideoDescriptor(
            cacheKey = cacheKey,
            sourceRoot = sourceRoot,
            isHls = hlsUri != null,
            hlsManifestUri = hlsUri,
            contentLengthBytes = length.coerceAtLeast(0L),
        )
    }

    override fun openReadOnlySpec(cacheKey: String, sourceRoot: String): LegacyOfflinePlaybackSpec? {
        val cache = findComplete(cacheKey, sourceRoot) ?: return null
        val hlsUri = HlsDownloadSupport.hlsUri(cache, cacheKey)
        val readOnly = readOnlyCacheDataSource(cache, upstream = null)
        return if (hlsUri != null) {
            val hlsReadOnly = readOnly.setCacheKeyFactory(HlsDownloadSupport.cacheKeyFactory(cacheKey))
            LegacyOfflinePlaybackSpec(
                cacheKey = cacheKey,
                uri = hlsUri,
                isHls = true,
                dataSourceFactory = hlsReadOnly,
                hlsDataSourceFactory = HlsDataSourceFactory { hlsReadOnly.createDataSource() },
            )
        } else {
            LegacyOfflinePlaybackSpec(
                cacheKey = cacheKey,
                uri = "${LegacyMedia3OfflineBridge.LEGACY_CACHE_URI_PREFIX}$cacheKey",
                isHls = false,
                dataSourceFactory = readOnly,
                hlsDataSourceFactory = null,
            )
        }
    }

    override fun removeDownload(cacheKey: String) = downloadCaches.removeDownload(cacheKey)

    override fun openOfflineMp4Preview(cacheKey: String, sourceRoot: String): MediaDataSource? =
        downloadCaches.openOfflineMp4MediaDataSource(cacheKey, sourceRoot)
}

/**
 * Read-only bridge exposing legacy v1 Media3 `SimpleCache` offline videos (both HLS and progressive
 * MP4) to the v2 playback path. Guarantees zero upstream network traffic and zero cache writes;
 * supports safe deletion once a user removes a legacy entry.
 */
class LegacyMedia3OfflineBridge internal constructor(
    private val store: LegacySimpleCacheStore,
) {
    constructor(downloadCaches: DownloadCaches) : this(DownloadCachesLegacyStore(downloadCaches))

    fun probe(cacheKey: String, sourceRoot: String = ""): LegacyOfflineVideoDescriptor? {
        if (cacheKey.isBlank()) return null
        return store.probe(cacheKey, sourceRoot)
    }

    fun openReadOnlyPlayback(cacheKey: String, sourceRoot: String = ""): LegacyOfflinePlaybackSpec? {
        if (cacheKey.isBlank()) return null
        return store.openReadOnlySpec(cacheKey, sourceRoot)
    }

    fun deleteLegacyVideo(cacheKey: String): Boolean {
        if (cacheKey.isBlank()) return false
        store.removeDownload(cacheKey)
        return probe(cacheKey) == null
    }

    fun openOfflineMp4PreviewSource(cacheKey: String, sourceRoot: String = ""): MediaDataSource? {
        if (cacheKey.isBlank()) return null
        return store.openOfflineMp4Preview(cacheKey, sourceRoot)
    }

    companion object {
        const val LEGACY_CACHE_URI_PREFIX: String = "raven-legacy-cache:///"

        fun parseLegacyCacheKey(uri: String): String? =
            uri.takeIf { it.startsWith(LEGACY_CACHE_URI_PREFIX) }
                ?.removePrefix(LEGACY_CACHE_URI_PREFIX)
                ?.takeIf { it.isNotBlank() }
    }
}
