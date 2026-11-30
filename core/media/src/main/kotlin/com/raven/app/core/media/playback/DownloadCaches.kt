@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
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
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 4-tier isolated Media3 [SimpleCache] manager:
 *
 * 1. **Permanent download cache** (per storage root, `NoOpCacheEvictor`): offline playback sets
 *    `upstreamDataSourceFactory = null` so offline playback NEVER falls back to network.
 * 2. **Optional stream cache** (`512 MiB` LRU): read-only unless `cacheStreaming == true`.
 * 3. **Session MP4 seek cache** (`64 MiB` LRU): cleared automatically whenever `sessionKey` switches.
 * 4. **Session HLS VOD seek cache** (`32 MiB` LRU): cleared on cold init and per-session via [HlsSeekSession].
 */
class DownloadCaches(
    private val context: Context,
    private val storageRootManager: StorageRootManager,
    private val transportFactory: MediaTransportDataSourceFactory,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val databaseProvider: DatabaseProvider = StandaloneDatabaseProvider(context.applicationContext),
) : Closeable {
    private val appContext = context.applicationContext
    private val downloadCacheMap = LinkedHashMap<String, SimpleCache>()
    private val streamCacheDir = File(appContext.cacheDir, "raven-streams")
    private val seekCacheDir = File(appContext.cacheDir, "raven-seeks")
    private val hlsSeekCacheDir = File(appContext.cacheDir, "raven-hls-seeks")

    private val streamCacheLazy = lazy {
        SimpleCache(
            streamCacheDir,
            LeastRecentlyUsedCacheEvictor(STREAM_CACHE_MAX_BYTES),
            databaseProvider,
        )
    }

    private val seekCacheLazy = lazy {
        SimpleCache(
            seekCacheDir,
            LeastRecentlyUsedCacheEvictor(MP4_SEEK_CACHE_MAX_BYTES),
            databaseProvider,
        )
    }

    private val hlsSeekCacheLazy = lazy {
        SimpleCache(
            hlsSeekCacheDir,
            LeastRecentlyUsedCacheEvictor(HLS_SEEK_CACHE_MAX_BYTES),
            databaseProvider,
        ).also { cache ->
            // Drop any orphaned keys left behind by a prior process kill on an IO worker.
            val staleKeys = cache.keys.toList()
            if (staleKeys.isNotEmpty()) {
                applicationScope.launch(dispatchers.io) {
                    staleKeys.forEach { key -> runCatching { cache.removeResource(key) } }
                }
            }
        }
    }

    private val seekSessionLock = Any()

    @Volatile
    private var activeSeekSessionKey: String? = null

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
                } catch (e: Exception) {
                    cache.release()
                    throw e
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
        if (HlsDownloadSupport.hlsUri(cache, key) != null) {
            return HlsDownloadSupport.isComplete(cache, key)
        }
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length <= 0L || !cache.isCached(key, 0L, length)) return false
        return cache.getCachedSpans(key)
            .filter { it.position < length }
            .all { span -> span.file?.let { f -> f.isFile && f.length() == span.length } == true }
    }

    fun isCached(key: String, sourceRoot: String = ""): Boolean = runCatching {
        readCompleteDownloadCache(key, sourceRoot) != null
    }.getOrDefault(false)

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

    /**
     * Copies private Media3 cache spans + metadata into the shared root cache without clobbering
     * an existing shared cache UID or existing entries.
     */
    fun copyPrivateDownloadsToShared(
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ) {
        val source = existingDownloadCache(storageRootManager.layoutOf(StorageLocation.PRIVATE)) ?: return
        val target = downloadCache(storageRootManager.layoutOf(StorageLocation.SHARED).root.absolutePath)
        if (source === target) return

        val offlineSource = CacheDataSource.Factory()
            .setCache(source)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(null)
        val destination = CacheDataSource.Factory()
            .setCache(target)
            .setUpstreamDataSourceFactory(offlineSource)
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)

        val keys = source.keys.toList()
        fun copyableSpans(key: String) = source.getCachedSpans(key)
            .filter { span -> span.length > 0L && span.file?.isFile == true }
        val totalBytes = keys.sumOf { key ->
            copyableSpans(key).sumOf { span -> span.length }
        }
        var copiedBytes = 0L

        val verifyBuffer = ByteArray(SPAN_VERIFY_BUFFER_BYTES)

        for (key in keys) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Migration cancelled")
            val length = ContentMetadata.getContentLength(source.getContentMetadata(key))
            val previousLength = ContentMetadata.getContentLength(target.getContentMetadata(key))
            check(length <= 0L || previousLength <= 0L || length == previousLength) {
                "同一视频的缓存长度不一致，已停止迁移"
            }
            val sourceSpans = copyableSpans(key)
            var alreadyEqual = sourceSpans.isNotEmpty() && length > 0L && previousLength == length
            if (alreadyEqual) {
                // Verify bytes, not just length: an equal-length but differing target must be
                // replaced. Digests are streamed per span so nothing is materialized in memory.
                for (span in sourceSpans) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Migration cancelled")
                    if (span.length <= 0L) continue
                    val sourceDigest = digestCachedSpan(source, key, span.position, span.length, verifyBuffer)
                    val targetDigest = digestCachedSpan(target, key, span.position, span.length, verifyBuffer)
                    if (sourceDigest == null || targetDigest == null ||
                        !sourceDigest.contentEquals(targetDigest)
                    ) {
                        alreadyEqual = false
                        break
                    }
                }
            }
            if (sourceSpans.isNotEmpty()) {
                if (alreadyEqual) {
                    copiedBytes += sourceSpans.sumOf { it.length.coerceAtLeast(0L) }
                    onProgress(copiedBytes, totalBytes)
                } else {
                    if (previousLength > 0L || target.getCachedSpans(key).isNotEmpty()) {
                        runCatching { target.removeResource(key) }
                    }
                    for (span in sourceSpans) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("Migration cancelled")
                        val spec = DataSpec.Builder()
                            .setUri("https://raven.local/cache-copy")
                            .setKey(key)
                            .setPosition(span.position)
                            .setLength(span.length)
                            .build()
                        var spanError: Throwable? = null
                        val worker = Thread {
                            try {
                                CacheWriter(destination.createDataSource(), spec, null, null).cache()
                            } catch (t: Throwable) {
                                spanError = t
                            }
                        }
                        worker.start()
                        while (worker.isAlive) {
                            if (Thread.currentThread().isInterrupted) {
                                worker.interrupt()
                                runCatching { worker.join(CANCEL_JOIN_TIMEOUT_MS) }
                                throw InterruptedException("Migration cancelled")
                            }
                            try {
                                worker.join(WORKER_JOIN_POLL_MS)
                            } catch (e: InterruptedException) {
                                worker.interrupt()
                                runCatching { worker.join(CANCEL_JOIN_TIMEOUT_MS) }
                                throw e
                            }
                        }
                        worker.join()
                        spanError?.let { throw it }
                        copiedBytes += span.length.coerceAtLeast(0L)
                        onProgress(copiedBytes, totalBytes)
                    }
                }
            }
            val metadata = source.getContentMetadata(key)
            val mutations = ContentMetadataMutations()
            if (length > 0L) {
                ContentMetadataMutations.setContentLength(mutations, length)
            }
            metadata.get(HlsDownloadSupport.METADATA_KEY, "")
                ?.takeIf { it.isNotBlank() }
                ?.let { mutations.set(HlsDownloadSupport.METADATA_KEY, it) }
            metadata.get(HlsDownloadSupport.LEGACY_METADATA_KEY, "")
                ?.takeIf { it.isNotBlank() }
                ?.let { mutations.set(HlsDownloadSupport.LEGACY_METADATA_KEY, it) }
            ContentMetadata.getRedirectedUri(metadata)?.let {
                ContentMetadataMutations.setRedirectedUri(mutations, it)
            }
            target.applyContentMetadataMutations(key, mutations)
        }
    }

    private fun digestCachedSpan(
        cache: SimpleCache,
        key: String,
        position: Long,
        length: Long,
        buffer: ByteArray,
    ): ByteArray? {
        if (length <= 0L) return null
        val factory = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(null)
        val source = factory.createDataSource()
        return try {
            val spec = DataSpec.Builder()
                .setUri("https://raven.local/cache-verify")
                .setKey(key)
                .setPosition(position)
                .setLength(length)
                .build()
            source.open(spec)
            val digest = MessageDigest.getInstance("SHA-256")
            var remaining = length
            while (remaining > 0L) {
                val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read == C.RESULT_END_OF_INPUT || read <= 0) return null
                digest.update(buffer, 0, read)
                remaining -= read
            }
            digest.digest()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { source.close() }
        }
    }

    fun openHlsSeekSession(allowWrite: ((DataSpec) -> Boolean)? = null): HlsSeekSession =
        HlsSeekSession(
            cache = hlsSeekCacheLazy,
            allowWrite = allowWrite,
        ) { prefix ->
            applicationScope.launch(dispatchers.io) {
                if (!hlsSeekCacheLazy.isInitialized()) return@launch
                val cache = hlsSeekCacheLazy.value
                cache.keys.filter { it.startsWith(prefix) }.forEach { key ->
                    runCatching { cache.removeResource(key) }
                }
            }
        }

    fun createHlsDataSourceFactory(
        offline: Boolean,
        siteId: SiteId?,
        sourceRoot: String = "",
        hlsKey: String,
        cacheStreaming: Boolean = false,
        hlsSeek: HlsSeekSession? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        incognito: Boolean = false,
    ): HlsDataSourceFactory {
        val mediaFactory = createPlaybackDataSourceFactory(
            offline = offline,
            siteId = siteId,
            sourceRoot = sourceRoot,
            hlsKey = hlsKey,
            cacheStreaming = cacheStreaming && !incognito,
            extraHeaders = extraHeaders,
            incognito = incognito,
        )
        val seekMediaFactory = if (incognito) null else hlsSeek?.let { session ->
            createPlaybackDataSourceFactory(
                offline = offline,
                siteId = siteId,
                sourceRoot = sourceRoot,
                hlsKey = hlsKey,
                cacheStreaming = cacheStreaming,
                hlsSeek = session,
                extraHeaders = extraHeaders,
                incognito = false,
            )
        }
        val liveManifestFactory = if (offline) {
            null
        } else {
            DefaultDataSource.Factory(
                appContext,
                transportFactory.createFactory(siteId = siteId, extraHeaders = extraHeaders),
            )
        }
        return HlsDataSourceFactory { dataType ->
            val factory = when (dataType) {
                C.DATA_TYPE_MANIFEST -> liveManifestFactory ?: mediaFactory
                C.DATA_TYPE_MEDIA -> seekMediaFactory ?: mediaFactory
                else -> mediaFactory
            }
            factory.createDataSource()
        }
    }

    /**
     * Builds the layered [DataSource.Factory] for playback.
     *
     * When [offline] is `true`, the permanent download cache has `upstreamDataSourceFactory = null`
     * guaranteeing strictly zero network fallback.
     */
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
    ): DataSource.Factory {
        val cacheKeys = hlsKey?.let(HlsDownloadSupport::cacheKeyFactory) ?: CacheKeyFactory.DEFAULT
        val resolvedHlsCache by lazy { readCache(hlsKey.orEmpty(), sourceRoot) }
        val effectiveCacheStreaming = cacheStreaming && !incognito
        val effectiveSessionKey = if (incognito) null else sessionKey
        val effectiveHlsSeek = if (incognito) null else hlsSeek

        val networkUpstream: DataSource.Factory? = if (offline) {
            null
        } else {
            val http = DefaultDataSource.Factory(
                appContext,
                transportFactory.createFactory(siteId = siteId, extraHeaders = extraHeaders),
            )
            val baseUpstream = effectiveHlsSeek?.wrapUpstream(http) ?: http
            // Never initialize or write `raven-streams` when incognito or when streaming cache is off
            // and no existing stream cache exists on disk.
            val useStreamCache = !incognito && (
                effectiveCacheStreaming ||
                    streamCacheLazy.isInitialized() ||
                    (streamCacheDir.isDirectory && streamCacheDir.listFiles().orEmpty().isNotEmpty())
                )
            if (!useStreamCache) {
                baseUpstream
            } else {
                val streamCache = streamCacheLazy.value
                CacheDataSource.Factory()
                    .setCache(streamCache)
                    .setCacheKeyFactory(cacheKeys)
                    .setCacheWriteDataSinkFactory(
                        if (effectiveCacheStreaming) CacheDataSink.Factory().setCache(streamCache) else null,
                    )
                    .setUpstreamDataSourceFactory(baseUpstream)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            }
        }

        return DataSource.Factory {
            object : DataSource {
                private var activeSource: DataSource? = null
                private val listeners = mutableListOf<TransferListener>()

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners += transferListener
                    activeSource?.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val downloadCache = if (hlsKey != null) {
                        resolvedHlsCache
                    } else {
                        readCache(dataSpec.key.orEmpty(), sourceRoot)
                    }
                    var layeredFactory: DataSource.Factory = CacheDataSource.Factory()
                        .setCache(downloadCache)
                        .setCacheKeyFactory(cacheKeys)
                        .setCacheWriteDataSinkFactory(null)
                        .setUpstreamDataSourceFactory(networkUpstream)

                    if (!offline && effectiveSessionKey != null && dataSpec.length != 0L) {
                        val seekCache = seekCacheLazy.value
                        val staleKeys = synchronized(seekSessionLock) {
                            if (activeSeekSessionKey != effectiveSessionKey) {
                                activeSeekSessionKey = effectiveSessionKey
                                seekCache.keys.toList().filter { it != effectiveSessionKey }
                            } else {
                                emptyList()
                            }
                        }
                        staleKeys.forEach { staleKey -> runCatching { seekCache.removeResource(staleKey) } }
                        layeredFactory = CacheDataSource.Factory()
                            .setCache(seekCache)
                            .setCacheKeyFactory { effectiveSessionKey }
                            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(seekCache))
                            .setUpstreamDataSourceFactory(layeredFactory)
                            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    }

                    val created = layeredFactory.createDataSource()
                    activeSource = created
                    listeners.forEach(created::addTransferListener)
                    return created.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    activeSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = activeSource?.uri

                override fun getResponseHeaders(): Map<String, List<String>> =
                    activeSource?.responseHeaders.orEmpty()

                override fun close() {
                    try {
                        activeSource?.close()
                    } finally {
                        activeSource = null
                    }
                }
            }
        }
    }

    /**
     * Opens a strictly offline [MediaDataSource] backed by the permanent download [SimpleCache]
     * for progressive MP4 seek-bar frame preview decoding (never touches the network).
     * Returns `null` for HLS or incomplete downloads.
     */
    fun openOfflineMp4MediaDataSource(cacheKey: String, sourceRoot: String = ""): MediaDataSource? {
        if (cacheKey.isBlank()) return null
        val cache = readCache(cacheKey, sourceRoot)
        if (HlsDownloadSupport.hlsUri(cache, cacheKey) != null) return null
        if (!isCacheEntryComplete(cache, cacheKey)) return null
        val totalLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        if (totalLength <= 0L) return null

        val readOnlyFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(null)

        return object : MediaDataSource() {
            override fun getSize(): Long = totalLength

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                if (position < 0L || position >= totalLength) return -1
                val toRead = minOf(size.toLong(), totalLength - position)
                val source = readOnlyFactory.createDataSource()
                return try {
                    val spec = DataSpec.Builder()
                        .setUri("https://raven.local/offline-preview")
                        .setKey(cacheKey)
                        .setPosition(position)
                        .setLength(toRead)
                        .build()
                    source.open(spec)
                    var totalRead = 0
                    while (totalRead < toRead.toInt()) {
                        val n = source.read(buffer, offset + totalRead, toRead.toInt() - totalRead)
                        if (n == C.RESULT_END_OF_INPUT) break
                        totalRead += n
                    }
                    if (totalRead == 0) -1 else totalRead
                } finally {
                    runCatching { source.close() }
                }
            }

            override fun close() = Unit
        }
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun streamingCacheBytes(): Long =
        if (streamCacheLazy.isInitialized()) streamCacheLazy.value.cacheSpace else directorySizeBytes(streamCacheDir)

    fun seekCacheBytes(): Long {
        val mp4Bytes = if (seekCacheLazy.isInitialized()) seekCacheLazy.value.cacheSpace else directorySizeBytes(seekCacheDir)
        val hlsBytes = if (hlsSeekCacheLazy.isInitialized()) hlsSeekCacheLazy.value.cacheSpace else directorySizeBytes(hlsSeekCacheDir)
        return mp4Bytes + hlsBytes
    }

    fun clearStreamingCache() {
        if (streamCacheLazy.isInitialized() || streamCacheDir.isDirectory) {
            val cache = streamCacheLazy.value
            cache.keys.forEach(cache::removeResource)
        }
    }

    fun clearSeekCaches() {
        synchronized(seekSessionLock) {
            activeSeekSessionKey = null
        }
        if (seekCacheLazy.isInitialized() || seekCacheDir.isDirectory) {
            val cache = seekCacheLazy.value
            cache.keys.forEach(cache::removeResource)
        }
        if (hlsSeekCacheLazy.isInitialized() || hlsSeekCacheDir.isDirectory) {
            val cache = hlsSeekCacheLazy.value
            cache.keys.forEach(cache::removeResource)
        }
    }

    /** Removes old stream and MP4 seek spans whose keys identify a finished item. */
    fun clearFinishedPlaybackCaches(mediaKeys: Set<String>, cutoffMs: Long) {
        if (mediaKeys.isEmpty()) return

        fun evict(cache: SimpleCache, downloadKey: (String) -> String) {
            for (key in cache.keys) {
                if (downloadKey(key).substringBeforeLast(':', missingDelimiterValue = "") !in mediaKeys) continue
                for (span in cache.getCachedSpans(key)) {
                    if (span.lastTouchTimestamp in 1 until cutoffMs) cache.removeSpan(span)
                }
            }
        }

        if (streamCacheLazy.isInitialized() || streamCacheDir.isDirectory) {
            evict(streamCacheLazy.value) { it.substringBefore("|hls|") }
        }
        if (seekCacheLazy.isInitialized() || seekCacheDir.isDirectory) {
            evict(seekCacheLazy.value) { it.substringBeforeLast('#') }
        }
    }

    @Synchronized
    override fun close() {
        downloadCacheMap.values.forEach { runCatching { it.release() } }
        downloadCacheMap.clear()
        if (streamCacheLazy.isInitialized()) runCatching { streamCacheLazy.value.release() }
        if (seekCacheLazy.isInitialized()) runCatching { seekCacheLazy.value.release() }
        if (hlsSeekCacheLazy.isInitialized()) runCatching { hlsSeekCacheLazy.value.release() }
    }

    companion object {
        const val STREAM_CACHE_MAX_BYTES: Long = 512L * 1024L * 1024L
        const val MP4_SEEK_CACHE_MAX_BYTES: Long = 64L * 1024L * 1024L
        const val HLS_SEEK_CACHE_MAX_BYTES: Long = 32L * 1024L * 1024L
        private const val SPAN_VERIFY_BUFFER_BYTES: Int = 64 * 1024
        private const val WORKER_JOIN_POLL_MS: Long = 50L
        private const val CANCEL_JOIN_TIMEOUT_MS: Long = 5_000L
    }
}
