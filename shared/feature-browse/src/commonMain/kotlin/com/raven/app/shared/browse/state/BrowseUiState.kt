package com.raven.app.shared.browse.state

import androidx.compose.runtime.Immutable
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowseSection
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.browse.model.BrowseSortOption

/** Immutable UI state emitted by [BrowseStateHolder]. */
@Immutable
data class BrowseUiState(
    val sites: List<BrowseSiteTab> = emptyList(),
    val activeSiteId: String? = null,
    val sections: List<BrowseSection> = emptyList(),
    val items: List<BrowseCardItem> = emptyList(),
    val filter: BrowseFilterState = BrowseFilterState(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isRefreshing: Boolean = false,
    val isIncognito: Boolean = false,
    val errorMessage: String? = null,
    val filterSheetOpen: Boolean = false,
    val availableSorts: List<BrowseSortOption> = emptyList(),
    val availableTags: List<String> = emptyList(),
) {
    val activeSite: BrowseSiteTab?
        get() = sites.firstOrNull { it.id == activeSiteId }

    val isEmpty: Boolean
        get() = !isLoading && errorMessage == null && items.isEmpty() && sections.isEmpty()
}
