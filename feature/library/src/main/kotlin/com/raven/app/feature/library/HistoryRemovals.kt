package com.raven.app.feature.library

import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import kotlinx.coroutines.flow.first

/**
 * Captured rows backing the undo action. A serial work may span many chapter rows, so undo
 * restores the whole set, not just the one the list displayed.
 */
internal data class HistoryRemovalSnapshot(
    val watches: List<WatchProgress> = emptyList(),
    val readings: List<ReadingProgress> = emptyList(),
)

internal suspend fun HistoryRepository.captureForUndo(entry: HistoryEntryUi): HistoryRemovalSnapshot =
    if (entry.kind.isVideo || entry.kind.isAudio) {
        HistoryRemovalSnapshot(watches = listOfNotNull(getWatchProgress(entry.siteId, entry.mediaId)))
    } else {
        HistoryRemovalSnapshot(
            readings = observeReadingProgressBySite(entry.siteId).first()
                .filter { it.workId == entry.workId },
        )
    }

internal suspend fun HistoryRepository.deleteEntry(entry: HistoryEntryUi) {
    if (entry.kind.isVideo || entry.kind.isAudio) {
        removeWatchProgress(entry.siteId, entry.mediaId)
    } else {
        removeReadingHistory(entry.siteId, entry.workId)
    }
}
