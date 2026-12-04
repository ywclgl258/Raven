@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.media.MediaDataSource
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Permanent download caches by storage root and entry point for playback cache layers. */
class DownloadCaches(
    context: Context,
    private val storageRootManager: StorageRootManager,
    transportFactory: MediaTransportDataSourceFactory,
    applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val databaseProvider: DatabaseProvider = StandaloneDatabaseProvider(context.applicationContext),
) : Closeable {
    private val downloadCacheMap = LinkedHashMap<String, SimpleCache>()
    private val temporary = PlaybackTemporaryCaches(context.applicationContext, databaseProvider, applicationScope, dispatchers)
    private val sources = PlaybackDataSources(context.applicationContext, transportFactory, ::readCache, temporary)

    @Synchronized
    fun downloadCache(sourceRoot: String = ""): SimpleCache {
        val layout = storageRootManager.resolveSourceLayout(sourceRoot)
        return downloadCacheMap.getOrPut(layout.root.canonicalPath) {
            storageRootManager.ensure(layout.location)
            SimpleCache(
                layout.videoCacheDir,
                NoOpCacheEvictor(),
                databaseProvider,
                null,
                false,
                true,
            ).also { cache ->
                try {
                    cache.checkInitialization()
                } catch (error: Exception) {
                    tryMediaOperation("DownloadCache", "Could not release uninitialized download cache", cache::release)
                    throw error
                }
            }
        }
    }

    private fun candidateLayouts(sourceRoot: String): List<StorageLayout> =
        if (sourceRoot.isNotBlank()) {
            listOf(storageRootManager.resolveSourceLayout(sourceRoot))
        } else {
            (listOf(storageRootManager.layout()) + storageRootManager.readableLayouts())
                .distinctBy { it.root.canonicalPath }
        }

    @Synchronized
    private fun existingDownloadCache(layout: StorageLayout): SimpleCache? {
        val canonical = layout.root.canonicalPath
        downloadCacheMap[canonical]?.let { return it }
        val dir = layout.videoCacheDir
        if (!dir.isDirectory || dir.listFiles().orEmpty().isEmpty()) return null
        return downloadCache(layout.root.absolutePath)
    }

    private fun isCacheEntryComplete(cache: SimpleCache, key: String): Boolean {
        if (HlsDownloadSupport.hlsUri(cache, key) != null) return HlsDownloadSupport.isComplete(cache, key)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length <= 0L || !cache.isCached(key, 0L, length)) return false
        return cache.getCachedSpans(key)
            .filter { it.position < length }
            .all { span -> span.file?.let { f -> f.isFile && f.length() == span.length } == true }
    }

    fun isCached(key: String, sourceRoot: String = ""): Boolean =
        tryMediaOperation("DownloadCache", "Could not check for a complete download") {
            readCompleteDownloadCache(key, sourceRoot) != null
        } == true

    fun readCache(key: String, sourceRoot: String = ""): SimpleCache =
        readCompleteDownloadCache(key, sourceRoot) ?: downloadCache(sourceRoot)

    internal fun readCompleteDownloadCache(key: String, sourceRoot: String): SimpleCache? =
        candidateLayouts(sourceRoot)
            .mapNotNull(::existingDownloadCache)
            .firstOrNull { isCacheEntryComplete(it, key) }

    fun hlsUri(key: String, sourceRoot: String = ""): String? =
        HlsDownloadSupport.hlsUri(readCache(key, sourceRoot), key)

    fun removeDownload(key: String) {
        candidateLayouts("")
            .mapNotNull(::existingDownloadCache)
            .forEach { cache -> HlsDownloadSupport.remove(cache, key) }
    }

    fun discardDamagedSpans(key: String, sourceRoot: String = "") {
        HlsDownloadSupport.discardDamagedSpans(downloadCache(sourceRoot), key)
    }

    /** Migrates private spans and metadata into the existing shared Media3 cache. */
    suspend fun copyPrivateDownloadsToShared(
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ) {
        currentCoroutineContext().ensureActive()
        val source = existingDownloadCache(storageRootManager.layoutOf(StorageLocation.PRIVATE)) ?: return
        val target = downloadCache(storageRootManager.layoutOf(StorageLocation.SHARED).root.absolutePath)
        if (source !== target) copyDownloadCacheSpans(source, target, dispatchers.io, onProgress)
    }

    fun openHlsSeekSession(allowWrite: ((DataSpec) -> Boolean)? = null): HlsSeekSession =
        temporary.openHlsSeekSession(allowWrite)

    fun createHlsDataSourceFactory(
        offline: Boolean,
        siteId: SiteId?,
        sourceRoot: String = "",
        hlsKey: String,
        cacheStreaming: Boolean = false,
        hlsSeek: HlsSeekSession? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        incognito: Boolean = false,
    ): HlsDataSourceFactory = sources.hls(offline, siteId, sourceRoot, hlsKey, cacheStreaming, hlsSeek, extraHeaders, incognito)

    /** An offline data source reads only the permanent download cache. */
    fun createPlaybackDataSourceFactory(
        offline: Boolean = false,
        siteId: SiteId? = null,
        sourceRoot: String = "",
        hlsKey: String? = null,
        cacheStreaming: Boolean = false,
        sessionKey: String? = null,
        hlsSeek: HlsSeekSession? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        incognito: Boolean = false,
    ): DataSource.Factory = sources.playback(
        offline, siteId, sourceRoot, hlsKey, cacheStreaming, sessionKey, hlsSeek, extraHeaders, incognito,
    )

    /** Opens a preview reader only for complete progressive downloads. */
    fun openOfflineMp4MediaDataSource(cacheKey: String, sourceRoot: String = ""): MediaDataSource? {
        if (cacheKey.isBlank()) return null
        val cache = readCache(cacheKey, sourceRoot)
        if (HlsDownloadSupport.hlsUri(cache, cacheKey) != null || !isCacheEntryComplete(cache, cacheKey)) return null
        val totalLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        if (totalLength <= 0L) return null
        return OfflineMp4MediaDataSource(cache, cacheKey, totalLength)
    }

    fun streamingCacheBytes(): Long = temporary.streamingCacheBytes()

    fun seekCacheBytes(): Long = temporary.seekCacheBytes()

    fun clearStreamingCache() = temporary.clearStreamingCache()

    fun clearSeekCaches() = temporary.clearSeekCaches()

    fun clearFinishedPlaybackCaches(mediaKeys: Set<String>, cutoffMs: Long) =
        temporary.clearFinishedPlaybackCaches(mediaKeys, cutoffMs)

    @Synchronized
    override fun close() {
        downloadCacheMap.values.forEach {
            tryMediaOperation("DownloadCache", "Could not release download cache", it::release)
        }
        downloadCacheMap.clear()
        temporary.close()
    }

    companion object {
        const val STREAM_CACHE_MAX_BYTES: Long = 512L * 1024L * 1024L
        const val MP4_SEEK_CACHE_MAX_BYTES: Long = 64L * 1024L * 1024L
        const val HLS_SEEK_CACHE_MAX_BYTES: Long = 32L * 1024L * 1024L
    }
}
