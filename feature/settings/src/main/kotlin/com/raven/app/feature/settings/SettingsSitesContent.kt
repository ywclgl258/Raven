package com.raven.app.feature.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.CopyAppProtocol
import java.util.Locale

@Composable
internal fun SettingsAccountRows(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    accountsExpanded: Boolean,
    onExpandAccounts: (Boolean) -> Unit,
    activeSiteId: SiteId,
    searchQuery: String = "",
) {
    val hasAgeConfirmation = uiState.authSites.any { it.authMode == AuthMode.AgeConfirmation }
    val verifiedCount = uiState.authSites.count { it.authState.isAuthenticated }
    val siteCount = uiState.authSites.size
    val sortedSites = remember(uiState.authSites, activeSiteId) {
        uiState.authSites.sortedWith(
            compareByDescending<AuthSiteAccountItem> {
                it.authMode != AuthMode.AgeConfirmation && it.authState.sessionExpired
            }.thenByDescending { it.descriptor.id == activeSiteId },
        )
    }
    val trimmedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val matchedSites = remember(sortedSites, trimmedQuery) {
        if (trimmedQuery.isEmpty()) sortedSites
        else sortedSites.filter { it.matchesSiteQuery(trimmedQuery) }.ifEmpty { sortedSites }
    }
    val prioritySites = remember(matchedSites, activeSiteId, trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) emptyList()
        else matchedSites.filter {
            (it.authMode != AuthMode.AgeConfirmation && it.authState.sessionExpired) || it.descriptor.id == activeSiteId
        }
    }
    val priorityIds = remember(prioritySites) { prioritySites.mapTo(HashSet()) { it.descriptor.id } }
    val collapsibleSites = remember(matchedSites, priorityIds, trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) matchedSites else matchedSites.filterNot { it.descriptor.id in priorityIds }
    }
    prioritySites.forEachIndexed { index, entry ->
        if (index > 0) RavenGroupedDivider(insetWithIcon = true)
        SettingsSiteAccountRow(entry = entry, activeSiteId = activeSiteId, onClick = { navigator.openSiteAccount(entry.descriptor.id) })
    }
    if (collapsibleSites.isNotEmpty()) {
        if (prioritySites.isNotEmpty()) RavenGroupedDivider(insetWithIcon = true)
        RavenExpandableSection(
            expanded = accountsExpanded || trimmedQuery.isNotEmpty(),
            onExpandedChange = onExpandAccounts,
            title = if (hasAgeConfirmation) stringResource(R.string.settings_site_access_title) else "更多认证站点",
            subtitle = if (hasAgeConfirmation) {
                stringResource(R.string.settings_site_access_subtitle)
            } else {
                "支持 $siteCount 个认证站点的独立登录与注销"
            },
            value = if (hasAgeConfirmation) {
                stringResource(R.string.settings_site_access_status, verifiedCount, siteCount)
            } else {
                "$verifiedCount / $siteCount 已登录"
            },
            icon = RavenIcons.Outlined.Security,
            modifier = Modifier.testTag("settings_manage_accounts_toggle"),
        ) {
            collapsibleSites.forEach { entry ->
                RavenGroupedDivider(insetWithIcon = true)
                SettingsSiteAccountRow(entry = entry, activeSiteId = activeSiteId, onClick = { navigator.openSiteAccount(entry.descriptor.id) })
            }
        }
    }
}

private fun AuthSiteAccountItem.matchesSiteQuery(lowercaseQuery: String): Boolean {
    val terms = lowercaseQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val hay = "${descriptor.displayName} ${descriptor.shortName} ${descriptor.defaultHost} ${descriptor.id.value}".lowercase(Locale.ROOT)
    return terms.all { it in hay }
}

