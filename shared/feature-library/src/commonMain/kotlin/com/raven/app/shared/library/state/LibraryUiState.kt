package com.raven.app.shared.library.state

import androidx.compose.runtime.Immutable
import com.raven.app.shared.bridge.CbzInspectModel
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.LibraryStatsSnapshot
import com.raven.app.shared.library.model.LibraryTab
import com.raven.app.shared.library.model.ShelfSummary
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.model.SubscriptionSummary

/** Immutable UI state snapshot rendered by the Raven v2 Library feature. */
@Immutable
data class LibraryUiState(
    val activeTab: LibraryTab = LibraryTab.FAVORITES,
    val searchQuery: String = "",
    val searchHits: List<LibrarySearchHitModel> = emptyList(),
    val favorites: List<LibraryFavoriteItem> = emptyList(),
    val shelves: List<ShelfSummary> = emptyList(),
    val smartShelves: List<SmartShelfRule> = emptyList(),
    val downloads: List<DownloadItemState> = emptyList(),
    val subscriptions: List<SubscriptionSummary> = emptyList(),
    val stats: LibraryStatsSnapshot = LibraryStatsSnapshot.EMPTY,
    val hiddenShelfIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val lastInvalidationMs: Long = 0L,
    val invalidationCount: Int = 0,
    val lastCbzInspect: CbzInspectModel? = null,
    val cbzInspectPath: String? = null,
    val confirmDeleteShelf: ShelfSummary? = null,
    val showCreateShelfSheet: Boolean = false,
    val showCreateSmartShelfSheet: Boolean = false,
    val showAddFavoriteSheet: Boolean = false,
)
