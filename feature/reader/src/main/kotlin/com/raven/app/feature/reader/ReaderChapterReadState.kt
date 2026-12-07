package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Streams reading history for the active site into the reader UI state so the chapter sheet can
 * show read markers and a next-unread target, matching the serial gallery detail.
 */
internal class ReaderChapterReadState(
    private val scope: CoroutineScope,
    private val siteId: SiteId,
    private val isInvalidSiteId: Boolean,
    private val historyRepository: HistoryRepository,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
) {
    fun observe() {
        if (isInvalidSiteId) return
        scope.launch {
            historyRepository.observeReadingProgressBySite(siteId).collect { rows ->
                val map = rows.associateBy { it.mediaId }
                update { it.copy(readingProgressByMediaId = map) }
            }
        }
    }
}
