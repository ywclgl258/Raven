package com.raven.app.core.media.download

import com.raven.app.core.media.download.file.FileDownloadEngine
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageMigrationResult
import com.raven.app.core.media.storage.StorageRootManager

/**
 * PRIVATE → SHARED download-root migration: pauses video and file writers, drains gallery writers, then
 * copies files with SHA-256 verification. The private source is never deleted.
 */
internal class DownloadStorageMigration(
    private val storageRootManager: StorageRootManager,
    private val videoDownloadEngine: VideoDownloadEngine,
    private val galleryDownloadEngine: GalleryDownloadEngine,
    private val fileDownloadEngine: FileDownloadEngine,
    private val downloadCaches: DownloadCaches,
    private val galleryPageRepository: GalleryPageRepository,
) {
    suspend fun migrate(
        onProgress: (doneBytes: Long, totalBytes: Long, currentFileName: String) -> Unit = { _, _, _ -> },
    ): StorageMigrationResult {
        storageRootManager.beginMigration()
        return try {
            storageRootManager.checkSharedStoragePrivacy()
            fileDownloadEngine.pauseAll()
            videoDownloadEngine.pauseAllAndWait()
            videoDownloadEngine.awaitWriteQuiescence()
            galleryDownloadEngine.withWritersStopped {
                storageRootManager.migratePrivateToShared(
                    copyVideos = {
                        downloadCaches.copyPrivateDownloadsToShared { copied, total ->
                            onProgress(copied, total, "正在迁移缓存视频")
                        }
                    },
                    isCompleteComicBook = { folder -> galleryPageRepository.isCompleteBookDirectory(folder) },
                    onProgress = onProgress,
                )
            }
        } finally {
            storageRootManager.endMigration()
        }
    }
}
