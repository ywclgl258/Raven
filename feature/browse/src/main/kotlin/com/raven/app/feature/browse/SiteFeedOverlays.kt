package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.SitePlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedSortSheet(
    uiState: SiteFeedUiState,
    onSelectSort: (FeedSort) -> Unit,
    showSortSheet: MutableState<Boolean>,
) {
    val colors = LocalRavenColors.current
    if (showSortSheet.value) {
        RavenBottomSheet(
            onDismissRequest = { showSortSheet.value = false },
            title = "排序方式",
        ) {
            RavenGroupedSection {
                uiState.availableSorts.forEachIndexed { idx, sort ->
                    if (idx > 0) RavenGroupedDivider()
                    val selected = uiState.selectedSort == sort ||
                        (uiState.selectedSort == FeedSort.DEFAULT && idx == 0)
                    RavenGroupedRow(
                        title = sort.displayLabel(),
                        trailingContent = if (selected) {
                            {
                                Icon(
                                    imageVector = RavenIcons.Outlined.Check,
                                    contentDescription = "已选中",
                                    tint = colors.crimson,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onSelectSort(sort)
                            showSortSheet.value = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedCardActions(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onToggleWatchLater: (MediaItem) -> Unit,
    favoriteKeys: Set<String>,
    downloadStates: Map<String, MediaCardDownloadState>,
    onToggleFavorite: ((MediaItem) -> Unit)?,
    onDownloadMedia: ((MediaItem) -> Unit)?,
    shelves: List<ShelfWithSummary>,
    selectedShelfIds: Set<String>,
    onInspectShelfTarget: (MediaItem?) -> Unit,
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit,
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit,
    actionTargetItem: MutableState<MediaItem?>,
) {
    MediaCardActionAndShelfHost(
        targetItem = actionTargetItem.value,
        site = plugin?.descriptor,
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        shelves = shelves,
        selectedShelfIds = selectedShelfIds,
        onInspectShelfTarget = onInspectShelfTarget,
        onDismiss = { actionTargetItem.value = null },
        onOpen = { navigator.openSearchResultItem(plugin, it) },
        onToggleWatchLater = onToggleWatchLater,
        onToggleShelfMembership = onToggleShelfMembership,
        onCreateShelfAndAdd = onCreateShelfAndAdd,
        onSearchSimilar = { slug ->
            navigator.openSearch(
                initialQuery = slug,
                crossSite = false,
                sourceSiteId = uiState.site?.id,
            )
        },
        favoriteKeys = favoriteKeys,
        onToggleFavorite = onToggleFavorite,
        downloadStateByKey = downloadStates,
        onDownload = onDownloadMedia,
    )
}
