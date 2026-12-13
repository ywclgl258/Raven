package com.raven.app.feature.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import androidx.compose.foundation.lazy.LazyListScope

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
    item(key = "hist_media_chips") {
        LibraryMediaFilterChips(
            selected = uiState.mediaFilter,
            onSelect = actions.filters.selectMediaFilter,
        )
    }

    item(key = "hist_completion_chips") {
        RavenFilterChipRow(
            items = ShelfCompletionFilter.entries,
            selectedItem = uiState.completionFilter,
            labelProvider = { it.label },
            onItemSelected = actions.filters.selectCompletionFilter,
            keyProvider = { it.name },
        )
    }

    if (uiState.siteOptions.isNotEmpty()) {
        item(key = "hist_site_chips") {
            LibrarySiteFilterChips(
                options = uiState.siteOptions,
                selectedSiteId = uiState.siteFilter,
                onSelectSite = actions.filters.selectSiteFilter,
            )
        }
    }
}
