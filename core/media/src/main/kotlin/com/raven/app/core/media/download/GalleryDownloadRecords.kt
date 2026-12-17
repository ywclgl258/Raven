package com.raven.app.core.media.download

import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.media.storage.writeComicSidecar

/** The per-download image choice stored in the queue and the gallery's page index. */
enum class GalleryDownloadQuality(val value: String, val preferOriginal: Boolean) {
    STANDARD("standard", false),
    ORIGINAL("original", true);

    companion object {
        internal fun fromPreference(preferOriginal: Boolean?): GalleryDownloadQuality? =
            entries.firstOrNull { it.preferOriginal == preferOriginal }

        fun fromValue(value: String?): GalleryDownloadQuality? = entries.firstOrNull { it.value == value }
    }
}

internal fun DownloadItem.toGalleryMediaItem(): MediaItem = MediaItem(
    siteId = siteId,
    id = mediaId,
    url = url,
    kind = when (kind) {
        DownloadKind.PHOTO -> MediaKind.PHOTO
        DownloadKind.COMIC -> MediaKind.COMIC
        else -> error("仅漫画与写真可以进入图集队列")
    },
    title = title,
    coverUrl = coverUrl,
    pageCount = totalUnits.takeIf { it > 0 },
)

internal fun DownloadItem.completedGallerySidecar(
    audit: GalleryAudit,
    completedPages: Int,
    updatedAt: Long,
    sourceRoot: String,
): DiskSidecarRecord = DiskSidecarRecord(
    kind = kind,
    siteId = siteId,
    mediaId = mediaId,
    quality = quality.orEmpty(),
    title = title,
    url = url,
    coverUrl = coverUrl,
    totalPages = audit.totalPages,
    completedPages = completedPages,
    bytes = audit.totalBytes,
    updatedAt = updatedAt,
    status = DownloadStatus.COMPLETED,
    sourceRoot = sourceRoot,
    tags = tags,
)

internal fun StorageRootManager.saveGallerySidecar(
    task: DownloadItem,
    audit: GalleryAudit,
    layout: StorageLayout,
    now: Long,
    completedPages: Int = audit.validPages.size,
) = writeComicSidecar(task.completedGallerySidecar(audit, completedPages, now, layout.root.absolutePath), layout = layout)

internal fun queuedGalleryDownload(
    item: MediaItem,
    id: String,
    selection: List<Int>,
    groupName: String,
    quality: GalleryDownloadQuality?,
    previous: DownloadItem?,
    layout: StorageLayout,
    now: Long,
): DownloadItem = DownloadItem(
    id = id,
    siteId = item.siteId,
    mediaId = item.id,
    url = item.url,
    title = item.title,
    coverUrl = item.coverUrl,
    kind = if (item.kind == MediaKind.PHOTO) DownloadKind.PHOTO else DownloadKind.COMIC,
    status = DownloadStatus.QUEUED,
    quality = quality?.value,
    groupName = groupName,
    progressFraction = previous?.progressFraction ?: 0f,
    completedUnits = previous?.completedUnits ?: 0,
    totalUnits = previous?.totalUnits ?: (item.pageCount ?: 0),
    downloadedBytes = previous?.downloadedBytes ?: 0L,
    totalBytes = previous?.totalBytes,
    selectedPages = selection,
    priority = previous?.priority ?: 0,
    storageLocation = layout.location,
    localPath = layout.root.absolutePath,
    createdAt = previous?.createdAt ?: now,
    updatedAt = now,
    tags = item.tags.ifEmpty { previous?.tags.orEmpty() },
)
