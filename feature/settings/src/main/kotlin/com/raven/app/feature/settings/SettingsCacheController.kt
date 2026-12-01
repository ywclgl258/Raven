package com.raven.app.feature.settings

import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsCacheController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val state: MutableStateFlow<SettingsAuxState>,
    private val sites: SiteRegistry,
    private val gallery: GalleryPageRepository,
    private val playback: DownloadCaches?,
    private val images: ImageLoader?,
) {
    private enum class Cache { READING, STREAM, SEEK, IMAGE_MEMORY, IMAGE_DISK }

    fun refreshMedia() {
        scope.launch { refreshMediaStats() }
    }

    fun refreshReading() {
        scope.launch { refreshReadingStats() }
    }

    fun clearStreaming() = clear("已清理视频流式缓存", "视频流式缓存清理失败", Cache.STREAM)

    fun clearSeek() = clear("已清理 Seek 回看会话缓存", "Seek 回看会话缓存清理失败", Cache.SEEK)

    fun clearStreamingAndSeek() = clear(
        "已清理视频流式与 Seek 缓存", "流媒体缓存清理失败", Cache.STREAM, Cache.SEEK,
    )

    fun clearImages() = clear("已清理封面与缩略图缓存", "图片缓存清理失败", Cache.IMAGE_MEMORY, Cache.IMAGE_DISK)

    fun clearReading() = clear("已清理全部阅读页面缓存", "清理阅读缓存失败", Cache.READING)

    fun clearAll() = clear("已清理全部阅读、流媒体、Seek 与封面缓存", "缓存清理失败", *Cache.entries.toTypedArray())

    private fun clear(success: String, failure: String, vararg caches: Cache) {
        scope.launch {
            val reading = Cache.READING in caches
            val media = caches.any { it != Cache.READING }
            val current = state.value
            if ((reading && current.readingCache.isClearing) || (media && current.mediaCache.isClearing)) return@launch
            state.update {
                it.copy(
                    readingCache = it.readingCache.copy(isClearing = reading || it.readingCache.isClearing),
                    mediaCache = it.mediaCache.copy(isClearing = media || it.mediaCache.isClearing),
                    feedbackMessage = null,
                )
            }
            try {
                val errors = withContext(dispatchers.io) { caches.mapNotNull { clearCache(it) } }
                if (reading) refreshReadingStats()
                if (media) refreshMediaStats()
                val message = when {
                    errors.isEmpty() -> success
                    errors.size < caches.size -> "部分$failure：${errors.first()}"
                    else -> "$failure：${errors.first()}"
                }
                state.update { it.copy(feedbackMessage = message) }
            } finally {
                state.update {
                    it.copy(
                        readingCache = if (reading) it.readingCache.copy(isClearing = false) else it.readingCache,
                        mediaCache = if (media) it.mediaCache.copy(isClearing = false) else it.mediaCache,
                    )
                }
            }
        }
    }

    private fun clearCache(cache: Cache): String? = try {
        when (cache) {
            Cache.READING -> gallery.clearAllReadingCaches()
            Cache.STREAM -> playback?.clearStreamingCache()
            Cache.SEEK -> playback?.clearSeekCaches()
            Cache.IMAGE_MEMORY -> images?.memoryCache?.clear()
            Cache.IMAGE_DISK -> images?.diskCache?.clear()
        }
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        error.message?.takeIf(String::isNotBlank) ?: "请重试"
    }

    private suspend fun refreshMediaStats() {
        state.update { it.copy(mediaCache = it.mediaCache.copy(isRefreshing = true)) }
        try {
            val summary = withContext(dispatchers.io) {
                MediaCacheSummary(
                    streamBytes = readStat(0L) { playback?.streamingCacheBytes() ?: 0L },
                    seekBytes = readStat(0L) { playback?.seekCacheBytes() ?: 0L },
                    imageBytes = readStat(0L) { images?.diskCache?.size ?: 0L },
                )
            }
            state.update { it.copy(mediaCache = summary.copy(isClearing = it.mediaCache.isClearing)) }
        } finally {
            state.update { it.copy(mediaCache = it.mediaCache.copy(isRefreshing = false)) }
        }
    }

    private suspend fun refreshReadingStats() {
        state.update { it.copy(readingCache = it.readingCache.copy(isRefreshing = true)) }
        try {
            val summary = withContext(dispatchers.io) {
                val ids = (sites.allPlugins().map { it.id } + SiteId.ALL_LIVE).distinct()
                var pages = 0
                var bytes = 0L
                for (siteId in ids) {
                    val (sitePages, siteBytes) = readStat(0 to 0L) { gallery.readingCacheStats(siteId) }
                    pages += sitePages
                    bytes += siteBytes
                }
                ReadingCacheSummary(totalPages = pages, totalBytes = bytes)
            }
            state.update { it.copy(readingCache = summary.copy(isClearing = it.readingCache.isClearing)) }
        } finally {
            state.update { it.copy(readingCache = it.readingCache.copy(isRefreshing = false)) }
        }
    }

    private inline fun <T> readStat(default: T, read: () -> T): T = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        RavenLog.d("SettingsCache", "Unable to read cache stats (${error.javaClass.simpleName})")
        default
    }
}
