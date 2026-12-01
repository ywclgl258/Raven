package com.raven.app.core.media.download

import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation

internal data class GalleryScanProjection(
    val status: DownloadStatus,
    val selectedPages: List<Int>,
    val completedUnits: Int,
)

/** Reconcile the user's current download request with the pages verified on disk. */
internal fun resolveGalleryScanProjection(record: DiskSidecarRecord, existing: DownloadItem?): GalleryScanProjection {
    val whole = record.status == DownloadStatus.COMPLETED && record.intactSelection.isEmpty() &&
        record.totalPages > 0 && record.completedPages == record.totalPages
    if (whole) return GalleryScanProjection(DownloadStatus.COMPLETED, emptyList(), record.completedPages)

    val pending = existing?.takeUnless { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELLED }
    val selection = if (pending != null && pending.selectedPages.isEmpty()) {
        emptyList() // A pending whole-book request still needs every missing page.
    } else {
        (record.declaredSelection + record.intactSelection + existing?.selectedPages.orEmpty()).distinct().sorted()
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
    )
}
