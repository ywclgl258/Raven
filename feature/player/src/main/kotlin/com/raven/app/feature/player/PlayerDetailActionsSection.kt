package com.raven.app.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.crossSiteWorkQuery
import com.raven.app.core.designsystem.component.AccountActionButton
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton

internal fun LazyListScope.playerDetailActions(
    uiState: PlayerUiState,
    collection: PlayerDetailCollectionActions,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onShareClick: () -> Unit,
) {
    item(key = "action_bar") {
        val crossSiteQuery = crossSiteWorkQuery(uiState.title.takeUnless { it == uiState.mediaId }.orEmpty())
            .ifBlank { uiState.authors.firstOrNull()?.name?.trim().orEmpty() }
        PlayerActionStrip(
            uiState = uiState,
            onToggleWatchLater = collection.onToggleWatchLater,
            onToggleFavorite = collection.onToggleFavorite,
            onToggleLike = collection.onToggleLike,
            onOpenDownloadSheet = onOpenDownloadSheet,
            onOpenAddBookmark = onOpenAddBookmark,
            onShareClick = onShareClick,
            onOpenExternalPlayers = onOpenExternalPlayers,
            onOpenCast = collection.onOpenCast,
            onOpenShelfPicker = collection.onOpenShelfPicker,
            onCrossSiteWorkSearch = if (!uiState.local.isLoadingDetail && crossSiteQuery.isNotBlank()) {
                { collection.onCrossSiteWorkSearch(crossSiteQuery) }
            } else {
                null
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }

    uiState.local.detail?.item?.let { work ->
        item(key = "account_actions") { AccountActionButton(work) }
    }

    // Loading skeleton while detail metadata is still loading
    if (uiState.local.isLoadingDetail && uiState.local.detail == null) {
        item(key = "detail_loading_skeleton") {
            RavenLoadingSkeleton(rowCount = 3)
        }
    }
}
