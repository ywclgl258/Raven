package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SavedSearch

@Composable
internal fun SubscriptionGroupEditor(
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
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
                actions.groups.clearGroupEditorError()
            }
        },
        onSave = { slug, label, coverage, siteIds ->
            val group = editingGroup
            if (group == null) {
                actions.groups.createSubscriptionGroup(slug, label, coverage, siteIds)
            } else {
                actions.groups.updateSubscriptionGroup(group, label, coverage, siteIds)
            }
        },
    )
}

@Composable
internal fun ConfirmGroupDelete(
    actions: SubscriptionsScreenActions,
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
            actions.groups.deleteSubscriptionGroup(group)
        },
    )
}

@Composable
internal fun ConfirmSavedSearchDelete(
    actions: SubscriptionsScreenActions,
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
            actions.groups.deleteSavedSearch(saved)
        },
    )
}

/**
 * 「标签订阅」首入导览的非阻断内联提示：与内容同屏共存、随时关闭（DESIGN_SYSTEM §8.4）。
 * 完整功能指南保留在设置页按需查阅。
 */
@Composable
internal fun SubscriptionsTutorial(uiState: SubscriptionsUiState, actions: SubscriptionsScreenActions) {
    if (!uiState.showSubscriptionsTutorial) return
    RavenInlineBanner(
        title = "标签订阅指南",
        message = SUBSCRIPTION_GUIDE_MESSAGE,
        icon = RavenIcons.Outlined.AutoAwesome,
        messageMaxLines = 8,
        action = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenButton(
                    text = "知道了",
                    onClick = actions.ui.completeSubscriptionsTutorial,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
                RavenButton(
                    text = "跳过全部引导",
                    onClick = actions.ui.skipAllTutorials,
                    modifier = Modifier.weight(1f),
                    emphasis = RavenButtonEmphasis.Low,
                    tone = RavenButtonTone.Neutral,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
}

private val SUBSCRIPTION_GUIDE_STEPS = listOf(
    RavenTutorialStep(
        title = "长按任意作品标签快速订阅",
        description = "「订阅」只针对标签更新（作品请使用「收藏」）。除了在此手动添加，在任意作品详情页长按标签也能一键订阅或取消订阅。",
    ),
    RavenTutorialStep(
        title = "一键检查全部订阅动态",
        description = "同一标签可在多个站点聚合成一条订阅，点击右上角刷新按钮即可自动拉取各站最新作品并汇总到订阅收件箱。",
    ),
)

private val SUBSCRIPTION_GUIDE_MESSAGE =
    SUBSCRIPTION_GUIDE_STEPS.joinToString("\n") { "· ${it.title}：${it.description}" }
