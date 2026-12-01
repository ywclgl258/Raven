package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SavedSearch

@Composable
internal fun SubscriptionGroupEditor(
    uiState: SubscriptionsUiState,
    viewModel: SubscriptionsViewModel,
    onClose: () -> Unit,
    editingGroup: SubscriptionGroup?,
) {
    SubscriptionEditorSheet(
        initialGroup = editingGroup,
        eligibleSites = uiState.onlineTagSearchSites,
        siteLabels = uiState.siteLabels,
        isSaving = uiState.isSavingGroup,
        errorMessage = uiState.groupSaveError,
        onDismiss = {
            if (!uiState.isSavingGroup) {
                onClose()
                viewModel.clearGroupEditorError()
            }
        },
        onSave = { slug, label, coverage, siteIds ->
            val group = editingGroup
            if (group == null) {
                viewModel.createSubscriptionGroup(
                    slug = slug,
                    label = label,
                    coverage = coverage,
                    selectedSiteIds = siteIds,
                )
            } else {
                viewModel.updateSubscriptionGroup(
                    group = group,
                    label = label,
                    coverage = coverage,
                    selectedSiteIds = siteIds,
                )
            }
        },
    )
}

@Composable
internal fun ConfirmGroupDelete(
    viewModel: SubscriptionsViewModel,
    group: SubscriptionGroup,
    onCloseGroup: () -> Unit,
) {
    RavenConfirmDialog(
        onDismissRequest = { onCloseGroup() },
        title = "删除订阅「${group.label}」？",
        message = "将从 ${group.siteCount} 个站点取消订阅，并清除对应的标签更新记录。",
        confirmLabel = "删除订阅",
        destructive = true,
        onConfirm = {
            onCloseGroup()
            viewModel.deleteSubscriptionGroup(group)
        },
    )
}

@Composable
internal fun ConfirmSavedSearchDelete(
    viewModel: SubscriptionsViewModel,
    saved: SavedSearch,
    onCloseSearch: () -> Unit,
) {
    RavenConfirmDialog(
        onDismissRequest = { onCloseSearch() },
        title = "删除保存的搜索「${saved.name}」？",
        message = "将移除该保存的搜索条件及其对应的收件箱更新记录。",
        confirmLabel = "删除",
        destructive = true,
        onConfirm = {
            onCloseSearch()
            viewModel.deleteSavedSearch(saved)
        },
    )
}

@Composable
internal fun SubscriptionsTutorial(uiState: SubscriptionsUiState, viewModel: SubscriptionsViewModel) {
    if (uiState.showSubscriptionsTutorial) {
        RavenFeatureTutorialDialog(
            featureTitle = "标签订阅指南",
            steps = listOf(
                RavenTutorialStep(
                    badge = "订阅专用于标签",
                    title = "长按任意作品标签快速订阅",
                    description = "「订阅」只针对标签更新（作品请使用「收藏」）。除了在此手动添加，在任意作品详情页长按标签也能一键订阅或取消订阅。",
                    icon = RavenIcons.Outlined.Subscriptions,
                ),
                RavenTutorialStep(
                    badge = "多站聚合更新",
                    title = "一键检查全部订阅动态",
                    description = "同一标签可在多个站点聚合成一条订阅，点击右上角刷新按钮即可自动拉取各站最新作品并汇总到订阅收件箱。",
                    icon = RavenIcons.Outlined.NotificationsActive,
                ),
            ),
            onComplete = viewModel::completeSubscriptionsTutorial,
            onSkipAll = viewModel::skipAllTutorials,
        )
    }
}
