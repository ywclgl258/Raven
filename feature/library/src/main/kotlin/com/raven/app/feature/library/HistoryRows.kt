package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.Dp

internal fun LazyListScope.historyEntries(
    navigator: LibraryNavigator,
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    onPickShelf: (List<HistoryEntryUi>) -> Unit,
) {
    if (uiState.entries.isEmpty()) {
        item(key = "hist_empty") {
            val isEmptyHistory = uiState.totalCount == 0
            RavenEmptyState(
                title = if (isEmptyHistory) "暂无观看与阅读历史" else "没有匹配的历史记录",
                message = if (isEmptyHistory) {
                    "播放视频或阅读漫画写真时会自动记录进度，方便随时继续。"
                } else {
                    "尝试更换关键词或清除筛选条件。"
                },
                icon = RavenIcons.Outlined.History,
                actionLabel = if (isEmptyHistory) "去搜索作品" else "清除筛选",
                onActionClick = if (isEmptyHistory) {
                    { navigator.openSearch() }
                } else {
                    actions.filters.resetFilters
                },
            )
        }
    } else {
        items(
            items = uiState.entries,
            key = { it.compositeKey },
        ) { entry ->
            val selected = entry.compositeKey in uiState.selectedKeys
            RavenCompactMediaRow(
                item = entry.mediaItem,
                onClick = {
                    if (uiState.selectionMode) {
                        actions.selection.toggleSelectEntry(entry)
                    } else {
                        navigator.openHistoryEntry(entry)
                    }
                },
                onLongClick = { actions.selection.toggleSelectEntry(entry) },
                subtitle = "${entry.siteLabel} · ${entry.statusCaption}",
                readoutText = formatRelativeTime(entry.updatedAt),
                progressFraction = entry.progressFraction.takeIf { it > 0f },
                statusContent = {
                    if (entry.completed) {
                        RavenStatusPill(text = "已完成", tone = RavenStatusTone.SUCCESS)
                    }
                },
                trailingContent = {
                    HistoryRowTrailing(
                        selectionMode = uiState.selectionMode,
                        selected = selected,
                        onAddToShelf = { onPickShelf(listOf(entry)) },
                        onRemove = { actions.items.removeEntry(entry) },
                    )
                },
                modifier = libraryItemMotion().padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
internal fun HistoryList(
    navigator: LibraryNavigator,
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    listState: LazyListState,
    listTopPadding: Dp,
    onPickShelf: (List<HistoryEntryUi>) -> Unit,
) {
    if (uiState.isLoading) {
        // v4.0: skeleton stays invisible for the first 200ms so <300ms loads never flash.
        RavenLoadingSkeleton(
            rowCount = 6,
            modifier = Modifier.fillMaxSize().padding(top = listTopPadding),
        )
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = listTopPadding, bottom = if (uiState.selectionMode) librarySelectionBottomPadding() else 104.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
    historyFilters(actions, uiState)

    historyEntries(navigator, actions, uiState, onPickShelf)
    }
}

internal fun LibraryNavigator.openHistoryEntry(entry: HistoryEntryUi) {
    when {
        entry.kind.isAudio -> openAudioWork(
            siteId = entry.siteId,
            mediaId = entry.mediaId,
            url = entry.url,
            title = entry.title,
            coverUrl = entry.coverUrl,
        )
        entry.kind.isVideo -> openVideo(
            siteId = entry.siteId,
            mediaId = entry.mediaId,
            url = entry.url,
            title = entry.title,
            coverUrl = entry.coverUrl,
            offlineOnly = entry.siteId.isLocal,
        )
        else -> openReadingResume(entry.toResumeRecord())
    }
}

@Composable
internal fun HistoryRowTrailing(
    selectionMode: Boolean,
    selected: Boolean,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (selectionMode) {
        SelectCheckBadge(selected = selected)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RavenIconButton(
                onClick = onAddToShelf,
                modifier = Modifier.size(48.dp),
                contentDescription = "加入片单",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.BookmarkAdd,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            RavenIconButton(
                onClick = onRemove,
                modifier = Modifier.size(48.dp),
                contentDescription = "删除历史",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
