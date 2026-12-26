@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.raven.app.core.common.AppDispatchers
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Lazily opens the stream, MP4 seek and HLS VOD seek caches. */
internal class PlaybackTemporaryCaches(
    context: Context,
    private val databaseProvider: DatabaseProvider,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    private val streams = File(context.cacheDir, "raven-streams")
    private val seeks = File(context.cacheDir, "raven-seeks")
    private val hlsSeeks = File(context.cacheDir, "raven-hls-seeks")
    private val streamCache = lazy { openCache(streams, DownloadCaches.STREAM_CACHE_MAX_BYTES) }
    private val seekCache = lazy { openCache(seeks, DownloadCaches.MP4_SEEK_CACHE_MAX_BYTES) }
    private val hlsSeekCache = lazy {
        openCache(hlsSeeks, DownloadCaches.HLS_SEEK_CACHE_MAX_BYTES).also { cache ->
            // Remove orphaned keys from a prior process, without waiting on disk from the caller.
            val staleKeys = cache.keys.toList()
            if (staleKeys.isNotEmpty()) {
                applicationScope.launch(dispatchers.io) { removeStaleKeys(cache, staleKeys) }
            }
        }
    }
    private val seekSessionLock = Any()
    private var activeSeekSessionKey: String? = null

    fun streamingCache(writeEnabled: Boolean): SimpleCache? {
        if (writeEnabled || streamCache.isInitialized() ||
            (streams.isDirectory && streams.listFiles().orEmpty().isNotEmpty())
        ) return streamCache.value
        return null
    }

    fun mp4SeekCache(sessionKey: String): SimpleCache {
        val cache = seekCache.value
        val staleKeys = synchronized(seekSessionLock) {
            if (activeSeekSessionKey == sessionKey) emptyList() else {
                activeSeekSessionKey = sessionKey
                cache.keys.toList().filter { it != sessionKey }
            }
        }
        if (staleKeys.isNotEmpty()) {
            applicationScope.launch(dispatchers.io) {
                staleKeys.forEach { key ->
                    val isActive = synchronized(seekSessionLock) { activeSeekSessionKey == key }
                    if (!isActive) removeStaleKey(cache, key)
                }
            }
        }
        return cache
    }

    fun openHlsSeekSession(allowWrite: ((DataSpec) -> Boolean)?): HlsSeekSession =
        HlsSeekSession(cache = hlsSeekCache, allowWrite = allowWrite) { prefix ->
            applicationScope.launch(dispatchers.io) {
                if (!hlsSeekCache.isInitialized()) return@launch
                val cache = hlsSeekCache.value
                removeStaleKeys(cache, cache.keys.filter { it.startsWith(prefix) })
            }
        }

    fun streamingCacheBytes(): Long = cacheBytes(streamCache, streams)

    fun seekCacheBytes(): Long = cacheBytes(seekCache, seeks) + cacheBytes(hlsSeekCache, hlsSeeks)

    fun clearStreamingCache() {
        existingCache(streamCache, streams)?.let { cache -> cache.keys.forEach(cache::removeResource) }
    }

    fun clearSeekCaches() {
        synchronized(seekSessionLock) { activeSeekSessionKey = null }
        existingCache(seekCache, seeks)?.let { cache -> cache.keys.forEach(cache::removeResource) }
        existingCache(hlsSeekCache, hlsSeeks)?.let { cache -> cache.keys.forEach(cache::removeResource) }
    }

    fun clearFinishedPlaybackCaches(mediaKeys: Set<String>, cutoffMs: Long) {
        if (mediaKeys.isEmpty()) return
        fun evict(cache: SimpleCache?, downloadKey: (String) -> String) {
            if (cache == null) return
            for (key in cache.keys) {
                if (downloadKey(key).substringBeforeLast(':', missingDelimiterValue = "") !in mediaKeys) continue
                for (span in cache.getCachedSpans(key)) {
                    if (span.lastTouchTimestamp in 1 until cutoffMs) cache.removeSpan(span)
                }
            }
        }
        evict(existingCache(streamCache, streams)) { it.substringBefore("|hls|") }
        evict(existingCache(seekCache, seeks)) { it.substringBeforeLast('#') }
    }

    fun close() {
        for (cache in listOf(streamCache, seekCache, hlsSeekCache)) {
            if (cache.isInitialized()) {
                tryMediaOperation("PlaybackCache", "Could not release temporary cache", cache.value::release)
            }
        }
    }

    private fun openCache(dir: File, maxBytes: Long): SimpleCache =
        SimpleCache(dir, LeastRecentlyUsedCacheEvictor(maxBytes), databaseProvider)

    private fun existingCache(cache: Lazy<SimpleCache>, dir: File): SimpleCache? =
        if (cache.isInitialized() || dir.isDirectory) cache.value else null

    private fun cacheBytes(cache: Lazy<SimpleCache>, dir: File): Long =
        if (cache.isInitialized()) cache.value.cacheSpace
        else if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        else 0L

    private fun removeStaleKeys(cache: SimpleCache, keys: Collection<String>) {
        keys.forEach { key -> removeStaleKey(cache, key) }
    }

    private fun removeStaleKey(cache: SimpleCache, key: String) {
        tryMediaOperation("PlaybackCache", "Could not remove temporary cache resource") { cache.removeResource(key) }
    }
}
