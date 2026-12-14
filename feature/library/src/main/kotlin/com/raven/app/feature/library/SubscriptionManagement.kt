package com.raven.app.feature.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteId

internal fun LazyListScope.subscriptionManagementItems(
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
    onAdd: () -> Unit,
    onEdit: (SubscriptionGroup) -> Unit,
    onDelete: (SubscriptionGroup) -> Unit,
) {
    if (uiState.refreshProgress.isRefreshing) {
        item(key = "sub_refresh_progress", contentType = "progress") {
            InboxRefreshProgress(uiState.refreshProgress, Modifier.padding(horizontal = 16.dp))
        }
    }
    if (!uiState.message.isNullOrBlank()) {
        item(key = "sub_msg") {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = actions.ui.clearMessage,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (uiState.visibleSubscriptionGroups.isNotEmpty() ||
        uiState.subscriptionSiteOptions.isNotEmpty() || uiState.selectedSiteId != null
    ) {
        item(key = "sub_site_filter", contentType = "filter") {
            SubscriptionsToolbar(uiState, actions.groups.selectSubscriptionSite, onAdd)
        }
    }
    if (uiState.visibleSubscriptionGroups.isEmpty()) {
        item(key = "sub_empty") {
            RavenEmptyState(
                title = if (uiState.selectedSiteId == null) "暂无标签订阅" else "当前站点暂无订阅",
                message = "输入标签并选择要关注的站点。同一标签可以一起追踪多个站点。",
                icon = RavenIcons.Outlined.Subscriptions,
                actionLabel = stringResource(R.string.subscriptions_add),
                onActionClick = onAdd,
            )
        }
    } else {
        items(
            items = uiState.visibleSubscriptionGroups,
            key = { it.key },
        ) { group ->
            val isChecking = group.subscriptions.any { sub ->
                SubscriptionsViewModel.subscriptionSourceId(sub) in uiState.checkingSourceIds
            }
            SubscriptionGroupRow(
                group = group,
                siteLabels = uiState.siteLabels,
                isChecking = isChecking,
                onCheck = { actions.groups.checkSubscriptionGroup(group) },
                onEdit = { onEdit(group) },
                onDelete = { onDelete(group) },
                modifier = libraryItemMotion().padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun SubscriptionsToolbar(
    uiState: SubscriptionsUiState,
    onSelectSite: (SiteId?) -> Unit,
    onAdd: () -> Unit,
) {
    LibraryFilterRow(Modifier.padding(horizontal = 16.dp), actions = {
        if (uiState.visibleSubscriptionGroups.isNotEmpty()) {
            RavenTextButton(
                text = stringResource(R.string.subscriptions_add),
                leadingIcon = RavenIcons.Outlined.Add,
                onClick = onAdd,
                modifier = Modifier.testTag("subscriptions_add_button"),
            )
        }
    }) {
        LibrarySiteFilter(uiState.subscriptionSiteOptions, uiState.selectedSiteId, onSelectSite)
    }
}
