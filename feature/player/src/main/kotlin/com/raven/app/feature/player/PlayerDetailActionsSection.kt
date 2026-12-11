package com.raven.app.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.crossSiteWorkQuery
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton

internal fun LazyListScope.playerDetailActions(
    uiState: PlayerUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onCrossSiteWorkSearch: (String) -> Unit,
) {
    item(key = "action_bar") {
        val crossSiteQuery = crossSiteWorkQuery(uiState.title.takeUnless { it == uiState.mediaId }.orEmpty())
            .ifBlank { uiState.authors.firstOrNull()?.name?.trim().orEmpty() }
        PlayerActionStrip(
            uiState = uiState,
            onToggleWatchLater = onToggleWatchLater,
            onToggleFavorite = onToggleFavorite,
            onToggleLike = onToggleLike,
            onOpenDownloadSheet = onOpenDownloadSheet,
            onOpenAddBookmark = onOpenAddBookmark,
            onShareClick = onShareClick,
            onOpenExternalPlayers = onOpenExternalPlayers,
            onOpenCast = onOpenCast,
            onOpenShelfPicker = onOpenShelfPicker,
            onCrossSiteWorkSearch = if (!uiState.local.isLoadingDetail && crossSiteQuery.isNotBlank()) {
                { onCrossSiteWorkSearch(crossSiteQuery) }
            } else {
                null
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }

    // Loading skeleton while detail metadata is still loading
    if (uiState.local.isLoadingDetail && uiState.local.detail == null) {
        item(key = "detail_loading_skeleton") {
            RavenLoadingSkeleton(rowCount = 3)
        }
    }
}
