package com.raven.app.feature.settings

import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteId

@Composable
internal fun SettingsAccountRows(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    accountsExpanded: Boolean,
    onExpandAccounts: (Boolean) -> Unit,
    activeSiteId: SiteId,
) {
    val colors = LocalRavenColors.current
    val signedInCount = uiState.authSites.count { it.authState.isAuthenticated }
    RavenExpandableSection(
        expanded = accountsExpanded,
        onExpandedChange = onExpandAccounts,
        title = "管理站点账号",
        subtitle = "支持 ${uiState.authSites.size} 个认证站点的独立登录与注销",
        value = "$signedInCount / ${uiState.authSites.size} 已登录",
        icon = RavenIcons.Outlined.Security,
        modifier = Modifier.testTag("settings_manage_accounts_toggle"),
    ) {
        uiState.authSites.sortedByDescending { it.descriptor.id == activeSiteId }.forEach { entry ->
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = entry.descriptor.displayName,
                iconTint = if (entry.descriptor.id == activeSiteId) colors.crimson else colors.inkPrimary,
                subtitle = if (entry.authState.isAuthenticated) {
                    entry.authState.username ?: "已加密登录"
                } else {
                    entry.descriptor.defaultHost
                },
                showChevron = true,
                trailingContent = {
                    RavenStatusPill(
                        text = if (entry.authState.isAuthenticated) "已登录" else "未登录",
                        tone = if (entry.authState.isAuthenticated) {
                            RavenStatusTone.SUCCESS
                        } else {
                            RavenStatusTone.NEUTRAL
                        },
                    )
                },
                onClick = { navigator.openSiteAccount(entry.descriptor.id) },
                modifier = Modifier.testTag("settings_account_site_${entry.descriptor.id.value}"),
            )
        }
    }
}

internal fun LazyListScope.sitesGroup(
    content: SettingsListContent,
    groupFilter: SettingsGroup?,
    snackbarHost: SnackbarHostState,
) {
    val activeSite = content.uiState.activeSite
    val activeSiteId = activeSite?.id ?: content.uiState.settings.activeSiteId
    settingsGroup(SettingsGroup.SITES, groupFilter) {
        RavenGroupedSection(
            title = SettingsGroup.SITES.label,
            footer = "所有站点 Cookie 与 Bearer 令牌统一经 AndroidKeyStore AES-256-GCM 加密隔离，绝不发往媒体 CDN 或更新服务器。",
        ) {
            SettingsAccountRows(content.uiState, content.navigator, content.accountsExpanded, content.onExpandAccounts, activeSiteId)

            RavenGroupedDivider(insetWithIcon = true)
            ChallengeSessionSettingsRow(
                onLaunchChallenge = { siteId -> content.navigator.launchChallengeVerification(siteId) },
                snackbarHostState = snackbarHost,
            )

            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "站点屏蔽词",
                subtitle = activeSite?.let { "管理 ${it.displayName} 的标签与关键词屏蔽规则" }
                    ?: "管理当前站点屏蔽词",
                value = "${content.uiState.activeSiteBlockedTermsCount} 条",
                icon = RavenIcons.Outlined.Block,
                showChevron = true,
                onClick = { content.navigator.openBlockedTerms(activeSiteId) },
                modifier = Modifier.testTag("settings_blocked_terms_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "启用屏蔽词过滤",
                subtitle = "关闭后可临时查看全部条目，保留规则列表不丢失",
                icon = RavenIcons.Outlined.VisibilityOff,
                checked = content.uiState.settings.blockedTermsEnabled,
                onCheckedChange = content.actions.onToggleBlockedTermsEnabled,
                modifier = Modifier.testTag("settings_blocked_terms_enabled_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "长按屏蔽默认作用于全局",
                subtitle = "开启后长按作品标签屏蔽会默认加入全局规则，否则仅对当前站点生效",
                icon = RavenIcons.Outlined.Public,
                checked = content.uiState.settings.blockTagsGlobally,
                onCheckedChange = content.actions.onToggleBlockTagsGlobally,
                modifier = Modifier.testTag("settings_block_tags_globally_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "网络诊断与镜像状态",
                subtitle = "查看系统代理、路由纪元 #${content.uiState.routeEpoch}、站点镜像租约与 DNS/TLS 实测",
                value = if (content.uiState.isConnectedNetwork) "在线" else "离线",
                icon = RavenIcons.Outlined.NetworkCheck,
                showChevron = true,
                onClick = {
                    content.actions.onOpenDiagnostics(activeSiteId)
                    content.onOpenSheet(SettingsSheetKind.DIAGNOSTICS)
                },
                modifier = Modifier.testTag("settings_network_diagnostics_row"),
            )
        }
    }
}
