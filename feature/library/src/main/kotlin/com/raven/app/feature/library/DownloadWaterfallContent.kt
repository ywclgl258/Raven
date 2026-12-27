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
import com.raven.app.core.designsystem.component.MANGA_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.resolveGridColumns
import com.raven.app.core.designsystem.component.resolveMaxGridColumns
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.DownloadItem

internal fun LazyStaggeredGridScope.downloadGridSections(
    uiState: DownloadsUiState,
    actions: DownloadsScreenActions,
    navigator: LibraryNavigator,
    onMenuTarget: (DownloadItem) -> Unit,
) {
    downloadSectionRows(uiState).forEach { row ->
        when (row) {
            DownloadSectionRow.Empty -> item(key = "dl_empty", span = StaggeredGridItemSpan.FullLine) {
                DownloadsEmptyState(
                    uiState = uiState,
                    onSearch = navigator::openSearch,
                    onResetFilters = actions.filters.resetExtraFilters,
                )
            }

            is DownloadSectionRow.Header -> item(
                key = "dl_section_header_${row.section.key}",
                span = StaggeredGridItemSpan.FullLine,
            ) {
                DownloadSectionHeader(
                    section = row.section,
                    onToggle = { actions.view.toggleSection(row.section.key) },
                    horizontalPadding = 0.dp,
                )
            }

            is DownloadSectionRow.Cards -> staggeredItems(
                items = row.items,
                key = { DownloadCardKey(row.sectionKey, it.id) },
                contentType = { "download" },
            ) { item ->
                DownloadPosterCard(
                    item = item,
                    siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
                    tagLine = downloadTagLine(uiState.tagsByItemId[item.id]),
                    selectionMode = uiState.selectionMode,
                    selected = item.id in uiState.selectedIds,
                    onPrimaryClick = {
                        if (uiState.selectionMode) actions.selection.toggleSelection(item.id) else actions.item.openPrimary(item)
                    },
                    onLongClick = { actions.selection.enterSelection(item.id) },
                    onMenuClick = { onMenuTarget(item) },
                )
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
                    onSelectKeys = actions.selection.selectRange,
                )
                .testTag("downloads_waterfall_grid"),
            contentPadding = PaddingValues(
                start = RavenSpacing.ScreenHorizontal,
                end = RavenSpacing.ScreenHorizontal,
                top = contentTopPadding,
                bottom = if (uiState.selectionMode) librarySelectionBottomPadding() else 104.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            verticalItemSpacing = RavenSpacing.GridRow,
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
                    .padding(end = 18.dp, bottom = 96.dp),
            )
        }
    }
}

internal fun computeCollectionWaterfallColumns(widthDp: Int): Int =
    resolveGridColumns(widthDp, MANGA_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(widthDp))

internal fun defaultCollectionLayout(): LibraryCollectionLayout = LibraryCollectionLayout.WATERFALL
