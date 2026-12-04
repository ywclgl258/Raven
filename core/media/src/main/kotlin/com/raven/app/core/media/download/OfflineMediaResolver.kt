package com.raven.app.core.media.download

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Resolved local playback or reading target for a [MediaItem]. */
sealed interface OfflineMediaHandle {
    data class OfflineVideo(
        val cacheKey: String,
        val sourceRoot: String,
        val quality: String,
    ) : OfflineMediaHandle

    data class OfflineGallery(
        val sourceRoot: String,
        val isComplete: Boolean,
        val availablePages: List<Int> = emptyList(),
    ) : OfflineMediaHandle

    data class LocalVideo(val bookId: String, val filePath: String) : OfflineMediaHandle

    data class LocalComic(val bookId: String, val pageCount: Int) : OfflineMediaHandle
}

internal class OfflineMediaResolver(
    private val downloadStateRepository: DownloadStateRepository,
    private val storageRootManager: StorageRootManager,
    private val downloadCaches: DownloadCaches,
    private val galleryPageRepository: GalleryPageRepository,
    private val localLibraryImporter: LocalLibraryImporter,
) {
    suspend fun find(siteId: SiteId, mediaId: String, kind: MediaKind): OfflineMediaHandle? {
        val roots = if (siteId.isLocal) emptyList() else readableRoots()
        return findWithRoots(siteId, mediaId, kind, roots)
    }

    suspend fun findAll(items: List<MediaItem>): Map<String, OfflineMediaHandle> {
        val unique = items.distinctBy { it.compositeKey }
        if (unique.isEmpty()) return emptyMap()
        val roots = readableRoots()
        val result = LinkedHashMap<String, OfflineMediaHandle>(unique.size)
        for (item in unique) {
            currentCoroutineContext().ensureActive()
            findWithRoots(item.siteId, item.id, item.kind, roots)?.let { result[item.compositeKey] = it }
        }
        return result
    }

    private fun readableRoots(): List<String> = storageRootManager.readableLayouts().map { it.root.absolutePath }

    private suspend fun findWithRoots(
        siteId: SiteId,
        mediaId: String,
        kind: MediaKind,
        roots: List<String>,
    ): OfflineMediaHandle? = when {
        siteId.isLocal -> findLocal(mediaId, kind)
        kind.isGallery -> roots.firstOrNull { galleryPageRepository.isDownloaded(siteId, mediaId, it) }
            ?.let { OfflineMediaHandle.OfflineGallery(sourceRoot = it, isComplete = true) }
        else -> findVideo(siteId, mediaId, roots)
    }

    private suspend fun findLocal(mediaId: String, kind: MediaKind): OfflineMediaHandle? {
        if (kind.isVideo) {
            val file = localLibraryImporter.getVideoFile(mediaId) ?: return null
            return if (localLibraryImporter.isLocalVideoComplete(mediaId, file.absolutePath)) {
                OfflineMediaHandle.LocalVideo(mediaId, file.absolutePath)
            } else {
                null
            }
        }
        val book = localLibraryImporter.getBook(mediaId) ?: return null
        return if (localLibraryImporter.hasLocalComicManifest(mediaId)) {
            OfflineMediaHandle.LocalComic(mediaId, book.files.size)
        } else {
            null
        }
    }

    private suspend fun findVideo(siteId: SiteId, mediaId: String, roots: List<String>): OfflineMediaHandle? {
        val rows = downloadStateRepository.getByMedia(siteId, mediaId)
            .filter { it.kind == DownloadKind.VIDEO && it.status == DownloadStatus.COMPLETED }
            .sortedByDescending { it.updatedAt }
        for (row in rows) {
            val root = roots.firstOrNull { downloadCaches.isCached(row.id, it) } ?: continue
            return OfflineMediaHandle.OfflineVideo(row.id, root, row.quality.orEmpty())
        }
        return null
    }
}
