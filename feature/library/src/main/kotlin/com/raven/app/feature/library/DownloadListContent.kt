package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.model.DownloadItem

internal fun LazyListScope.downloadListSections(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    navigator: LibraryNavigator,
    onMenuTarget: (DownloadItem) -> Unit,
) {
    if (uiState.items.isEmpty()) {
        item(key = "dl_empty") {
            DownloadsEmptyState(
                uiState = uiState,
                onSearch = navigator::openSearch,
                onResetFilters = viewModel::resetExtraFilters,
            )
        }
    } else {
        uiState.sections.forEach { section ->
            if (uiState.groupMode != DownloadGroupMode.NONE) {
                item(key = "dl_section_header_${section.key}") {
                    DownloadSectionHeader(
                        section = section,
                        onToggle = { viewModel.toggleSection(section.key) },
                    )
                }
            }
            if (!section.isCollapsed) {
                items(
                    items = section.items,
                    key = { DownloadCardKey(section.key, it.id) },
                    contentType = { "download" },
                ) { item ->
                    DownloadItemCard(
                        item = item,
                        siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
                        selectionMode = uiState.selectionMode,
                        selected = item.id in uiState.selectedIds,
                        onPrimaryClick = {
                            android.util.Log.i("RAVEN_DIAG", "cardPrimary=" + item.id)
                            openOrSelectDownload(item, uiState, viewModel, navigator)
                        },
                        onLongClick = { viewModel.enterSelection(item.id) },
                        onMenuClick = {
                            android.util.Log.i("RAVEN_DIAG", "cardMenu=" + item.id)
                            onMenuTarget(item)
                        },
                        modifier = libraryItemMotion().padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadsListContent(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    navigator: LibraryNavigator,
    listState: LazyListState,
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
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .libraryListDragSelect(
                    listState = listState,
                    orderedKeys = orderedItemIds,
                    keyResolver = ::downloadIdForCardKey,
                    onSelectKeys = viewModel::selectRange,
                )
                .testTag("downloads_list"),
            contentPadding = PaddingValues(top = contentTopPadding, bottom = if (uiState.selectionMode) 96.dp else 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        downloadHeaders(
            uiState, viewModel, showInlineSearch, searchExpanded, onSearchExpandedChange,
            onOpenLayoutSheet, onOpenGroupManager, onCleanCompleted, 16.dp, { key, content -> item(key = key) { content() } },
        )

        downloadListSections(uiState, viewModel, navigator, onMenuTarget)
        }
        if (!uiState.selectionMode) {
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
        }
    }
}
