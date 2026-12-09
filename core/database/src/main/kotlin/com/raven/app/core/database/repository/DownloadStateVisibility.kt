package com.raven.app.core.database.repository

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Privacy-filtered download projections for [DownloadStateRepository].
 *
 * Same-package extensions keeping the repository under the detekt function ceiling; every entry
 * point applies [PrivateLibraryVisibility] on top of the unfiltered projection.
 */
fun DownloadStateRepository.observeVisibleAll(includeUnlocked: Boolean = true): Flow<List<DownloadItem>> =
    filterByLibrary(observeAll(), includeUnlocked)

fun DownloadStateRepository.observeVisibleByStatus(
    status: DownloadStatus,
    includeUnlocked: Boolean = true,
): Flow<List<DownloadItem>> = filterByLibrary(observeByStatus(status), includeUnlocked)

fun DownloadStateRepository.observeVisibleByStatuses(
    statuses: Collection<DownloadStatus>,
    includeUnlocked: Boolean = true,
): Flow<List<DownloadItem>> = filterByLibrary(observeByStatuses(statuses), includeUnlocked)

fun DownloadStateRepository.observeVisibleBySite(
    siteId: SiteId,
    includeUnlocked: Boolean = true,
): Flow<List<DownloadItem>> = filterByLibrary(observeBySite(siteId), includeUnlocked)

fun DownloadStateRepository.observeVisibleById(id: String, includeUnlocked: Boolean = true): Flow<DownloadItem?> =
    observeById(id).withLibraryVisibility(privateLibrary, includeUnlocked) { item, policy ->
        item?.takeIf { policy.allowsDownload(it) }
    }

fun DownloadStateRepository.observeVisibleByMedia(
    siteId: SiteId,
    mediaId: String,
    includeUnlocked: Boolean = true,
): Flow<List<DownloadItem>> = filterByLibrary(observeByMedia(siteId, mediaId), includeUnlocked)

fun DownloadStateRepository.observeVisibleCompletedCount(includeUnlocked: Boolean = true): Flow<Int> =
    if (privateLibrary == null) observeCompletedCount()
    else observeVisibleByStatus(DownloadStatus.COMPLETED, includeUnlocked).map { it.size }

suspend fun DownloadStateRepository.getVisibleById(id: String, includeUnlocked: Boolean = true): DownloadItem? {
    val item = getById(id) ?: return null
    val policy = privateLibrary?.current(includeUnlocked)
    return item.takeIf { policy.allowsDownload(it) }
}

suspend fun DownloadStateRepository.getVisibleByMedia(
    siteId: SiteId,
    mediaId: String,
    includeUnlocked: Boolean = true,
): List<DownloadItem> {
    val policy = privateLibrary?.current(includeUnlocked)
    return getByMedia(siteId, mediaId).filter { policy.allowsDownload(it) }
}

private fun DownloadStateRepository.filterByLibrary(
    flow: Flow<List<DownloadItem>>,
    includeUnlocked: Boolean,
): Flow<List<DownloadItem>> = flow.withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
    if (policy == null) rows else rows.filter { policy.allowsDownload(it) }
}

private fun PrivateLibraryVisibility?.allowsDownload(item: DownloadItem): Boolean {
    if (this == null) return true
    if (!allowsMedia(item.siteId, item.mediaId)) return false
    val colon = item.mediaId.indexOf(':')
    if (colon > 0) {
        val parentSeriesId = item.mediaId.substring(0, colon)
        if (!allowsMedia(item.siteId, parentSeriesId)) return false
    }
    return true
}

