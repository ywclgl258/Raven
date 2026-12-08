package com.raven.app.feature.settings

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class StorageHealthCategory {
    VIDEO_DOWNLOADS,
    GALLERY_DOWNLOADS,
    LOCAL_LIBRARY,
    READING_CACHE,
    COVER_CACHE,
    PLAYBACK_CACHES,
    DIAGNOSTIC_LOGS,
}

internal data class StorageHealthMeasurement(
    val sizes: Map<StorageHealthCategory, Long>,
    val pinnedVideoCount: Int = 0,
    val pinnedGalleryCount: Int = 0,
)

internal suspend fun StorageHealthRepository.measureVisibleGalleryBytes(
    visibleGalleries: List<DownloadItem>,
): Long {
    val layouts = storage.readableLayouts()
    var total = 0L
    for (item in visibleGalleries) {
        currentCoroutineContext().ensureActive()
        val folderHash = StorageRootManager.sha256Hex(item.mediaId)
        var matchedDirBytes = 0L
        for (layout in layouts) {
            val bookDir = File(File(layout.comicsDir, item.siteId.value), folderHash)
            if (bookDir.isDirectory) {
                matchedDirBytes += directoryBytes(bookDir)
            }
        }
        total += if (matchedDirBytes > 0L) {
            matchedDirBytes
        } else {
            maxOf(item.downloadedBytes, item.totalBytes ?: 0L).coerceAtLeast(0L)
        }
    }
    return total
}

internal suspend fun StorageHealthRepository.measureVisibleLocalLibraryBytes(
    policy: PrivateLibraryVisibility,
): Long {
    var total = 0L
    for (book in localLibrary.listBooks()) {
        currentCoroutineContext().ensureActive()
        if (!policy.allowsMedia(SiteId.LOCAL, book.id)) continue
        val bookDir = File(localLibrary.libraryRoot, book.id)
        total += if (bookDir.isDirectory) directoryBytes(bookDir) else book.bytes.coerceAtLeast(0L)
    }
    return total
}

internal suspend fun directoryBytes(root: File): Long {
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
