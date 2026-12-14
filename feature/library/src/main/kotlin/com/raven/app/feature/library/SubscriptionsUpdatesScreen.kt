package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

public enum class SubscriptionsUpdatesPane(val label: String) {
    INBOX("更新收件箱"),
    SUBSCRIPTIONS("订阅与追更"),
}

/** 通知与桌面快捷方式的旧深链分别直达收件箱和订阅管理。 */
@Composable
fun SubscriptionsUpdatesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    initialPane: SubscriptionsUpdatesPane = SubscriptionsUpdatesPane.INBOX,
    initialSiteId: SiteId? = null,
    sharedViewModel: SubscriptionsViewModel = koinViewModel(
        key = "subscriptions_updates_${initialSiteId?.value ?: "all"}",
        parameters = { parametersOf(SubscriptionsParams(initialSiteId)) },
    ),
    inboxViewModel: SubscriptionsViewModel = sharedViewModel,
    subscriptionsViewModel: SubscriptionsViewModel = sharedViewModel,
) {
    var pane by rememberSaveable(initialPane, saver = enumStateSaver(SubscriptionsUpdatesPane.entries)) {
        mutableStateOf(initialPane)
    }
    val active = if (pane == SubscriptionsUpdatesPane.INBOX) inboxViewModel else subscriptionsViewModel
    val uiState by active.uiState.collectAsStateWithLifecycle()
    val actions = remember(active) { subscriptionsScreenActions(active) }
    Column(
        modifier = modifier.fillMaxSize()
            .background(LocalRavenColors.current.canvas)
            .testTag("subscriptions_updates_screen"),
    ) {
        SubscriptionTopBar(
            pane, uiState, navigator::navigateBack, actions.groups.refreshAllUpdates, actions.inbox.markAllRead,
        )
        RavenSegmentedTabs(
            items = SubscriptionsUpdatesPane.entries,
            selectedItem = pane,
            labelProvider = SubscriptionsUpdatesPane::label,
            onItemSelected = { pane = it },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("subscriptions_updates_pane_tabs"),
        )
        when (pane) {
            SubscriptionsUpdatesPane.INBOX -> InboxContent(navigator, uiState, actions)
            SubscriptionsUpdatesPane.SUBSCRIPTIONS -> SubscriptionsScreen(
                navigator, uiState, actions, active.inbox,
            )
        }
    }
}

@Composable
internal fun SubscriptionTopBar(
    pane: SubscriptionsUpdatesPane,
    uiState: SubscriptionsUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onMarkRead: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val inbox = pane == SubscriptionsUpdatesPane.INBOX
    val refreshing = uiState.refreshProgress.isRefreshing
    val unread = if (inbox && uiState.hasInboxFilters) {
        remember(uiState.inboxItems) { uiState.inboxItems.count { !it.isRead } }
    } else uiState.unreadCount
    RavenTopBar(
        navigationIcon = { RavenBackAction(onClick = onBack) },
        titleContent = {
            SubscriptionTitle(inbox, uiState, unread)
        },
        actions = {
            if (inbox && unread > 0) {
                RavenIconButton(
                    icon = RavenIcons.Outlined.DoneAll,
                    contentDescription = stringResource(
                        if (uiState.hasInboxFilters) R.string.inbox_mark_filtered_read else R.string.inbox_mark_all_read,
                    ),
                    onClick = onMarkRead,
                    modifier = Modifier.testTag("inbox_mark_all_read_button"),
                )
            }
            if (inbox && uiState.totalInboxCount == 0 && !refreshing && !uiState.hasInboxFilters) return@RavenTopBar
            RavenIconButton(
                onClick = onRefresh,
                enabled = !refreshing,
                modifier = Modifier.testTag(if (inbox) "inbox_refresh_all_button" else "subscriptions_refresh_button"),
                contentDescription = stringResource(
                    if (refreshing) R.string.subscriptions_refreshing else R.string.subscriptions_refresh,
                ),
            ) {
                if (refreshing) {
                    RavenCircularProgress(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.crimson)
                } else {
                    Icon(RavenIcons.Outlined.Refresh, contentDescription = null, tint = colors.inkPrimary)
                }
            }
        },
    )
}

@Composable
private fun SubscriptionTitle(inbox: Boolean, state: SubscriptionsUiState, unread: Int) {
    val colors = LocalRavenColors.current
    val summary = when {
        !inbox -> stringResource(R.string.subscriptions_summary, state.visibleSubscriptionGroups.size)
        state.hasInboxFilters -> stringResource(R.string.inbox_filtered_summary, state.inboxItems.size, state.totalInboxCount)
        else -> stringResource(R.string.inbox_summary, state.totalInboxCount)
    }
    BoxWithConstraints {
        val type = MaterialTheme.typography
        val title = stringResource(R.string.subscriptions_updates_title)
        val titleWidth = with(LocalDensity.current) { type.titleLarge.fontSize.toDp() * title.length }
        val titleStyle = if (maxWidth < titleWidth) type.titleSmall else type.titleLarge
        Column {
            Text(
                title,
                style = titleStyle,
                color = colors.inkPrimary,
                modifier = Modifier.semantics { heading() },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val caption = type.bodySmall.tabular()
                Text(summary, style = caption, color = colors.inkSecondary)
                if (inbox) {
                    Text(stringResource(R.string.inbox_unread_count, unread), style = caption, color = colors.inkSecondary)
                }
            }
        }
    }
}
