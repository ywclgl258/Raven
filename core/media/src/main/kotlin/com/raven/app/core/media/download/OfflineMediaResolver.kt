package com.raven.app.core.media.download

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.file.OFFLINE_FILE_MANIFEST_NAME
import com.raven.app.core.media.download.file.OfflineFileManifest
import com.raven.app.core.media.download.file.readOfflineFileManifest
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.readSidecar
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Resolved local playback or reading target for a [MediaItem]. */
sealed interface OfflineMediaHandle {
    data class OfflineVideo(
        val cacheKey: String,
        val sourceRoot: String,
        val quality: String,
        val title: String = "",
        val coverUrl: String = "",
        val url: String = "",
        val description: String = "",
        val tags: List<TagRef> = emptyList(),
        val authors: List<AuthorRef> = emptyList(),
    ) : OfflineMediaHandle

    data class OfflineGallery(
        val sourceRoot: String,
        val isComplete: Boolean,
        val availablePages: List<Int> = emptyList(),
    ) : OfflineMediaHandle

    data class LocalVideo(val bookId: String, val filePath: String) : OfflineMediaHandle

    data class LocalComic(val bookId: String, val pageCount: Int) : OfflineMediaHandle

    /** Multiple offline audio files (one per track) resolved from the download row's folder. */
    data class OfflineAudio(
        val sourceRoot: String,
        val files: List<String>,
        val manifest: OfflineFileManifest? = null,
    ) : OfflineMediaHandle

    /** Cached novel chapters resolved from the download row's folder. */
    data class OfflineNovel(
        val sourceRoot: String,
        val folder: String,
        val manifest: OfflineFileManifest? = null,
    ) : OfflineMediaHandle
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
        val unique = items.uniqueQueueItems()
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
        kind == MediaKind.AUDIO -> findAudio(siteId, mediaId)
        kind == MediaKind.NOVEL -> findNovel(siteId, mediaId)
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

    private suspend fun findAudio(siteId: SiteId, mediaId: String): OfflineMediaHandle? {
        val row = downloadStateRepository.getByMedia(siteId, mediaId)
            .filter { it.kind == DownloadKind.AUDIO && it.status == DownloadStatus.COMPLETED }
            .maxByOrNull { it.updatedAt } ?: return null
        val folder = row.localPath?.let(::File) ?: return null
        val files = folder.listFiles().orEmpty()
            .filter { it.isFile && it.name != OFFLINE_FILE_MANIFEST_NAME && !it.name.endsWith(".part") }
            .sortedBy { it.name }
            .map { it.absolutePath }
        return if (files.isEmpty()) null else OfflineMediaHandle.OfflineAudio(
            sourceRoot = row.localPath.orEmpty(),
            files = files,
            manifest = offlineFileManifest(row),
        )
    }

    private suspend fun findNovel(siteId: SiteId, mediaId: String): OfflineMediaHandle? {
        val row = downloadStateRepository.getByMedia(siteId, mediaId)
            .filter { it.kind == DownloadKind.NOVEL && it.status == DownloadStatus.COMPLETED }
            .maxByOrNull { it.updatedAt } ?: return null
        val folder = row.localPath ?: return null
        return OfflineMediaHandle.OfflineNovel(sourceRoot = folder, folder = folder, manifest = offlineFileManifest(row))
    }

    private suspend fun findVideo(siteId: SiteId, mediaId: String, roots: List<String>): OfflineMediaHandle? {
        val rows = downloadStateRepository.getByMedia(siteId, mediaId)
            .filter { it.kind == DownloadKind.VIDEO && it.status == DownloadStatus.COMPLETED }
            .sortedByDescending { it.updatedAt }
        for (row in rows) {
            val root = roots.firstOrNull { downloadCaches.isCached(row.id, it) } ?: continue
            val sidecar = videoSidecar(row, root)
            return OfflineMediaHandle.OfflineVideo(
                cacheKey = row.id,
                sourceRoot = root,
                quality = row.quality.orEmpty(),
                title = row.title,
                coverUrl = row.coverUrl,
                url = row.url,
                description = sidecar?.description.orEmpty(),
                tags = row.tags.ifEmpty { sidecar?.tags.orEmpty() },
                authors = sidecar?.authors.orEmpty(),
            )
        }
        return null
    }

    private fun videoSidecar(row: DownloadItem, root: String): DiskSidecarRecord? {
        val layout = storageRootManager.resolveSourceLayout(root)
        val file = storageRootManager.videoSidecarFile(row.siteId, row.mediaId, row.quality.orEmpty(), layout)
        return storageRootManager.readSidecar(file)
    }

    private fun offlineFileManifest(row: DownloadItem): OfflineFileManifest {
        val decoded = readOfflineFileManifest(row.localPath)?.takeIf {
            it.siteId == row.siteId.value && it.mediaId == row.mediaId && it.kind == row.kind.name
        }
        val base = decoded ?: OfflineFileManifest(
            siteId = row.siteId.value,
            mediaId = row.mediaId,
            kind = row.kind.name,
            title = row.title,
            coverUrl = row.coverUrl,
            groupName = row.groupName,
            url = row.url,
        )
        return base.copy(
            title = base.title.ifBlank { row.title },
            coverUrl = base.coverUrl.ifBlank { row.coverUrl },
            url = base.url.ifBlank { row.url },
            tags = base.tags.ifEmpty { row.tags },
        )
    }
}
