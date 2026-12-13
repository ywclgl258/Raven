package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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

@Composable
internal fun SettingsListContent.PlaybackBehaviorRows() {
    RavenGroupedSwitchRow(
        title = "自动播放详情页视频",
        subtitle = stringResource(R.string.settings_autoplay_hint),
        icon = RavenIcons.Outlined.PlayCircle,
        checked = uiState.settings.autoplayVideo,
        onCheckedChange = actions.playback.onToggleAutoplayVideo,
        modifier = Modifier.testTag("settings_autoplay_video"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_fullscreen),
        subtitle = stringResource(R.string.settings_fullscreen_hint),
        icon = RavenIcons.Outlined.Fullscreen,
        checked = uiState.settings.autoFullscreen,
        onCheckedChange = actions.playback.onToggleAutoFullscreen,
        modifier = Modifier.testTag("settings_auto_fullscreen"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "后台音频继续播放",
        subtitle = stringResource(R.string.settings_background_hint),
        icon = RavenIcons.Outlined.Headphones,
        checked = uiState.settings.backgroundAudioPlayback,
        onCheckedChange = actions.playback.onToggleBackgroundAudio,
        modifier = Modifier.testTag("settings_background_audio"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_pip),
        subtitle = stringResource(R.string.settings_pip_hint),
        icon = RavenIcons.Outlined.PictureInPictureAlt,
        checked = uiState.settings.autoPipEnabled,
        onCheckedChange = actions.playback.onToggleAutoPip,
        modifier = Modifier.testTag("settings_auto_pip"),
    )
}

@Composable
internal fun SettingsListContent.PlaybackCacheRows() {
    RavenGroupedSwitchRow(
        title = "512 MiB 流式缓存",
        subtitle = stringResource(R.string.settings_stream_hint),
        icon = RavenIcons.Outlined.Cached,
        checked = uiState.settings.streamCacheEnabled,
        onCheckedChange = actions.cache.onToggleStreamCache,
        modifier = Modifier.testTag("settings_stream_cache"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_seek),
        subtitle = stringResource(R.string.settings_seek_hint),
        icon = RavenIcons.Outlined.Memory,
        checked = uiState.settings.seekCacheEnabled,
        onCheckedChange = actions.cache.onToggleSeekCache,
        modifier = Modifier.testTag("settings_seek_cache"),
    )
}

@Composable
internal fun SettingsListContent.PlaybackQualityRows() {
    var sliderSpeed by remember(uiState.settings.defaultPlaybackSpeed) {
        mutableFloatStateOf(uiState.settings.defaultPlaybackSpeed)
    }

    RavenGroupedRow(
        title = "默认清晰度",
        subtitle = "新播放视频及下载时优先匹配的分辨率",
        value = SettingsFormatters.qualityLabel(uiState.settings.preferredQuality),
        icon = RavenIcons.Outlined.HighQuality,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.QUALITY) },
        modifier = Modifier.testTag("settings_preferred_quality"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSliderRow(
        title = "全局默认倍速",
        subtitle = stringResource(R.string.settings_speed_hint),
        icon = RavenIcons.Outlined.Speed,
        value = sliderSpeed,
        valueRange = 0.25f..3.0f,
        steps = 10,
        valueLabel = SettingsFormatters.formatSpeed(sliderSpeed),
        onValueChange = { sliderSpeed = SettingsFormatters.snapPlaybackSpeed(it) },
        onValueChangeFinished = { actions.playback.onChangeDefaultSpeed(sliderSpeed) },
        modifier = Modifier.testTag("settings_default_speed"),
    )
}
