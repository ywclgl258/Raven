package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun InboxRefreshProgress(p: InboxRefreshProgress, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    if (p.isRefreshing) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .ravenCardSurface(shape = RavenShapes.ControlShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "正在检查订阅与保存搜索（${p.completedSources} / ${p.totalSources}）…",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkPrimary,
            )
            if (p.totalSources > 0) {
                RavenLinearProgress(
                    progress = {
                        (p.completedSources.toFloat() / p.totalSources.toFloat()).coerceIn(0f, 1f)
                    },
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun SubscriptionUpdatesHeader(
    uiState: SubscriptionsUiState,
    actions: InboxActions,
    layout: LibraryCollectionLayout,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        InboxRefreshProgress(uiState.refreshProgress)
        uiState.message?.takeIf { it.isNotBlank() }?.let {
            LibraryFeedbackBanner(message = it, tone = RavenStatusTone.ACCENT, onDismiss = actions.onClearMessage)
        }
        if (uiState.totalInboxCount == 0 && !uiState.hasInboxFilters && uiState.inboxSearchQuery.isEmpty()) return@Column
        RavenSearchField(
            query = uiState.inboxSearchQuery,
            onQueryChange = actions.filters.updateInboxSearchQuery,
            placeholder = stringResource(R.string.inbox_search_hint),
            modifier = Modifier.testTag("inbox_search_field"),
        )
        LibraryFilterRow(actions = { LibraryCollectionLayoutButton(layout, actions.onToggleLayout) }) {
            RavenFilterChip(
                label = stringResource(R.string.inbox_filter_unread),
                selected = uiState.inboxUnreadOnly,
                onClick = { actions.filters.setInboxUnreadOnly(!uiState.inboxUnreadOnly) },
                modifier = Modifier.testTag("inbox_unread_filter_chip"),
            )
            InboxSourcePicker(uiState, actions.filters.selectInboxSourceFilter)
            LibrarySiteFilter(uiState.inboxSiteOptions, uiState.inboxSiteFilter, actions.filters.selectInboxSiteFilter)
        }
    }
}

@Composable
private fun InboxSourcePicker(state: SubscriptionsUiState, onSelect: (InboxSourceFilter) -> Unit) {
    val counts = mapOf(
        InboxSourceFilter.TAG_SUBSCRIPTION to state.unreadTagCount,
        InboxSourceFilter.SAVED_SEARCH to state.unreadSavedSearchCount,
        InboxSourceFilter.SERIES_FOLLOW to state.unreadSeriesCount,
    )
    val sourceLabel = stringResource(R.string.inbox_source_label)
    val unreadFormat = stringResource(R.string.inbox_source_unread)
    LibraryFilterPicker(
        title = stringResource(R.string.inbox_filter_source),
        options = InboxSourceFilter.entries,
        current = state.inboxSourceFilter,
        onSelect = onSelect,
        label = { if (it == InboxSourceFilter.ALL) sourceLabel else it.label },
        optionLabel = { source ->
            val unread = counts[source] ?: 0
            if (unread > 0) unreadFormat.format(source.label, unread) else source.label
        },
    )
}

@Composable
internal fun SubscriptionUpdatesEmptyState(uiState: SubscriptionsUiState, actions: InboxActions) {
    if (uiState.refreshProgress.isRefreshing) return
    val filtered = uiState.hasInboxFilters
    val unreadOnly = uiState.inboxUnreadOnly && uiState.unreadCount == 0
    RavenEmptyState(
        title = when {
            unreadOnly -> stringResource(R.string.inbox_no_unread)
            filtered -> stringResource(R.string.inbox_filter_empty)
            else -> "暂无订阅更新"
        },
        message = when {
            unreadOnly -> stringResource(R.string.inbox_read_message)
            filtered -> stringResource(R.string.inbox_filter_empty_message)
            else -> "首次检查会记住当前进度，此后只显示新增作品。"
        },
        actionLabel = when {
            !filtered -> "立即检查更新"
            uiState.inboxSearchQuery.isNotBlank() -> stringResource(R.string.inbox_clear_search_filters)
            else -> stringResource(R.string.inbox_clear_filters)
        },
        onActionClick = if (filtered) actions.filters.resetFilters else actions.onRefresh,
        icon = RavenIcons.Outlined.NotificationsActive,
    )
}
