package com.raven.app.core.media.reader

import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.DuplicateBookCandidate
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import java.io.File

/**
 * Offline book audit, commit, removal and recovery for [GalleryPageRepository].
 *
 * Same-package extensions keeping the facade under the detekt function ceiling; each one only
 * forwards to [GalleryDownloadAudit].
 */
suspend fun GalleryPageRepository.auditDownload(
    siteId: SiteId,
    mediaId: String,
    sourceRoot: String = "",
): GalleryAudit = downloadAudit.audit(siteId, mediaId, sourceRoot)

suspend fun GalleryPageRepository.auditWriteTarget(
    siteId: SiteId,
    mediaId: String,
    layout: StorageLayout = downloadLayout(),
    quality: GalleryDownloadQuality? = null,
): GalleryAudit? = downloadAudit.auditWriteTarget(siteId, mediaId, layout, quality)

suspend fun GalleryPageRepository.commitDownload(
    siteId: SiteId,
    mediaId: String,
    layout: StorageLayout,
    requestedPages: Set<Int>,
    quality: GalleryDownloadQuality? = null,
): GalleryAudit = downloadAudit.commit(siteId, mediaId, layout, requestedPages, quality)

suspend fun GalleryPageRepository.removeDownload(
    siteId: SiteId,
    mediaId: String,
    sourceRoot: String = "",
    knownRoot: String = "",
) = downloadAudit.remove(siteId, mediaId, sourceRoot, knownRoot)

suspend fun GalleryPageRepository.importOfflineBook(
    stagedFolder: File,
    siteId: SiteId,
    mediaId: String,
    kind: DownloadKind,
    layout: StorageLayout,
): DiskSidecarRecord = downloadAudit.importBook(stagedFolder, siteId, mediaId, kind, layout)

fun GalleryPageRepository.inspectDiskBookForRecovery(
    siteId: SiteId,
    folder: File,
    sourceRoot: String,
    checkActive: () -> Unit = {},
): DiskSidecarRecord? = downloadAudit.inspectRecovery(siteId, folder, sourceRoot, checkActive)

fun GalleryPageRepository.duplicateBookCandidates(shouldStop: () -> Boolean = { false }): List<DuplicateBookCandidate> =
    downloadAudit.duplicateCandidates(shouldStop)

