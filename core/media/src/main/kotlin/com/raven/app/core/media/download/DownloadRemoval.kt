package com.raven.app.core.media.download

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import kotlinx.coroutines.withContext

internal class DownloadRemoval(
    private val downloadStateRepository: DownloadStateRepository,
    private val videoDownloadEngine: VideoDownloadEngine,
    private val galleryDownloadEngine: GalleryDownloadEngine,
    private val dispatchers: AppDispatchers,
) {
    /**
     * Tracks in-flight gallery deletions so a disk scan snapshot captured before the delete cannot
     * write the deleted book's record back into Room.
     */
    val galleryGuard = DeletionGenerationGuard()

    suspend fun delete(id: String, sourceRoot: String): Unit = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id)
        deleteResolved(id, item, sourceRoot)
    }

    suspend fun deleteIfEligible(id: String, canDelete: (DownloadItem) -> Boolean): Boolean =
        withContext(dispatchers.io) {
            val item = downloadStateRepository.getById(id) ?: return@withContext false
            if (!canDelete(item)) return@withContext false
            deleteResolved(id, item, item.localPath.orEmpty())
            true
        }

    private suspend fun deleteResolved(id: String, item: DownloadItem?, sourceRoot: String) {
        val isVideo = item?.kind == DownloadKind.VIDEO
        // Video and gallery download ids never collide (`site:media` vs `site:media:quality`), so an
        // unknown row is guarded too: a folder snapshot from a concurrent scan must not resurrect it.
        val removal = if (isVideo) null else galleryGuard.beginRemoval(id)
        try {
            when {
                item == null -> videoDownloadEngine.remove(id, sourceRoot)
                isVideo -> videoDownloadEngine.remove(id, sourceRoot.ifBlank { item.localPath.orEmpty() })
                else -> galleryDownloadEngine.remove(id, sourceRoot = sourceRoot)
            }
        } finally {
            if (removal != null) galleryGuard.completeRemoval(id, removal)
        }
    }
}
