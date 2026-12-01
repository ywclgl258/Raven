package com.raven.app.feature.library

import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

private val downloadStatusPriority = listOf(
    DownloadStatus.COMPLETED,
    DownloadStatus.DOWNLOADING,
    DownloadStatus.QUEUED,
    DownloadStatus.RETRY_WAIT,
    DownloadStatus.PAUSED,
    DownloadStatus.FAILED,
)

internal fun resolveAggregateDownloadStatus(downloads: List<DownloadItem>): DownloadStatus? {
    val statuses = downloads.mapTo(hashSetOf()) { it.status }
    return downloadStatusPriority.firstOrNull { it in statuses } ?: downloads.firstOrNull()?.status
}

internal fun computeOfflinePrepSummary(entries: List<ShelfEntryUi>): OfflinePreparationSummary {
    val ready = mutableListOf<ShelfEntryUi>()
    val queued = mutableListOf<ShelfEntryUi>()
    val missing = mutableListOf<ShelfEntryUi>()
    for (entry in entries) {
        when {
            entry.isOfflineReady -> ready += entry
            entry.downloadStatus?.isInProgressBucket() == true -> queued += entry
            else -> missing += entry
        }
    }
    return OfflinePreparationSummary(ready, queued, missing)
}
