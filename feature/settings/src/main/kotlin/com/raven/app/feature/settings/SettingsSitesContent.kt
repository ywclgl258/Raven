package com.raven.app.feature.settings

import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode

@Composable
internal fun SettingsAccountRows(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    accountsExpanded: Boolean,
    onExpandAccounts: (Boolean) -> Unit,
    activeSiteId: SiteId,
) {
    val colors = LocalRavenColors.current
    val hasAgeConfirmation = uiState.authSites.any { it.authMode == AuthMode.AgeConfirmation }
    val verifiedCount = uiState.authSites.count { it.authState.isAuthenticated }
    val siteCount = uiState.authSites.size
    RavenExpandableSection(
        expanded = accountsExpanded,
        onExpandedChange = onExpandAccounts,
        title = if (hasAgeConfirmation) stringResource(R.string.settings_site_access_title) else "管理站点账号",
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
        uiState.authSites.sortedByDescending { it.descriptor.id == activeSiteId }.forEach { entry ->
            val isAgeConfirmation = entry.authMode == AuthMode.AgeConfirmation
            val isAuthenticated = entry.authState.isAuthenticated
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = entry.descriptor.displayName,
                iconTint = if (entry.descriptor.id == activeSiteId) colors.crimson else colors.inkPrimary,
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
                                entry.authState.sessionExpired -> "登录已过期"
                                isAuthenticated && shared && entry.descriptor.networkProfile.requiresAuthGate -> "共享登录"
                                isAuthenticated -> "已登录"
                                else -> "未登录"
                            }
                        },
                        tone = if (isAuthenticated) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                    )
                },
                onClick = { navigator.openSiteAccount(entry.descriptor.id) },
                modifier = Modifier.testTag("settings_account_site_${entry.descriptor.id.value}"),
            )
        }
    }
}

@Composable
internal fun SettingsListContent.SiteAccessRows() {
    val activeSiteId = uiState.activeSite?.id ?: uiState.settings.activeSiteId
    SettingsAccountRows(uiState, navigator, accountsExpanded, onExpandAccounts, activeSiteId)
    RavenGroupedDivider(insetWithIcon = true)
    ChallengeSessionSettingsRow(
        onLaunchChallenge = { navigator.launchChallengeVerification(it) },
        snackbarHostState = snackbarHost,
    )
}

@Composable
internal fun SettingsListContent.NetworkDiagnosticsRow() {
    val activeSiteId = uiState.activeSite?.id ?: uiState.settings.activeSiteId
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
