package com.raven.app.feature.library

import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

/**
 * High-frequency download progress separated from the structural list query. Room emits the
 * whole `download_items` projection on every 500 ms progress tick; keeping these fields out of
 * the structural flow lets filter/tag/sort projection run only when the list shape changes.
 */
internal data class DownloadProgressSnapshot(
    val progressFraction: Float,
    val completedUnits: Int,
    val totalUnits: Int,
    val downloadedBytes: Long,
    val totalBytes: Long?,
)

internal fun DownloadItem.toProgressSnapshot(): DownloadProgressSnapshot = DownloadProgressSnapshot(
    progressFraction = progressFraction,
    completedUnits = completedUnits,
    totalUnits = totalUnits,
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
)

/** Completed/cancelled rows are already stable, so only in-flight volatile columns are zeroed. */
internal fun DownloadItem.withoutLiveProgress(): DownloadItem = when (status) {
    DownloadStatus.COMPLETED, DownloadStatus.CANCELLED -> this
    else -> copy(progressFraction = 0f, completedUnits = 0, downloadedBytes = 0L)
}

/** Re-applies live progress to the already-filtered state without redoing tag/search work. */
internal fun DownloadsUiState.withLiveProgress(progress: Map<String, DownloadProgressSnapshot>): DownloadsUiState {
    if (progress.isEmpty() || items.isEmpty()) return this
    fun DownloadItem.merged(): DownloadItem = progress[id]?.let { snapshot ->
        copy(
            progressFraction = snapshot.progressFraction,
            completedUnits = snapshot.completedUnits,
            totalUnits = snapshot.totalUnits,
            downloadedBytes = maxOf(downloadedBytes, snapshot.downloadedBytes),
            totalBytes = snapshot.totalBytes ?: totalBytes,
        )
    } ?: this
    val mergedItems = items.map { it.merged() }
    val byGroup = mergedItems.groupBy { it.groupName.trim() }
    return copy(
        items = sortDownloads(mergedItems, sort),
        allItems = allItems.map { it.merged() },
        sections = sections.map { section -> section.copy(items = sortDownloads(section.items.map { it.merged() }, sort)) },
        groupSummaries = groupSummaries.map { summary ->
            val members = byGroup[summary.name].orEmpty()
            summary.copy(
                itemCount = members.size,
                completedCount = members.count { it.status == DownloadStatus.COMPLETED },
                totalBytes = members.sumOf(::downloadBytes),
            )
        },
    )
}
