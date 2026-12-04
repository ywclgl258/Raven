@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun SettingsLockTimeout(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
) {
    val pinTimeoutMotionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = uiState.hasAppPin,
        enter = if (pinTimeoutMotionReduced) {
            EnterTransition.None
        } else {
            expandVertically(
                tween(RavenMotion.TAB_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            ) + fadeIn(
                tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            )
        },
        exit = if (pinTimeoutMotionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(
                tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            ) + fadeOut(
                tween(RavenMotion.MICRO_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            )
        },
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
                            onClick = { actions.onSelectAppLockTimeout(sec) },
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
    RavenGroupedSwitchRow(
        title = "应用启动 PIN 锁",
        subtitle = if (uiState.hasAppPin) "已配置 4–8 位数字解锁码（关闭前需校验主 PIN 或生物识别）" else "需先点击下方设置解锁 PIN",
        icon = RavenIcons.Outlined.Lock,
        checked = uiState.hasAppPin && (uiState.settings.appLockEnabled || !uiState.settings.appLockExplicitlyDisabled),
        onCheckedChange = { enabled ->
            if (!enabled && uiState.hasAppPin) {
                onOpenSheet(SettingsSheetKind.VERIFY_DISABLE_LOCK)
            } else {
                actions.onToggleAppLock(enabled)
            }
        },
        modifier = Modifier.testTag("settings_app_lock_switch"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = if (uiState.hasAppPin) "修改或清除解锁 PIN" else "设置应用锁 PIN",
        subtitle = if (uiState.hasAppPin) "修改或清除前均需校验当前主 PIN 或生物识别" else "设置 4 至 8 位数字密码保护本地资料库与浏览记录",
        value = if (uiState.hasAppPin) "已配置" else "未设置",
        icon = RavenIcons.Outlined.Security,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.PIN_SETUP) },
        modifier = Modifier.testTag("settings_pin_setup_row"),
    )
    if (uiState.hasAppPin && !uiState.isDecoySession) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "访客 / 伪装 PIN（Decoy Vault）",
            subtitle = "锁屏输入访客 PIN 后自动进入安全封面模糊 + 隐藏私密空间的访客视图（不纳入备份）",
            value = if (uiState.hasDecoyPin) "已配置" else "未设置",
            icon = RavenIcons.Outlined.Shield,
            showChevron = true,
            onClick = { onOpenSheet(SettingsSheetKind.DECOY_PIN_SETUP) },
            modifier = Modifier.testTag("settings_decoy_pin_row"),
        )
    }
}

internal fun LazyListScope.privacyGroup(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    visibleGroups: Set<SettingsGroup>,
) {
    settingsGroup(SettingsGroup.PRIVACY, visibleGroups) {
        RavenGroupedSection(
            title = SettingsGroup.PRIVACY.label,
            footer = "无痕模式会停止写入新的搜索、观影与阅读历史；PIN 锁与访客 PIN 均使用加盐 PBKDF2 + AndroidKeyStore 加密校验，绝不纳入导出备份。",
        ) {
            RavenGroupedSwitchRow(
                title = "无痕模式",
                subtitle = "暂停写入新历史记录与搜索联想痕迹",
                icon = RavenIcons.Outlined.VisibilityOff,
                checked = uiState.settings.incognitoMode,
                onCheckedChange = actions.onToggleIncognitoMode,
                modifier = Modifier.testTag("settings_incognito_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            val incognitoCount = uiState.settings.incognitoSiteIds.size
            RavenGroupedRow(
                title = "按站点自动无痕",
                subtitle = "为指定敏感站点独立启用无痕浏览，不记录历史与首页续看",
                value = if (incognitoCount > 0) "已选 $incognitoCount 站" else "未设置",
                icon = RavenIcons.Outlined.Public,
                showChevron = true,
                onClick = { onOpenSheet(SettingsSheetKind.SITE_INCOGNITO) },
                modifier = Modifier.testTag("settings_site_incognito_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "一键封面模糊（安全视图）",
                subtitle = if (uiState.isDecoySession) {
                    "当前处于访客安全视图，已强制启用封面模糊保护"
                } else {
                    "公共场合瞬时对全应用封面启用高斯模糊或深曜石遮罩（Boss Key）"
                },
                icon = RavenIcons.Outlined.BlurOn,
                checked = uiState.safeCoverMode,
                enabled = !uiState.isDecoySession,
                onCheckedChange = actions.onToggleSafeCoverMode,
                modifier = Modifier.testTag("settings_safe_cover_mode_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "全局防截屏保护 (FLAG_SECURE)",
                subtitle = "禁止系统截屏、录屏及多任务最近列表缩略图预览",
                icon = RavenIcons.Outlined.PrivacyTip,
                checked = uiState.settings.privacyScreenSecure,
                onCheckedChange = actions.onTogglePrivacyScreenSecure,
                modifier = Modifier.testTag("settings_screen_secure_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            SettingsAppLockRows(uiState, actions, onOpenSheet)
            if (!uiState.isDecoySession) SettingsLockTimeout(uiState, actions)
            actions.privacyExtras()
        }
    }
}
