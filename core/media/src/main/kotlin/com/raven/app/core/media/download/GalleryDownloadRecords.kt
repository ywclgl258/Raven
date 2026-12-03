package com.raven.app.core.media.download

import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind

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
    kind = if (kind == DownloadKind.PHOTO) MediaKind.PHOTO else MediaKind.COMIC,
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
)
