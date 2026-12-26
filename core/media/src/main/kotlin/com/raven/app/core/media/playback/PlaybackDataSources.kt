@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import com.raven.app.core.model.SiteId

/** Assembles the per-request chain while preserving the offline and incognito policies. */
internal class PlaybackDataSources(
    private val context: Context,
    private val transport: MediaTransportDataSourceFactory,
    private val readCache: (key: String, sourceRoot: String) -> SimpleCache,
    private val temporary: PlaybackTemporaryCaches,
) {
    fun hls(
        offline: Boolean,
        siteId: SiteId?,
        sourceRoot: String,
        hlsKey: String,
        cacheStreaming: Boolean,
        hlsSeek: HlsSeekSession?,
        extraHeaders: Map<String, String>,
        incognito: Boolean,
    ): HlsDataSourceFactory {
        val media = playback(
            offline, siteId, sourceRoot, hlsKey, cacheStreaming, extraHeaders = extraHeaders, incognito = incognito,
        )
        val seekMedia = if (incognito) null else hlsSeek?.let { session ->
            playback(offline, siteId, sourceRoot, hlsKey, cacheStreaming, hlsSeek = session, extraHeaders = extraHeaders)
        }
        val liveManifest = if (offline) null else network(siteId, extraHeaders)
        return HlsDataSourceFactory { dataType ->
            val factory = when (dataType) {
                C.DATA_TYPE_MANIFEST -> liveManifest ?: media
                C.DATA_TYPE_MEDIA -> seekMedia ?: media
                else -> media
            }
            factory.createDataSource()
        }
    }

    fun playback(
        offline: Boolean,
        siteId: SiteId?,
        sourceRoot: String,
        hlsKey: String?,
        cacheStreaming: Boolean,
        sessionKey: String? = null,
        hlsSeek: HlsSeekSession? = null,
        extraHeaders: Map<String, String>,
        incognito: Boolean = false,
    ): DataSource.Factory {
        val cacheKeys = hlsKey?.let(HlsDownloadSupport::cacheKeyFactory) ?: CacheKeyFactory.DEFAULT
        val resolvedHlsCache by lazy { readCache(hlsKey.orEmpty(), sourceRoot) }
        val upstream = when {
            offline -> null
            incognito -> network(siteId, extraHeaders)
            else -> onlineUpstream(siteId, extraHeaders, hlsSeek, cacheKeys, cacheStreaming)
        }
        val effectiveSeekKey = sessionKey.takeUnless { offline || incognito }
        return DataSource.Factory {
            LayeredPlaybackDataSource { spec ->
                val cache = if (hlsKey != null) resolvedHlsCache else readCache(spec.key.orEmpty(), sourceRoot)
                val download = readOnlyCacheDataSource(cache, upstream).setCacheKeyFactory(cacheKeys)
                val factory = if (effectiveSeekKey != null && spec.length != 0L) {
                    cacheLayer(temporary.mp4SeekCache(effectiveSeekKey), { effectiveSeekKey }, download, write = true)
                } else {
                    download
                }
                factory.createDataSource()
            }
        }
    }

    private fun onlineUpstream(
        siteId: SiteId?,
        extraHeaders: Map<String, String>,
        hlsSeek: HlsSeekSession?,
        cacheKeys: CacheKeyFactory,
        cacheStreaming: Boolean,
    ): DataSource.Factory {
        val http = network(siteId, extraHeaders)
        val base = hlsSeek?.wrapUpstream(http) ?: http
        return DataSource.Factory {
            val streamCache = temporary.streamingCache(cacheStreaming)
            val factory = if (streamCache != null) {
                cacheLayer(streamCache, cacheKeys, base, write = cacheStreaming)
            } else {
                base
            }
            factory.createDataSource()
        }
    }

    private fun network(siteId: SiteId?, headers: Map<String, String>): DataSource.Factory {
        val http = transport.createFactory(siteId = siteId, extraHeaders = headers)
        // HLS child URIs must not select file/content or another Android data source.
        return if (transport.usesSignedOrigins(siteId)) http else DefaultDataSource.Factory(context, http)
    }

    private fun cacheLayer(
        cache: SimpleCache,
        cacheKeys: CacheKeyFactory,
        upstream: DataSource.Factory,
        write: Boolean,
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setCacheKeyFactory(cacheKeys)
        .setCacheWriteDataSinkFactory(if (write) CacheDataSink.Factory().setCache(cache) else null)
        .setUpstreamDataSourceFactory(upstream)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
}

/** Chooses the persistent cache and optional seek layer at open, once the request key is known. */
private class LayeredPlaybackDataSource(private val createSource: (DataSpec) -> DataSource) : DataSource {
    private var active: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        active?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = createSource(dataSpec)
        active = source
        listeners.forEach(source::addTransferListener)
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }
}

internal fun readOnlyCacheDataSource(
    cache: SimpleCache,
    upstream: DataSource.Factory? = null,
): CacheDataSource.Factory = CacheDataSource.Factory()
    .setCache(cache)
    .setCacheWriteDataSinkFactory(null)
    .setUpstreamDataSourceFactory(upstream)
