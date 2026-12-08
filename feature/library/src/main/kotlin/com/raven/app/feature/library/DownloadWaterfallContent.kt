package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.model.DownloadItem

internal fun LazyStaggeredGridScope.downloadGridSections(
    uiState: DownloadsUiState,
    actions: DownloadsScreenActions,
    navigator: LibraryNavigator,
    onMenuTarget: (DownloadItem) -> Unit,
) {
    if (uiState.items.isEmpty()) {
        item(key = "dl_empty", span = StaggeredGridItemSpan.FullLine) {
            DownloadsEmptyState(
                uiState = uiState,
                onSearch = navigator::openSearch,
                onResetFilters = actions.resetExtraFilters,
            )
        }
    } else {
        uiState.sections.forEach { section ->
            if (uiState.groupMode != DownloadGroupMode.NONE) {
                item(key = "dl_section_header_${section.key}", span = StaggeredGridItemSpan.FullLine) {
                    DownloadSectionHeader(
                        section = section,
                        onToggle = { actions.toggleSection(section.key) },
                        horizontalPadding = 0.dp,
                    )
                }
            }
            if (!section.isCollapsed) {
                staggeredItems(
                    items = section.items,
                    key = { DownloadCardKey(section.key, it.id) },
                    contentType = { "download" },
                ) { item ->
                    DownloadPosterCard(
                        item = item,
                        siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
                        selectionMode = uiState.selectionMode,
                        selected = item.id in uiState.selectedIds,
                        onPrimaryClick = {
                            if (uiState.selectionMode) actions.toggleSelection(item.id) else actions.openPrimary(item)
                        },
                        onLongClick = { actions.enterSelection(item.id) },
                        onMenuClick = { onMenuTarget(item) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadsWaterfallContent(
    uiState: DownloadsUiState,
    actions: DownloadsScreenActions,
    navigator: LibraryNavigator,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onMenuTarget: (DownloadItem) -> Unit,
    onOpenLayoutSheet: () -> Unit,
    onOpenGroupManager: () -> Unit,
    onCleanCompleted: () -> Unit,
) {
    val orderedItemIds = remember(uiState.sections) {
        uiState.sections
            .filterNot { it.isCollapsed }
            .flatMap { it.items }
            .map { it.id }
            .distinct()
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeCollectionWaterfallColumns(maxWidth.value.toInt())

        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .libraryStaggeredDragSelect(
                    staggeredGridState = gridState,
                    orderedKeys = orderedItemIds,
                    keyResolver = ::downloadIdForCardKey,
                    onSelectKeys = actions.selectRange,
                )
                .testTag("downloads_waterfall_grid"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentTopPadding,
                bottom = if (uiState.selectionMode) 96.dp else 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp,
        ) {
            downloadHeaders(
                uiState, actions, showInlineSearch, searchExpanded, onSearchExpandedChange,
                onOpenLayoutSheet, onOpenGroupManager, onCleanCompleted, 0.dp, { key, content -> item(key = key, span = StaggeredGridItemSpan.FullLine) { content() } },
            )

            downloadGridSections(uiState, actions, navigator, onMenuTarget)
        }
        if (!uiState.selectionMode) {
            RavenScrollToTopButton(
                staggeredGridState = gridState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
        }
    }
}

internal fun computeCollectionWaterfallColumns(widthDp: Int): Int = when {
    widthDp >= 840 -> 4
    widthDp >= 600 -> 3
    else -> 2
}

internal fun defaultCollectionLayout(): LibraryCollectionLayout = LibraryCollectionLayout.WATERFALL
