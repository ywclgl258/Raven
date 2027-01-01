@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun AuthActions(
    verificationMode: VerificationMode,
    phase: SiteAuthPhase,
    browserAvailable: Boolean,
    onPrimaryAction: () -> Unit,
    onRestart: () -> Unit,
    onOpenExternalBrowser: () -> Unit,
    onOpenManualImport: () -> Unit = {},
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsPrimaryButton(
            text = when {
                verificationMode == VerificationMode.CHALLENGE -> "保存验证状态"
                phase == SiteAuthPhase.TARGET_FAILED -> "重试校验"
                else -> "验证登录"
            },
            icon = RavenIcons.Outlined.Check,
            enabled = browserAvailable && phase.canVerify &&
                (verificationMode != VerificationMode.CHALLENGE || phase != SiteAuthPhase.TARGET_FAILED),
            loading = phase == SiteAuthPhase.VERIFYING || phase == SiteAuthPhase.COPYING_IDENTITY,
            onClick = onPrimaryAction,
            modifier = Modifier.testTag("site_auth_verify_button"),
        )
        SettingsSecondaryButton(
            text = if (verificationMode == VerificationMode.CHALLENGE) "重新加载" else "重新登录",
            icon = RavenIcons.Outlined.Refresh,
            enabled = phase.canRestart,
            onClick = onRestart,
            modifier = Modifier.testTag("site_auth_restart_button"),
        )
        SettingsSecondaryButton(
            text = "用浏览器打开",
            icon = RavenIcons.Outlined.OpenInBrowser,
            onClick = onOpenExternalBrowser,
            modifier = Modifier.testTag("site_auth_external_browser_button"),
        )
        if (verificationMode == VerificationMode.CHALLENGE) {
            SettingsSecondaryButton(
                text = "手动导入凭证",
                icon = RavenIcons.Outlined.Cookie,
                enabled = phase != SiteAuthPhase.VERIFYING,
                onClick = onOpenManualImport,
                modifier = Modifier.testTag("site_auth_manual_import_button"),
            )
        }
    }
}

@Composable
internal fun AuthStatus(
    colors: RavenExtendedColors,
    siteDisplayName: String,
    verificationMode: VerificationMode,
    phase: SiteAuthPhase,
    statusMessage: String,
    statusIsError: Boolean,
    browserAvailable: Boolean,
    onPrimaryAction: () -> Unit,
    onRestart: () -> Unit,
    onOpenExternalBrowser: () -> Unit,
    onOpenManualImport: () -> Unit = {},
    availableChallengeHosts: List<String> = emptyList(),
    selectedChallengeHost: String? = null,
    webViewVersionInfo: WebViewVersionInfo? = null,
    onSelectChallengeHost: (String) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (verificationMode == VerificationMode.CHALLENGE) {
                "请在下方页面手动完成 $siteDisplayName 的安全验证，通过后点击「保存验证状态」。若内置页无法通过，可点「用浏览器打开」完成后再「手动导入凭证」（仅保存非身份 cf_clearance）。"
            } else {
                "请在下方完成验证并登录。若使用外部浏览器，返回账号页选择「从浏览器导入 Cookie」。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
        if (verificationMode == VerificationMode.CHALLENGE && webViewVersionInfo != null) {
            Text(
                text = if (webViewVersionInfo.isOutdated) {
                    "当前系统 WebView 内核过低（Chrome ${webViewVersionInfo.version}），容易导致验证失败，建议先更新 Android System WebView。"
                } else {
                    "系统 WebView 内核：Chrome ${webViewVersionInfo.version}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (webViewVersionInfo.isOutdated) colors.warning else colors.inkTertiary,
                modifier = Modifier.testTag("site_auth_webview_version"),
            )
        }
        Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = if (statusIsError || phase == SiteAuthPhase.TARGET_FAILED) colors.error else colors.inkPrimary,
            modifier = Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("site_auth_status_text"),
        )
        if (verificationMode == VerificationMode.CHALLENGE && availableChallengeHosts.size > 1) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                availableChallengeHosts.forEach { host ->
                    RavenFilterChip(
                        label = host,
                        selected = host == selectedChallengeHost,
                        enabled = phase != SiteAuthPhase.VERIFYING,
                        onClick = { onSelectChallengeHost(host) },
                        modifier = Modifier.testTag("site_auth_mirror_chip_$host"),
                    )
                }
            }
        }

        AuthActions(
            verificationMode,
            phase,
            browserAvailable,
            onPrimaryAction,
            onRestart,
            onOpenExternalBrowser,
            onOpenManualImport,
        )
    }
}
