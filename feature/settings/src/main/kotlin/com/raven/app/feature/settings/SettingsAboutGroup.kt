package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

@Composable
internal fun SettingsListContent.VersionRows() {
    val colors = LocalRavenColors.current
    val versionReadout = buildString {
        append("v${uiState.appInfo.versionName}")
        append(" (${uiState.appInfo.versionCode})")
        if (uiState.appInfo.isDebug && !uiState.appInfo.versionName.contains("debug", ignoreCase = true)) {
            append(" · Debug")
        }
    }

    RavenGroupedRow(
        title = "当前版本",
        subtitle = uiState.appInfo.packageName,
        subtitleMaxLines = 1,
        value = versionReadout,
        icon = RavenIcons.Outlined.Info,
        modifier = Modifier.testTag("settings_version_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "自动检查更新",
        subtitle = stringResource(R.string.settings_update_hint),
        icon = RavenIcons.Outlined.CloudDownload,
        checked = uiState.settings.autoUpdateCheck,
        onCheckedChange = actions.update.onToggleAutoUpdateCheck,
        modifier = Modifier.testTag("settings_auto_update_switch"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "检查应用版本更新",
        subtitle = when (val state = uiState.updateState) {
            UpdateUiState.Checking -> "正在连接发布通道检查最新版本…"
            is UpdateUiState.UpToDate -> "当前已是最新正式版本 (${state.latestTag})"
            is UpdateUiState.DebugSkipped -> state.message
            is UpdateUiState.Available -> "发现新版本 ${state.release.tagName}，点击查看详情"
            is UpdateUiState.Error -> state.message
            UpdateUiState.Idle -> "手动获取最新正式发布并校验签名"
        },
        value = if (uiState.updateState is UpdateUiState.Checking) "检查中" else null,
        icon = RavenIcons.Outlined.SystemUpdate,
        iconTint = if (uiState.updateState is UpdateUiState.Available) colors.crimson else colors.inkPrimary,
        showChevron = true,
        enabled = uiState.updateState !is UpdateUiState.Checking,
        onClick = actions.update.onManualCheckUpdate,
        modifier = Modifier.testTag("settings_check_update_row"),
    )
}

@Composable
internal fun SettingsListContent.SupportRows() {
    RavenGroupedRow(
        title = "反馈问题",
        subtitle = "描述问题并上传诊断日志到官网后台",
        icon = RavenIcons.Outlined.BugReport,
        showChevron = true,
        onClick = navigator::openFeedback,
        modifier = Modifier.testTag("settings_feedback_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "开源许可与免责说明",
        subtitle = "第三方开源组件清单及使用合规声明",
        icon = RavenIcons.Outlined.Description,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.LICENSES) },
        modifier = Modifier.testTag("settings_licenses_row"),
    )
}

@Composable
internal fun SeriesAutoCacheSettings(count: Int, onChange: (Int) -> Unit) {
    var draft by remember(count) { mutableIntStateOf(count) }
    RavenGroupedSliderRow(
        title = "追更自动缓存数量",
        subtitle = "仅在非计费网络、电量充足且剩余空间大于 2 GiB 时缓存",
        icon = RavenIcons.Outlined.CloudDownload,
        value = draft.toFloat(),
        valueRange = 1f..5f,
        steps = 3,
        valueLabel = "$draft 话",
        onValueChange = { draft = it.roundToInt() },
        onValueChangeFinished = { onChange(draft) },
    )
}
