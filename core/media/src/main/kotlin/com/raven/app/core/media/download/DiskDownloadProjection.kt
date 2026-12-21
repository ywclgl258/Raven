package com.raven.app.core.media.download

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.DOWNLOAD_QUALITY_CONFLICT
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.media.storage.readSidecar
import com.raven.app.core.media.storage.videoSidecarFile

internal fun shouldSkipStaleCompletedVideoSidecar(
    record: DiskSidecarRecord,
    existing: DownloadItem?,
): Boolean = record.kind == DownloadKind.VIDEO &&
    record.status == DownloadStatus.COMPLETED &&
    existing?.status == DownloadStatus.COMPLETED &&
    (existing.localPath.isNullOrBlank() || record.sourceRoot.isBlank() || existing.localPath == record.sourceRoot) &&
    record.updatedAt <= existing.updatedAt

/**
 * Decides whether a scanned on-disk record may be projected into Room.
 *
 * @param scanGeneration generation captured before the disk scan started.
 * @param galleryGeneration generation captured at the same instant for gallery folders.
 * Both checks are evaluated at commit time, so a delete landing between scan and commit
 * invalidates the record instead of resurrecting a deleted book.
 */
internal fun shouldProjectDiskSidecar(
    record: DiskSidecarRecord,
    existing: DownloadItem?,
    scanGeneration: Long,
    galleryGeneration: Long,
    currentScanGeneration: () -> Long,
    galleryGuard: DeletionGenerationGuard,
): Boolean {
    if (scanGeneration != currentScanGeneration()) return false
    val activeTask = existing != null && existing.status in setOf(
        DownloadStatus.DOWNLOADING,
        DownloadStatus.QUEUED,
        DownloadStatus.RETRY_WAIT,
    )
    if (activeTask) return false
    if (shouldSkipStaleCompletedVideoSidecar(record, existing)) return false
    val pendingVideoMethod = existing?.takeUnless { it.status == DownloadStatus.COMPLETED }?.isSiteDownload
    if (record.kind == DownloadKind.VIDEO && pendingVideoMethod != null && record.isSiteDownload != pendingVideoMethod) return false
    if (hasGalleryQualityConflict(record, existing)) return false
    if (record.kind != DownloadKind.VIDEO && galleryGuard.isStale(record.compositeDownloadId, galleryGeneration)) {
        return false
    }
    return true
}

private fun hasGalleryQualityConflict(record: DiskSidecarRecord, existing: DownloadItem?): Boolean {
    if (record.kind == DownloadKind.VIDEO) return false
    val quality = GalleryDownloadQuality.fromValue(existing?.quality) ?: return false
    return record.quality != quality.value
}

internal data class GalleryScanProjection(
    val status: DownloadStatus,
    val selectedPages: List<Int>,
    val completedUnits: Int,
)

/** Reconcile the user's current download request with the pages verified on disk. */
internal fun resolveGalleryScanProjection(record: DiskSidecarRecord, existing: DownloadItem?): GalleryScanProjection {
    record.rustScanProjection(existing)?.let { return it }
    val whole = record.status == DownloadStatus.COMPLETED && record.intactSelection.isEmpty() &&
        record.totalPages > 0 && record.completedPages == record.totalPages
    if (whole) return GalleryScanProjection(DownloadStatus.COMPLETED, emptyList(), record.completedPages)

    val pending = existing?.takeUnless { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELLED }
    val selection = if (pending != null && pending.selectedPages.isEmpty()) {
        emptyList() // A pending whole-book request still needs every missing page.
    } else {
        (record.declaredSelection + record.intactSelection + existing?.selectedPages.orEmpty()).orderedDownloadPages()
    }
    val verified = (record.validPages + record.intactSelection).toSet()
    val completed = if (selection.isEmpty()) record.completedPages else selection.count { it in verified }
    val active = pending?.status?.takeIf {
        it == DownloadStatus.DOWNLOADING || it == DownloadStatus.QUEUED || it == DownloadStatus.RETRY_WAIT
    }
    val status = when {
        selection.isNotEmpty() && completed == selection.size -> DownloadStatus.COMPLETED
        active != null -> active
        else -> DownloadStatus.PAUSED
    }
    return GalleryScanProjection(status, selection, completed)
}

