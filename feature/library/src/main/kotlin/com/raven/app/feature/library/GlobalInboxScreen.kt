package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.model.UpdateInboxItem
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun InboxToolbar(
    colors: RavenExtendedColors,
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
    layout: LibraryCollectionLayout,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LibraryCollectionLayoutButton(
            layout = layout,
            onToggle = onToggle,
        )
        Text(
            text = if (uiState.unreadCount > 0) "${uiState.unreadCount} 条未读" else "全部已读",
            style = RavenTabularMediumTextStyle,
            color = if (uiState.unreadCount > 0) colors.crimson else colors.inkTertiary,
            modifier = Modifier.weight(1f),
        )
        RavenIconButton(
            onClick = actions.groups.refreshAllUpdates,
            enabled = !uiState.refreshProgress.isRefreshing,
            modifier = Modifier.testTag("inbox_refresh_all_button"),
            contentDescription = if (uiState.refreshProgress.isRefreshing) null else "检查订阅更新",
        ) {
            if (uiState.refreshProgress.isRefreshing) {
                RavenCircularProgress(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.crimson,
                )
            } else {
                Icon(
                    imageVector = RavenIcons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
        if (uiState.inboxItems.any { !it.isRead }) {
            RavenIconButton(
                onClick = actions.inbox.markAllRead,
                modifier = Modifier.testTag("inbox_mark_all_read_button"),
                contentDescription = "全部标为已读",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.DoneAll,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
    }
}

@Composable
fun GlobalInboxScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: SubscriptionsViewModel = koinViewModel(
        key = "global_inbox",
        parameters = { parametersOf(SubscriptionsParams(null)) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val screenActions = subscriptionsScreenActions(viewModel)
    val colors = LocalRavenColors.current
    var layout by rememberSaveable(saver = LibraryCollectionLayoutSaver) {
        mutableStateOf(LibraryCollectionLayout.WATERFALL)
    }
    var actionTarget by remember { mutableStateOf<UpdateInboxItem?>(null) }
    val actions = InboxActions(
        onClearMessage = viewModel::clearMessage,
        onRefresh = { viewModel.refreshAllUpdates() },
        onSearchQueryChange = viewModel::updateInboxSearchQuery,
        onToggleUnreadOnly = { viewModel.setInboxUnreadOnly(!uiState.inboxUnreadOnly) },        onSelectSourceFilter = viewModel::selectInboxSourceFilter,
        onSelectSiteFilter = viewModel::selectInboxSiteFilter,
        onItemClick = { entry ->
            if (!entry.isRead) viewModel.markRead(entry.id)
            navigator.openInboxItem(entry)
        },
        onItemMenuClick = { actionTarget = it },
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("global_inbox_screen"),
    ) {
        // 合并进「订阅与更新」双分栏时的紧凑工具行（无独立顶栏）。
        InboxToolbar(colors, uiState, screenActions, layout, onToggle = {
            layout = if (layout == LibraryCollectionLayout.WATERFALL) LibraryCollectionLayout.LIST else LibraryCollectionLayout.WATERFALL
        })
        if (layout == LibraryCollectionLayout.WATERFALL) {
            SubscriptionUpdatesWaterfall(uiState, actions)
        } else {
            SubscriptionUpdatesList(uiState, actions)
        }
    }
    actionTarget?.let { target ->
        InboxItemMenu(navigator, uiState, screenActions, { actionTarget = null }, target)
    }
}
