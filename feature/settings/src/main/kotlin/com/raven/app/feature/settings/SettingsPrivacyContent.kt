@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun SettingsLockTimeout(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
) {
    val pinTimeoutMotionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = uiState.hasAppPin,
        enter = RavenMotion.sectionExpandEnter(pinTimeoutMotionReduced),
        exit = RavenMotion.sectionExpandExit(pinTimeoutMotionReduced),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            RavenGroupedDivider(insetWithIcon = true)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "后台自动锁定超时",
                    style = MaterialTheme.typography.titleSmall,
                    color = LocalRavenColors.current.inkPrimary,
                )
                val timeoutChoices = listOf(0 to "立即", 30 to "30 秒", 60 to "1 分钟", 300 to "5 分钟")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    timeoutChoices.forEach { (sec, label) ->
                        RavenFilterChip(
                            label = label,
                            selected = uiState.settings.appLockTimeoutSeconds == sec,
                            onClick = { actions.security.onSelectAppLockTimeout(sec) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsAppLockRows(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    if (uiState.hasAppPin) {
        RavenGroupedSwitchRow(
            title = stringResource(R.string.settings_pin_lock),
            subtitle = stringResource(R.string.settings_pin_disable_hint),
            icon = RavenIcons.Outlined.Lock,
            checked = uiState.settings.appLockEnabled || !uiState.settings.appLockExplicitlyDisabled,
            onCheckedChange = { enabled ->
                if (enabled) actions.security.onToggleAppLock(true)
                else onOpenSheet(SettingsSheetKind.VERIFY_DISABLE_LOCK)
            },
            modifier = Modifier.testTag("settings_app_lock_switch"),
        )
        RavenGroupedDivider(insetWithIcon = true)
    }
    RavenGroupedRow(
        title = if (uiState.hasAppPin) "修改或清除解锁 PIN" else "设置应用锁 PIN",
        subtitle = stringResource(if (uiState.hasAppPin) R.string.settings_pin_change_hint else R.string.settings_pin_setup_hint),
        value = if (uiState.hasAppPin) "已配置" else "未设置",
        icon = RavenIcons.Outlined.Security,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.PIN_SETUP) },
        modifier = Modifier.testTag("settings_pin_setup_row"),
    )
    if (uiState.hasAppPin && !uiState.isDecoySession) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = stringResource(R.string.settings_guest_pin),
            subtitle = stringResource(R.string.settings_guest_pin_hint),
            value = if (uiState.hasDecoyPin) "已配置" else "未设置",
            icon = RavenIcons.Outlined.Shield,
            showChevron = true,
            onClick = { onOpenSheet(SettingsSheetKind.DECOY_PIN_SETUP) },
            modifier = Modifier.testTag("settings_decoy_pin_row"),
        )
    }
}

@Composable
internal fun SettingsListContent.BrowsingPrivacyRows() {
    RavenGroupedSwitchRow(
        title = "无痕模式",
        subtitle = stringResource(R.string.settings_incognito_hint),
        icon = RavenIcons.Outlined.VisibilityOff,
        checked = uiState.settings.incognitoMode,
        onCheckedChange = actions.privacy.onToggleIncognitoMode,
        modifier = Modifier.testTag("settings_incognito_switch"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    val incognitoCount = uiState.settings.incognitoSiteIds.size
    RavenGroupedRow(
        title = "按站点自动无痕",
        subtitle = stringResource(R.string.settings_site_incognito_hint),
        value = if (incognitoCount > 0) "已选 $incognitoCount 站" else "未设置",
        icon = RavenIcons.Outlined.Public,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.SITE_INCOGNITO) },
        modifier = Modifier.testTag("settings_site_incognito_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_cover_blur),
        subtitle = if (uiState.isDecoySession) {
            "当前处于访客安全视图，已强制启用封面模糊保护"
        } else {
            stringResource(R.string.settings_cover_blur_hint)
        },
        icon = RavenIcons.Outlined.BlurOn,
        checked = uiState.safeCoverMode,
        enabled = !uiState.isDecoySession,
        onCheckedChange = actions.privacy.onToggleSafeCoverMode,
        modifier = Modifier.testTag("settings_safe_cover_mode_switch"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_secure),
        subtitle = stringResource(R.string.settings_secure_hint),
        icon = RavenIcons.Outlined.PrivacyTip,
        checked = uiState.settings.privacyScreenSecure,
        onCheckedChange = actions.privacy.onTogglePrivacyScreenSecure,
        modifier = Modifier.testTag("settings_screen_secure_switch"),
    )
}
