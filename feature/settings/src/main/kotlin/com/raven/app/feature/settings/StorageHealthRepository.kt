package com.raven.app.feature.settings

import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenImageExtras
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class StorageHealthCategory {
    VIDEO_DOWNLOADS,
    GALLERY_DOWNLOADS,
    LOCAL_LIBRARY,
    READING_CACHE,
    COVER_CACHE,
    PLAYBACK_CACHES,
    DIAGNOSTIC_LOGS,
}

internal class StorageHealthRepository(
    private val storage: StorageRootManager,
    private val downloads: DownloadCoordinator,
    private val downloadState: DownloadStateRepository,
    private val localLibrary: LocalLibraryImporter,
    private val history: HistoryRepository,
    private val shelves: ShelfRepository,
    private val reader: GalleryPageRepository,
    private val playback: DownloadCaches,
    private val imageLoader: ImageLoader,
    private val siteRegistry: SiteRegistry,
    private val diagnostics: FeedbackDiagnosticSource,
    private val clearDiagnosticLogs: () -> Unit,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    suspend fun measure(): Map<StorageHealthCategory, Long> = withContext(dispatchers.io) {
        val layouts = storage.readableLayouts()
        var videoBytes = 0L
        var galleryBytes = 0L
        for (layout in layouts) {
            if ((layout.videosDir == layout.root || StorageRootManager.directChild(layout.root, layout.videosDir)) &&
                StorageRootManager.directChild(layout.videosDir, layout.videoCacheDir)
            ) {
                videoBytes += directoryBytes(layout.videoCacheDir)
            }
            if (StorageRootManager.directChild(layout.root, layout.comicsDir)) {
                galleryBytes += directoryBytes(layout.comicsDir)
            }
        }
        mapOf(
            StorageHealthCategory.VIDEO_DOWNLOADS to videoBytes,
            StorageHealthCategory.GALLERY_DOWNLOADS to galleryBytes,
            StorageHealthCategory.LOCAL_LIBRARY to directoryBytes(localLibrary.libraryRoot),
            StorageHealthCategory.READING_CACHE to reader.readingCacheBytes(),
            StorageHealthCategory.COVER_CACHE to (imageLoader.diskCache?.size ?: 0L),
            StorageHealthCategory.PLAYBACK_CACHES to (playback.streamingCacheBytes() + playback.seekCacheBytes()),
            StorageHealthCategory.DIAGNOSTIC_LOGS to diagnostics.bytes(),
        )
    }

    suspend fun clear(category: StorageHealthCategory): Unit = withContext(dispatchers.io) {
        when (category) {
            StorageHealthCategory.VIDEO_DOWNLOADS -> clearDownloads(videos = true)
            StorageHealthCategory.GALLERY_DOWNLOADS -> clearDownloads(videos = false)
            StorageHealthCategory.LOCAL_LIBRARY -> {
                val policy = privateLibrary?.current(includeUnlocked = true)
                localLibrary.listBooks()
                    .filter { book -> policy?.allowsMedia(SiteId.LOCAL, book.id) != false }
                    .clearEach { book ->
                        deleteLocalBookCompletely(book.id, localLibrary, shelves, history)
                    }
                localLibrary.reclaimOrphanedImportStaging()
            }
            StorageHealthCategory.READING_CACHE -> reader.clearAllReadingCaches()
            StorageHealthCategory.COVER_CACHE -> {
                imageLoader.memoryCache?.clear()
                imageLoader.diskCache?.clear()
            }
            StorageHealthCategory.PLAYBACK_CACHES -> {
                playback.clearStreamingCache()
                playback.clearSeekCaches()
            }
            StorageHealthCategory.DIAGNOSTIC_LOGS -> clearDiagnosticLogs()
        }
    }

    suspend fun clearFinishedCaches(nowMs: Long = System.currentTimeMillis()): Unit = withContext(dispatchers.io) {
        val cutoffMs = nowMs - FINISHED_CACHE_AGE_MS
        val watchProgress = history.observeAllWatchProgress().first()
        val readingProgress = history.observeAllReadingProgress().first()
        fun isOld(completed: Boolean, updatedAt: Long) = completed && updatedAt in 1L until cutoffMs

        val watched = watchProgress.filter { isOld(it.completed, it.updatedAt) }
        val read = readingProgress.filter { isOld(it.completed, it.updatedAt) }
        val galleryUrls = read.asSequence()
            .filter { it.url.isNotBlank() && it.siteId != SiteId.LOCAL }
            .groupBy({ it.siteId }, { it.url })
            .mapValues { (_, urls) -> urls.toSet() }

        var failed = false
        fun clearCache(block: () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        clearCache { reader.clearFinishedReadingCaches(galleryUrls, cutoffMs) }
        clearCache { playback.clearFinishedPlaybackCaches(watched.mapTo(mutableSetOf()) { it.compositeKey }, cutoffMs) }
        clearCache {
            val cache = imageLoader.diskCache ?: return@clearCache
            val retainedKeys = buildSet {
                watchProgress.filterNot { isOld(it.completed, it.updatedAt) }.forEach { addCoverKeys(it.siteId, it.coverUrl) }
                readingProgress.filterNot { isOld(it.completed, it.updatedAt) }.forEach { addCoverKeys(it.siteId, it.coverUrl) }
            }
            val finishedKeys = buildSet {
                watched.forEach { addCoverKeys(it.siteId, it.coverUrl) }
                read.forEach { addCoverKeys(it.siteId, it.coverUrl) }
            }
            for (key in finishedKeys) {
                ensureActive()
                if (key in retainedKeys) continue
                val modified = cache.openSnapshot(key)?.use { snapshot ->
                    cache.fileSystem.metadataOrNull(snapshot.data)?.lastModifiedAtMillis
                } ?: continue
                if (modified in 1L until cutoffMs) cache.remove(key)
            }
        }
        check(!failed) { "部分已完成内容的缓存无法清理，请重试" }
    }

    private fun MutableSet<String>.addCoverKeys(siteId: SiteId, url: String) {
        if (url.isBlank() || siteId == SiteId.LOCAL) return
        add(RavenImageExtras.partitionCacheKey(url, siteId, siteRegistry))
        add(RavenImageExtras.partitionCacheKey(url, null, siteRegistry))
    }

    private suspend fun clearDownloads(videos: Boolean) {
        check(!storage.isMigrating) { "请等待存储迁移结束后再清理下载" }
        downloads.syncFromDisk()
        val policy = privateLibrary?.current(includeUnlocked = true)
        val items = downloadState.observeAll().first()
            .filter { (it.kind == DownloadKind.VIDEO) == videos }
            .filter { item -> policy?.allowsMedia(item.siteId, item.mediaId) != false }
        items.clearEach { item -> downloads.delete(item.id) }
        if (videos && items.isNotEmpty()) {
            val ids = items.mapTo(mutableSetOf()) { it.id }
            val removed = withTimeoutOrNull(VIDEO_REMOVAL_TIMEOUT_MS) {
                downloadState.observeAll().first { rows -> rows.none { it.id in ids } }
            }
            check(removed != null) { "视频下载仍在清理，请稍后刷新" }
        }
    }

    private suspend fun <T> List<T>.clearEach(clear: suspend (T) -> Unit) {
        var failure: Exception? = null
        for (item in this) {
            currentCoroutineContext().ensureActive()
            try {
                clear(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
        }
        failure?.let { throw it }
    }

    private suspend fun directoryBytes(root: File): Long {
        if (!root.isDirectory) return 0L
        val context = currentCoroutineContext()
        var bytes = 0L
        for (file in root.walkTopDown().onEnter { it == root || isDirectChild(it) }) {
            context.ensureActive()
            if (file.isFile && isDirectChild(file)) bytes += file.length()
        }
        return bytes
    }

    private fun isDirectChild(file: File): Boolean =
        file.parentFile?.let { StorageRootManager.directChild(it, file) } == true

    private companion object {
        const val FINISHED_CACHE_AGE_MS = 30L * 24 * 60 * 60 * 1_000
        const val VIDEO_REMOVAL_TIMEOUT_MS = 30_000L
    }
}