@Composable
private fun SettingsSiteAccountRow(
    entry: AuthSiteAccountItem,
    activeSiteId: SiteId,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val isAgeConfirmation = entry.authMode == AuthMode.AgeConfirmation
    val isAuthenticated = entry.authState.isAuthenticated
    val isExpired = !isAgeConfirmation && entry.authState.sessionExpired
    RavenGroupedRow(
        title = entry.descriptor.displayName,
        iconTint = when {
            isExpired -> colors.warning
            entry.descriptor.id == activeSiteId -> colors.crimson
            else -> colors.inkPrimary
        },
        subtitle = when {
            isAgeConfirmation -> stringResource(
                if (entry.authState.automaticAgeConfirmation) R.string.site_age_confirmation_automatic_on
                else R.string.site_age_confirmation_automatic_off,
            )
            isAuthenticated -> entry.authState.username ?: "已加密登录"
            else -> entry.descriptor.defaultHost
        },
        showChevron = true,
        trailingContent = {
            RavenStatusPill(
                text = if (isAgeConfirmation) {
                    stringResource(
                        if (isAuthenticated) R.string.site_age_confirmation_confirmed
                        else R.string.site_age_confirmation_required,
                    )
                } else {
                    val shared = entry.descriptor.id.accountId != entry.descriptor.id
                    when {
                        isExpired -> "登录已过期"
                        isAuthenticated && shared && entry.descriptor.networkProfile.requiresAuthGate -> "共享登录"
                        isAuthenticated -> "已登录"
                        else -> "未登录"
                    }
                },
                tone = when {
                    isExpired -> RavenStatusTone.WARNING
                    isAuthenticated -> RavenStatusTone.SUCCESS
                    else -> RavenStatusTone.NEUTRAL
                },
            )
        },
        onClick = onClick,
        modifier = Modifier.testTag("settings_account_site_${entry.descriptor.id.value}"),
    )
}

@Composable
internal fun SettingsListContent.SiteAccessRows() {
    val activeSiteId = uiState.activeSite?.id ?: uiState.settings.activeSiteId
    SettingsAccountRows(uiState, navigator, accountsExpanded, onExpandAccounts, activeSiteId, searchQuery)
    RavenGroupedDivider(insetWithIcon = true)
    ChallengeSessionSettingsRow(
        onLaunchChallenge = { navigator.launchChallengeVerification(it) },
        snackbarHostState = snackbarHost,
    )
}

@Composable
internal fun SettingsListContent.NetworkDiagnosticsRow() {
    val activeSiteId = uiState.activeSite?.id ?: uiState.settings.activeSiteId
    if (uiState.allSites.any { CopyAppProtocol.supportsDirectRouting(it.id) }) {
        RavenGroupedSwitchRow(
            title = "拷贝站点直连",
            subtitle = "拷贝漫画和拷贝轻小说通过本机网络直连，不经过 VPN 或系统代理。站点可见真实出口 IP，需 VPN 允许分流。",
            checked = uiState.copyDirectEnabled,
            onCheckedChange = actions.diagnostics.onCopyDirectChange,
            modifier = Modifier.testTag("settings_copy_direct"),
        )
        RavenGroupedDivider()
    }
    RavenGroupedSwitchRow(
        title = "备用媒体 CDN",
        subtitle = "当主视频或封面 CDN 连接缓慢或受限时，自动切换至已验证的备用 CDN 线路",
        checked = uiState.backupMediaCdnEnabled,
        onCheckedChange = actions.diagnostics.onBackupMediaCdnChange,
        modifier = Modifier.testTag("settings_backup_media_cdn"),
    )
    RavenGroupedDivider()
    RavenGroupedRow(
        title = "网络诊断与镜像状态",
        subtitle = "查看系统代理、路由纪元 #${uiState.routeEpoch}、站点镜像租约与 DNS/TLS 实测",
        value = if (uiState.isConnectedNetwork) "在线" else "离线",
        icon = RavenIcons.Outlined.NetworkCheck,
        showChevron = true,
        onClick = {
            actions.diagnostics.onOpenDiagnostics(activeSiteId)
            onOpenSheet(SettingsSheetKind.DIAGNOSTICS)
        },
        modifier = Modifier.testTag("settings_network_diagnostics_row"),
    )
}
