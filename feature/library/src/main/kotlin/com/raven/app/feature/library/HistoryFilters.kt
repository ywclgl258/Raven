package com.raven.app.feature.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusTone

internal fun LazyListScope.historyFilters(actions: HistoryScreenActions, uiState: HistoryUiState) {
    if (!uiState.message.isNullOrBlank()) {
        item(key = "hist_msg") {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = actions.items.clearMessage,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (uiState.totalCount == 0 && uiState.mediaFilter == LibraryMediaFilter.ALL &&
        uiState.completionFilter == ShelfCompletionFilter.ALL && uiState.siteFilter == null
    ) return
    item(key = "hist_filters", contentType = "filters") {
        LibraryFilterRow(Modifier.padding(horizontal = 16.dp)) {
            LibraryMediaFilters(
                uiState.mediaFilter, uiState.completionFilter, uiState.siteOptions, uiState.siteFilter,
                actions.filters.selectMediaFilter, actions.filters.selectCompletionFilter, actions.filters.selectSiteFilter,
            )
        }
    }
}
