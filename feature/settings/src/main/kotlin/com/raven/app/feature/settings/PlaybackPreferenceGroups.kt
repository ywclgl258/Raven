package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun PlaybackBehaviorRows(
    uiState: SettingsUiState,
    onToggleAutoplayVideo: (Boolean) -> Unit,
    onToggleAutoFullscreen: (Boolean) -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onToggleStreamCache: (Boolean) -> Unit,
    onToggleSeekCache: (Boolean) -> Unit,
) {
    RavenGroupedSwitchRow(
        title = "自动播放详情页视频",
        subtitle = "进入播放器详情时自动开始播放（保持小窗内嵌不自动全屏）",
        icon = RavenIcons.Outlined.PlayCircle,
        checked = uiState.settings.autoplayVideo,
        onCheckedChange = onToggleAutoplayVideo,
        modifier = Modifier.testTag("settings_autoplay_video"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "手动播放自动匹配方向全屏",
        subtitle = "仅手动点击播放或横屏时生效，自动播放绝不自动全屏",
        icon = RavenIcons.Outlined.Fullscreen,
        checked = uiState.settings.autoFullscreen,
        onCheckedChange = onToggleAutoFullscreen,
        modifier = Modifier.testTag("settings_auto_fullscreen"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "后台音频继续播放",
        subtitle = "切出播放器或锁屏时保持音频轨道在后台继续播放",
        icon = RavenIcons.Outlined.Headphones,
        checked = uiState.settings.backgroundAudioPlayback,
        onCheckedChange = onToggleBackgroundAudio,
        modifier = Modifier.testTag("settings_background_audio"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "切出播放器自动画中画",
        subtitle = "播放中离开播放器时自动进入画中画（Android 12+）",
        icon = RavenIcons.Outlined.PictureInPictureAlt,
        checked = uiState.settings.autoPipEnabled,
        onCheckedChange = onToggleAutoPip,
        modifier = Modifier.testTag("settings_auto_pip"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "512 MiB 流式缓存",
        subtitle = "播放时缓存媒体分段，减少重复拉流耗流",
        icon = RavenIcons.Outlined.Cached,
        checked = uiState.settings.streamCacheEnabled,
        onCheckedChange = onToggleStreamCache,
        modifier = Modifier.testTag("settings_stream_cache"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "Seek 会话缓存",
        subtitle = "保留当前播放会话的进度回看缓冲",
        icon = RavenIcons.Outlined.Memory,
        checked = uiState.settings.seekCacheEnabled,
        onCheckedChange = onToggleSeekCache,
        modifier = Modifier.testTag("settings_seek_cache"),
    )
}

/** 组 2：视频播放 —— 聚合全部播放行为与流缓冲开关；缓存清理归入存储组。 */
@Composable
internal fun SettingsVideoPlaybackGroup(
    title: String,
    uiState: SettingsUiState,
    onOpenQualityPicker: () -> Unit,
    onChangeDefaultSpeed: (Float) -> Unit,
    onToggleAutoplayVideo: (Boolean) -> Unit,
    onToggleAutoFullscreen: (Boolean) -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onToggleStreamCache: (Boolean) -> Unit,
    onToggleSeekCache: (Boolean) -> Unit,
) {
    var sliderSpeed by remember(uiState.settings.defaultPlaybackSpeed) {
        mutableFloatStateOf(uiState.settings.defaultPlaybackSpeed)
    }

    RavenGroupedSection(
        title = title,
        footer = "流式缓存使用 512 MiB LRU 空间；Seek 会话缓存（64 MiB MP4 + 32 MiB HLS）用于加速拖动回看。",
    ) {
        RavenGroupedRow(
            title = "默认清晰度",
            subtitle = "新播放视频及下载时优先匹配的分辨率",
            value = SettingsFormatters.qualityLabel(uiState.settings.preferredQuality),
            icon = RavenIcons.Outlined.HighQuality,
            showChevron = true,
            onClick = onOpenQualityPicker,
            modifier = Modifier.testTag("settings_preferred_quality"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "全局默认倍速",
            subtitle = "范围 0.25× – 3.00×，各站点可在播放器内单独覆盖",
            icon = RavenIcons.Outlined.Speed,
            value = sliderSpeed,
            valueRange = 0.25f..3.0f,
            steps = 10,
            valueLabel = SettingsFormatters.formatSpeed(sliderSpeed),
            onValueChange = { sliderSpeed = SettingsFormatters.snapPlaybackSpeed(it) },
            onValueChangeFinished = { onChangeDefaultSpeed(sliderSpeed) },
            modifier = Modifier.testTag("settings_default_speed"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        PlaybackBehaviorRows(
            uiState,
            onToggleAutoplayVideo,
            onToggleAutoFullscreen,
            onToggleBackgroundAudio,
            onToggleAutoPip,
            onToggleStreamCache,
            onToggleSeekCache,
        )
    }
}
