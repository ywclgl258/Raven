package com.raven.app.feature.library

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

internal fun resolveAggregateDownloadStatus(downloads: List<DownloadItem>): DownloadStatus? {
    if (downloads.isEmpty()) return null
    val statusName = checkNotNull(
        RustParsers.request(733, {
            text("AGGREGATE_DOWNLOAD_STATUS")
            strings(downloads.map { it.status.name })
        }) { text() },
    ) { "Rust aggregate download status (op 733) unavailable" }
    return if (statusName.isEmpty()) null else DownloadStatus.valueOf(statusName)
}

internal fun computeOfflinePrepSummary(entries: List<ShelfEntryUi>): OfflinePreparationSummary {
    if (entries.isEmpty()) return OfflinePreparationSummary(emptyList(), emptyList(), emptyList(), 0)
    return checkNotNull(
        RustParsers.request(733, {
            text("OFFLINE_PREP_SUMMARY")
            int(entries.size)
            entries.forEach { entry ->
                flag(entry.mediaItem.kind.isAudio)
                flag(entry.isOfflineReady)
                text(entry.downloadStatus?.name.orEmpty())
            }
        }) {
            val ready = indices(entries.size).map { entries[it] }
            val queued = indices(entries.size).map { entries[it] }
            val missing = indices(entries.size).map { entries[it] }
            val fileOnlyAudioCount = int()
            OfflinePreparationSummary(ready, queued, missing, fileOnlyAudioCount)
        },
    ) { "Rust offline preparation summary (op 733) unavailable" }
}