/** A verified offline import and a later disk rescan must describe the same download. */
fun projectDiskDownload(
    record: DiskSidecarRecord,
    existing: DownloadItem?,
    storageLoc: StorageLocation,
    now: Long,
): DownloadItem {
    check(!hasGalleryQualityConflict(record, existing)) { DOWNLOAD_QUALITY_CONFLICT }
    val projection = if (record.kind == DownloadKind.VIDEO) {
        null
    } else {
        resolveGalleryScanProjection(record, existing)
    }
    val status = projection?.status ?: record.status
    val selected = projection?.selectedPages.orEmpty()
    val totalUnits = if (record.kind == DownloadKind.VIDEO) 1 else selected.size.takeIf { it > 0 } ?: record.totalPages
    val completedUnits = if (record.kind == DownloadKind.VIDEO) {
        if (status == DownloadStatus.COMPLETED) 1 else 0
    } else {
        projection?.completedUnits ?: record.completedPages
    }
    val fraction = when {
        status == DownloadStatus.COMPLETED -> 1f
        totalUnits > 0 -> (completedUnits.toFloat() / totalUnits.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    return DownloadItem(
        id = record.compositeDownloadId,
        siteId = record.siteId,
        mediaId = record.mediaId,
        url = existing?.url.orEmpty().ifBlank { record.url },
        title = existing?.title.orEmpty().ifBlank { record.title },
        coverUrl = existing?.coverUrl.orEmpty().ifBlank { record.coverUrl },
        kind = record.kind,
        status = status,
        quality = record.quality.takeIf { it.isNotBlank() },
        isSiteDownload = record.isSiteDownload ?: existing?.isSiteDownload,
        groupName = existing?.groupName.orEmpty(),
        progressFraction = fraction,
        completedUnits = completedUnits,
        totalUnits = totalUnits,
        downloadedBytes = record.bytes,
        totalBytes = if (status == DownloadStatus.COMPLETED) record.bytes else existing?.totalBytes,
        selectedPages = selected,
        errorCategory = existing?.errorCategory?.takeIf { status == DownloadStatus.FAILED || status == DownloadStatus.RETRY_WAIT },
        errorMessage = record.detail.takeIf { status != DownloadStatus.COMPLETED && it.isNotBlank() }
            ?: existing?.errorMessage?.takeIf { status == DownloadStatus.RETRY_WAIT },
        retryAtEpochMs = existing?.retryAtEpochMs?.takeIf { status == DownloadStatus.RETRY_WAIT },
        priority = existing?.priority ?: 0,
        pinnedKeep = existing?.pinnedKeep ?: false,
        storageLocation = storageLoc,
        localPath = record.sourceRoot.takeIf { it.isNotBlank() },
        createdAt = existing?.createdAt ?: record.updatedAt.takeIf { it > 0L } ?: now,
        updatedAt = record.updatedAt.takeIf { it > 0L } ?: now,
        tags = existing?.tags.orEmpty().ifEmpty { record.tags },
    )
}

internal suspend fun recoverVideoDownloadMeta(
    id: String,
    storageRootManager: StorageRootManager,
    downloadStateRepository: DownloadStateRepository,
): VideoDownloadMeta? {
    val parts = id.split(':')
    if (parts.size < 3) return null
    val siteId = parseVideoDownloadSiteId(id) ?: return null
    val quality = parts.last()
    val mediaId = parts.subList(1, parts.lastIndex).joinToString(":")
    val dbItem = downloadStateRepository.getById(id)
    for (layout in storageRootManager.readableLayouts()) {
        val record = storageRootManager.readSidecar(
            storageRootManager.videoSidecarFile(siteId, mediaId, quality, layout),
        ) ?: continue
        if (record.kind != DownloadKind.VIDEO || record.siteId != siteId || record.mediaId != mediaId) continue
        return VideoDownloadMeta(
            siteId = record.siteId,
            mediaId = record.mediaId,
            title = record.title,
            url = record.url,
            coverUrl = record.coverUrl,
            durationSeconds = record.durationSeconds,
            quality = record.quality.ifBlank { quality },
            isSiteDownload = dbItem?.isSiteDownload ?: record.isSiteDownload,
            tags = record.tags.ifEmpty { dbItem?.tags.orEmpty() },
            authors = record.authors,
            description = record.description,
        )
    }
    if (dbItem == null) return null
    return VideoDownloadMeta(
        siteId = dbItem.siteId,
        mediaId = dbItem.mediaId,
        title = dbItem.title,
        url = dbItem.url,
        coverUrl = dbItem.coverUrl,
        quality = dbItem.quality.orEmpty().ifBlank { quality },
        isSiteDownload = dbItem.isSiteDownload,
        tags = dbItem.tags,
    )
}
