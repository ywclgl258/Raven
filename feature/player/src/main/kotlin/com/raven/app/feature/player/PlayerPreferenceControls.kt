package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.PlayerGestureLimits
import kotlin.math.roundToInt

@Composable
internal fun PlayerVolumePreference(uiState: PlayerUiState, onUpdateVolumeBoostPercent: (Int) -> Unit) {
    RavenGroupedSection(
        title = "音频增强",
        footer = "通过系统 LoudnessEnhancer 实时放大音量，适用于底噪低或混音偏小的视频。",
    ) {
        RavenGroupedSliderRow(
            title = "音量放大增益",
            value = uiState.volumeBoostPercent.toFloat(),
            onValueChange = { raw ->
                val snapped = ((raw / 10f).roundToInt() * 10).coerceIn(100, 200)
                onUpdateVolumeBoostPercent(snapped)
            },
            valueLabel = "${uiState.volumeBoostPercent}%",
            icon = RavenIcons.AutoMirrored.VolumeUp,
            valueRange = 100f..200f,
            steps = 9,
        )
    }
}

@Composable
internal fun PlayerSpeedPreferences(
    onUpdateDefaultSpeed: (Float) -> Unit,
    onUpdateLongPressSpeed: (Float) -> Unit,
    prefs: PlaybackPreferences,
) {
    RavenGroupedSliderRow(
        title = "默认倍速",
        value = prefs.defaultSpeed,
        onValueChange = onUpdateDefaultSpeed,
        valueLabel = formatSpeedLabel(prefs.defaultSpeed),
        icon = RavenIcons.Outlined.Speed,
        valueRange = 0.25f..3.0f,
        steps = 10,
    )
    RavenGroupedDivider(insetWithIcon = true)

    RavenGroupedSliderRow(
        title = "长按临时倍速",
        value = prefs.longPressSpeed,
        onValueChange = onUpdateLongPressSpeed,
        valueLabel = formatSpeedLabel(prefs.longPressSpeed),
        icon = RavenIcons.Outlined.FastForward,
        valueRange = 1.5f..4.0f,
        steps = 4,
    )
    RavenGroupedDivider(insetWithIcon = true)
}

@Composable
internal fun PlayerDiagnosticsPreference(
    uiState: PlayerUiState,
    onUpdateDiagnosticsHud: (Boolean) -> Unit,
) {
    RavenGroupedSection(
        title = "播放诊断",
        footer = "悬浮显示分辨率、帧率、编码 MIME、丢帧、带宽估计与缓冲时长；仅在播放器内显示，默认关闭。",
    ) {
        RavenGroupedSwitchRow(
            title = "解码统计 HUD",
            checked = uiState.local.showDiagnosticsHud,
            onCheckedChange = onUpdateDiagnosticsHud,
            icon = RavenIcons.Outlined.BarChart,
        )
    }
}

@Composable
internal fun PlayerSitePreferences(
    uiState: PlayerUiState,
    onUpdateDefaultSpeed: (Float) -> Unit,
    onUpdateLongPressSpeed: (Float) -> Unit,
    onUpdateSeekStepSeconds: (Int) -> Unit,
    onUpdateGestureSensitivitySeconds: (Int) -> Unit,
    onUpdateAutoFullscreen: (Boolean) -> Unit,
    onUpdateAutoDownload: (Boolean) -> Unit,
    onResetSitePreferences: () -> Unit,
    prefs: PlaybackPreferences,
) {
    RavenGroupedSection(
        title = "站点播放偏好" + uiState.local.siteDisplayName.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
        footer = "倍速与手势参数按站点独立保存；当前会话手动调整的倍速优先于站点默认倍速。",
    ) {
        PlayerSpeedPreferences(onUpdateDefaultSpeed, onUpdateLongPressSpeed, prefs)

        RavenGroupedSliderRow(
            title = "双击快进 / 快退步长",
            value = prefs.seekStepSeconds.toFloat(),
            onValueChange = { raw ->
                val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(5, 60)
                onUpdateSeekStepSeconds(snapped)
            },
            valueLabel = "${prefs.seekStepSeconds} 秒",
            icon = RavenIcons.Outlined.TouchApp,
            valueRange = 5f..60f,
            steps = 10,
        )
        RavenGroupedDivider(insetWithIcon = true)

        RavenGroupedSliderRow(
            title = "横滑拖动灵敏度",
            subtitle = "划过全屏宽度对应的进度跨度",
            value = prefs.gestureSensitivitySeconds.toFloat(),
            onValueChange = { raw ->
                val snapped = ((raw / 30f).roundToInt() * 30).coerceIn(PlayerGestureLimits.MIN, PlayerGestureLimits.MAX)
                onUpdateGestureSensitivitySeconds(snapped)
            },
            valueLabel = "${prefs.gestureSensitivitySeconds} 秒",
            icon = RavenIcons.Outlined.Swipe,
            valueRange = PlayerGestureLimits.MIN.toFloat()..PlayerGestureLimits.MAX.toFloat(),
            steps = 8,
        )
        RavenGroupedDivider(insetWithIcon = true)

        RavenGroupedSwitchRow(
            title = "自动匹配视频方向全屏",
            subtitle = "手动点击播放时按视频方向自动进入全屏（自动播放不自动全屏）",
            checked = prefs.autoFullscreen,
            onCheckedChange = onUpdateAutoFullscreen,
            icon = RavenIcons.Outlined.Fullscreen,
        )
        RavenGroupedDivider(insetWithIcon = true)

        RavenGroupedSwitchRow(
            title = "追更自动下载",
            subtitle = "新追更的连载默认自动缓存未读章节；单个作品的追更开关优先于此处",
            checked = prefs.autoDownload,
            onCheckedChange = onUpdateAutoDownload,
            icon = RavenIcons.Outlined.Download,
        )
        RavenGroupedDivider(insetWithIcon = true)

        RavenGroupedRow(
            title = "恢复该站点默认播放设置",
            icon = RavenIcons.Outlined.RestartAlt,
            destructive = true,
            onClick = onResetSitePreferences,
        )
    }
}
