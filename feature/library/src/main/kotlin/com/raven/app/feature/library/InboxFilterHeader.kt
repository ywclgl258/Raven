package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
internal fun InboxRefreshProgress(colors: RavenExtendedColors, uiState: SubscriptionsUiState) {
    if (uiState.refreshProgress.isRefreshing) {
        val p = uiState.refreshProgress
        Column(
            modifier = Modifier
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
    onClearMessage: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleUnreadOnly: () -> Unit,
    onSelectSourceFilter: (InboxSourceFilter) -> Unit,
    onSelectSiteFilter: (SiteId?) -> Unit,
) {
    val colors = LocalRavenColors.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InboxRefreshProgress(colors, uiState)

        if (!uiState.message.isNullOrBlank()) {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = onClearMessage,
            )
        }

        if (uiState.totalInboxCount == 0 && uiState.inboxSearchQuery.isEmpty() && !uiState.inboxUnreadOnly &&
            uiState.inboxSourceFilter == InboxSourceFilter.ALL && uiState.inboxSiteFilter == null
        ) return@Column
        RavenSearchField(
            query = uiState.inboxSearchQuery,
            onQueryChange = onSearchQueryChange,
            placeholder = "搜索标题、站点或订阅来源…",
            modifier = Modifier.testTag("inbox_search_field"),
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenFilterChip(
                    label = "仅看未读 (${uiState.unreadCount})",
                    selected = uiState.inboxUnreadOnly,
                    onClick = onToggleUnreadOnly,
                    modifier = Modifier.testTag("inbox_unread_filter_chip"),
                )
            }
            RavenFilterChipRow(
                items = InboxSourceFilter.entries,
                selectedItem = uiState.inboxSourceFilter,
                labelProvider = { filter ->
                    when (filter) {
                        InboxSourceFilter.ALL -> filter.label
                        InboxSourceFilter.TAG_SUBSCRIPTION ->
                            if (uiState.unreadTagCount > 0) "${filter.label} (${uiState.unreadTagCount})" else filter.label
                        InboxSourceFilter.SAVED_SEARCH ->
                            if (uiState.unreadSavedSearchCount > 0) "${filter.label} (${uiState.unreadSavedSearchCount})" else filter.label
                        InboxSourceFilter.SERIES_FOLLOW ->
                            if (uiState.unreadSeriesCount > 0) "${filter.label} (${uiState.unreadSeriesCount})" else filter.label
                    }
                },
                onItemSelected = onSelectSourceFilter,
                keyProvider = { it.name },
                contentPadding = PaddingValues(0.dp),
            )
        }

        if (uiState.inboxSiteOptions.isNotEmpty()) {
            LibrarySiteFilterChips(
                options = uiState.inboxSiteOptions,
                selectedSiteId = uiState.inboxSiteFilter,
                onSelectSite = onSelectSiteFilter,
                contentPadding = PaddingValues(0.dp),
            )
        }
    }
}

@Composable
internal fun SubscriptionUpdatesEmptyState(
    uiState: SubscriptionsUiState,
    onRefresh: () -> Unit,
    onClearSearch: () -> Unit,
    onViewAll: () -> Unit,
) {
    if (uiState.refreshProgress.isRefreshing) return
    val isSearching = uiState.inboxSearchQuery.isNotBlank()
    RavenEmptyState(
        title = when {
            isSearching -> "没有匹配的订阅更新"
            uiState.inboxUnreadOnly -> "没有未读订阅更新"
            else -> "暂无订阅更新"
        },
        message = when {
            isSearching -> "尝试更换关键词，或清除搜索与筛选条件后重试。"
            uiState.inboxUnreadOnly -> "所有标签订阅与保存搜索的新内容均已阅读。"
            else -> "首次检查会记住当前进度，此后只显示新增作品。"
        },
        icon = RavenIcons.Outlined.NotificationsActive,
        actionLabel = when {
            isSearching -> "清除搜索"
            uiState.inboxUnreadOnly -> "查看全部记录"
            else -> "立即检查更新"
        },
        onActionClick = {
            when {
                isSearching -> onClearSearch()
                uiState.inboxUnreadOnly -> onViewAll()
                else -> onRefresh()
            }
        },
    )
}
