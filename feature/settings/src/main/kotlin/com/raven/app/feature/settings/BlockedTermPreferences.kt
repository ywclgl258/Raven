@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListScope

internal fun LazyListScope.blockedTermPreferences(
    uiState: BlockedTermsUiState,
    onSelectScope: (BlockedTermsScope) -> Unit,
    onToggleBlockTagsGlobally: (Boolean) -> Unit,
    onToggleBlockedTermsEnabled: (Boolean) -> Unit,
    siteShortName: String,
) {
    if (!uiState.siteId.isGlobal) {
        item(key = "blocked_terms_scope_toggle") {
            BlockedTermsScopeSegmentedControl(
                selected = uiState.selectedScope,
                globalCount = uiState.globalTermsCount,
                siteLabel = siteShortName,
                siteCount = uiState.siteTermsCount,
                onSelect = onSelectScope,
            )
        }
    }

    item(key = "blocked_terms_global_sync_section") {
        RavenGroupedSection(
            footer = "“启用屏蔽词过滤”控制全局与单站屏蔽规则是否即时生效；“长按屏蔽默认作用于全局”仅决定在播放器或图集详情页长按屏蔽标签时的默认写入范围。",
        ) {
            RavenGroupedSwitchRow(
                title = "启用屏蔽词过滤",
                subtitle = "关闭后可临时查看全部条目，保留规则列表不丢失",
                icon = RavenIcons.Outlined.VisibilityOff,
                checked = uiState.blockedTermsEnabled,
                onCheckedChange = onToggleBlockedTermsEnabled,
                modifier = Modifier.testTag("blocked_terms_enabled_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "长按屏蔽默认作用于全局",
                subtitle = "开启后长按作品标签屏蔽会默认加入全局规则，否则仅对当前站点生效",
                icon = RavenIcons.Outlined.Public,
                checked = uiState.blockTagsGlobally,
                onCheckedChange = onToggleBlockTagsGlobally,
                modifier = Modifier.testTag("blocked_terms_global_sync_switch"),
            )
        }
    }

}

@Composable
internal fun ConfirmClearBlockedTerms(
    uiState: BlockedTermsUiState,
    onClearAll: () -> Unit,
    isGlobalScope: Boolean,
    siteDisplayName: String,
    onDismiss: () -> Unit,
) {
    com.raven.app.core.designsystem.component.RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = if (isGlobalScope) "清空全部全局屏蔽词？" else "清空本站全部屏蔽词？",
        message = if (isGlobalScope) {
            "将移除全部 ${uiState.terms.size} 条全局屏蔽规则，各站点独立屏蔽词不受影响。"
        } else {
            "将移除 $siteDisplayName 的全部 ${uiState.terms.size} 条屏蔽规则，全局屏蔽词与其他站点不受影响。"
        },
        confirmLabel = "确认清空",
        destructive = true,
        onConfirm = {
            onDismiss()
            onClearAll()
        },
        modifier = Modifier.testTag("blocked_terms_clear_sheet"),
    )
}
