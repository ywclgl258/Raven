package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.tabular

internal fun LazyListScope.groupRefreshProgress(uiState: SubscriptionsUiState) {
    if (uiState.refreshProgress.isRefreshing) {
        item(key = "sub_refresh_progress") {
            val colors = LocalRavenColors.current
            val p = uiState.refreshProgress
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "正在并发检查更新（${p.completedSources} / ${p.totalSources}）…",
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

}

internal fun LazyListScope.subscriptionManagementItems(
    uiState: SubscriptionsUiState,
    viewModel: SubscriptionsViewModel,
    onAdd: () -> Unit,
    onEdit: (SubscriptionGroup) -> Unit,
    onDelete: (SubscriptionGroup) -> Unit,
) {
    groupRefreshProgress(uiState)
    if (!uiState.message.isNullOrBlank()) {
        item(key = "sub_msg") {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = viewModel::clearMessage,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (uiState.subscriptionSiteOptions.isNotEmpty()) {
        item(key = "sub_site_chips") {
            LibrarySiteFilterChips(
                options = uiState.subscriptionSiteOptions,
                selectedSiteId = uiState.selectedSiteId,
                onSelectSite = viewModel::selectSubscriptionSite,
            )
        }
    }
        if (uiState.visibleSubscriptionGroups.isEmpty()) {
            item(key = "sub_empty") {
                RavenEmptyState(
                    title = if (uiState.selectedSiteId == null) "暂无订阅设置" else "当前站点暂无订阅",
                    message = "添加标签 Slug 并选择单站点、多站点或全站点范围，即可在多个站点聚合成一条逻辑订阅。",
                    icon = RavenIcons.Outlined.Subscriptions,
                    actionLabel = "添加订阅",
                    onActionClick = onAdd,
                )
            }
        } else {
            item(key = "sub_add_entry") {
                RavenPrimaryButton(
                    text = "添加标签订阅",
                    onClick = onAdd,
                    leadingIcon = RavenIcons.Outlined.Add,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("subscriptions_add_entry_button"),
                )
            }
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
                    onCheck = { viewModel.checkSubscriptionGroup(group) },
                    onEdit = { onEdit(group) },
                    onDelete = { onDelete(group) },
                    modifier = libraryItemMotion().padding(horizontal = 16.dp),
                )
            }
        }
}

@Composable
internal fun SubscriptionsToolbar(uiState: SubscriptionsUiState, viewModel: SubscriptionsViewModel, onAdd: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${uiState.visibleSubscriptionGroups.size} 个标签订阅",
            style = RavenTabularMediumTextStyle,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        RavenIconButton(
            onClick = onAdd,
            modifier = Modifier.testTag("subscriptions_add_button"),
            contentDescription = "添加订阅",
        ) {
            Icon(RavenIcons.Outlined.Add, contentDescription = null, tint = colors.inkPrimary)
        }
        RavenIconButton(
            onClick = { viewModel.refreshAllUpdates() },
            enabled = !uiState.refreshProgress.isRefreshing,
            modifier = Modifier.testTag("subscriptions_refresh_button"),
            contentDescription = "检查更新",
        ) {
            Icon(RavenIcons.Outlined.Refresh, contentDescription = null, tint = colors.inkPrimary)
        }
    }
}
