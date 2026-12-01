package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem

internal class InboxActions(
    val onClearMessage: () -> Unit,
    val onRefresh: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onToggleUnreadOnly: () -> Unit,
    val onSelectSourceFilter: (InboxSourceFilter) -> Unit,
    val onSelectSiteFilter: (SiteId?) -> Unit,
    val onItemClick: (UpdateInboxItem) -> Unit,
    val onItemMenuClick: (UpdateInboxItem) -> Unit,
)

@Composable
internal fun SubscriptionUpdatesWaterfall(
    uiState: SubscriptionsUiState,
    actions: InboxActions,
) {
    val gridState = rememberLazyStaggeredGridState()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .testTag("subscription_update_grid"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 12.dp,
        ) {
            item(key = "inbox_header", span = StaggeredGridItemSpan.FullLine) {
                SubscriptionUpdatesHeader(
                    uiState = uiState,
                    onClearMessage = actions.onClearMessage,
                    onSearchQueryChange = actions.onSearchQueryChange,
                    onToggleUnreadOnly = actions.onToggleUnreadOnly,
                    onSelectSourceFilter = actions.onSelectSourceFilter,
                    onSelectSiteFilter = actions.onSelectSiteFilter,
                )
            }

            if (uiState.inboxItems.isEmpty()) {
                item(key = "inbox_empty", span = StaggeredGridItemSpan.FullLine) {
                    SubscriptionUpdatesEmptyState(
                        uiState = uiState,
                        onRefresh = actions.onRefresh,
                        onClearSearch = { actions.onSearchQueryChange("") },
                        onViewAll = { actions.onToggleUnreadOnly() },
                    )
                }
            } else {
                items(
                    items = uiState.inboxItems,
                    key = { it.id },
                ) { entry ->
                    val siteLabel = uiState.siteLabels[entry.item.siteId] ?: entry.item.siteId.value
                    val sourcePrefix = entry.sourceKind.displayLabel()
                    SubscriptionUpdateCard(
                        entry = entry,
                        siteLabel = siteLabel,
                        sourcePrefix = sourcePrefix,
                        onClick = { actions.onItemClick(entry) },
                        onLongClick = { actions.onItemMenuClick(entry) },
                        onMenuClick = { actions.onItemMenuClick(entry) },
                        modifier = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null),
                    )
                }
            }
        }
        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}

@Composable
internal fun SubscriptionUpdatesList(
    uiState: SubscriptionsUiState,
    actions: InboxActions,
) {
    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("subscription_update_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "inbox_header") {
            SubscriptionUpdatesHeader(
                uiState = uiState,
                onClearMessage = actions.onClearMessage,
                onSearchQueryChange = actions.onSearchQueryChange,
                onToggleUnreadOnly = actions.onToggleUnreadOnly,
                onSelectSourceFilter = actions.onSelectSourceFilter,
                onSelectSiteFilter = actions.onSelectSiteFilter,
            )
        }

        if (uiState.inboxItems.isEmpty()) {
            item(key = "inbox_empty") {
                SubscriptionUpdatesEmptyState(
                    uiState = uiState,
                    onRefresh = actions.onRefresh,
                    onClearSearch = { actions.onSearchQueryChange("") },
                    onViewAll = { actions.onToggleUnreadOnly() },
                )
            }
        } else {
            items(
                count = uiState.inboxItems.size,
                key = { index -> uiState.inboxItems[index].id },
            ) { index ->
                val entry = uiState.inboxItems[index]
                val siteLabel = uiState.siteLabels[entry.item.siteId] ?: entry.item.siteId.value
                val sourcePrefix = entry.sourceKind.displayLabel()
                SubscriptionUpdateListRow(
                    entry = entry,
                    siteLabel = siteLabel,
                    sourcePrefix = sourcePrefix,
                    onClick = { actions.onItemClick(entry) },
                    onLongClick = { actions.onItemMenuClick(entry) },
                    onMenuClick = { actions.onItemMenuClick(entry) },
                    modifier = libraryItemMotion().testTag("inbox_list_item_${entry.id}"),
                )
            }
        }
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}
