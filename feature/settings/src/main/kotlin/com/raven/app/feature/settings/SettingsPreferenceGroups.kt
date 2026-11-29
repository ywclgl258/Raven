package com.raven.app.feature.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ChromeReaderMode
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Cached
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

@Composable
internal fun SettingsAppearanceGroup(
    title: String,
    uiState: SettingsUiState,
    onToggleReduceTransparency: (Boolean) -> Unit,
    onToggleUiSoundEffects: (Boolean) -> Unit,
    onToggleTranslateTags: (Boolean) -> Unit,
    onOpenTagDictionary: () -> Unit,
    onToggleAutoFullscreen: (Boolean) -> Unit,
    onToggleAutoplayVideo: (Boolean) -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleReaderTapZones: (Boolean) -> Unit,
    onToggleReaderShowStatusBar: (Boolean) -> Unit,
    onToggleReaderAutoSplit: (Boolean) -> Unit,
    onChangeReaderPrefetch: (Int) -> Unit,
    onChangeReaderMemoryBudget: (Int) -> Unit,
    onChangeImageLoadConcurrency: (Int) -> Unit,
) {
    var sliderPrefetch by remember(uiState.settings.readerPrefetchPages) {
        mutableIntStateOf(uiState.settings.readerPrefetchPages)
    }
    var sliderMemoryMb by remember(uiState.settings.readerMemoryBudgetMb) {
        mutableIntStateOf(uiState.settings.readerMemoryBudgetMb)
    }
    var sliderConcurrency by remember(uiState.settings.imageLoadConcurrency) {
        mutableIntStateOf(uiState.settings.imageLoadConcurrency)
    }

    RavenGroupedSection(
        title = title,
        footer = "减少透明效果会将 API 31+ 毛玻璃顶栏切换为高对比度暗色遮罩，适合高对比或低功耗需求。",
    ) {
        RavenGroupedSwitchRow(
            title = "减少透明效果",
            subtitle = "关闭顶栏与悬浮条模糊效果，使用实色深曜石遮罩",
            icon = Icons.Outlined.Contrast,
            checked = uiState.settings.reduceTransparency,
            onCheckedChange = onToggleReduceTransparency,
            modifier = Modifier.testTag("settings_reduce_transparency"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "交互短音效",
            subtitle = "点击按钮、切换标签与收藏时播放轻柔短音效（静音/震动模式自动关闭）",
            icon = Icons.AutoMirrored.Outlined.VolumeUp,
            checked = uiState.settings.uiSoundEffectsEnabled,
            onCheckedChange = onToggleUiSoundEffects,
            modifier = Modifier.testTag("settings_ui_sound_effects"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "中文标签词典翻译",
            subtitle = "结合内置、EhTagTranslation 社区与自定义译名中文化显示标签与搜索联想",
            icon = Icons.Outlined.Translate,
            checked = uiState.settings.translateTags,
            onCheckedChange = onToggleTranslateTags,
            modifier = Modifier.testTag("settings_translate_tags"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        val dictStats = uiState.tagDictionaryStats
        val totalDictCount = dictStats.builtInCount + dictStats.communityCount + dictStats.customCount
        RavenGroupedRow(
            title = "标签中文词典",
            subtitle = "内置 ${dictStats.builtInCount} · 社区 ${dictStats.communityCount} · 自定义 ${dictStats.customCount}\n同步 40,000+ 社区中文词库并管理自定义标签译名",
            value = "$totalDictCount 条",
            icon = Icons.Outlined.AutoStories,
            showChevron = true,
            onClick = onOpenTagDictionary,
            modifier = Modifier.testTag("settings_tag_dictionary_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "视频自动全屏",
            subtitle = "仅手动点击全屏或横屏时进入全屏（自动播放绝不自动全屏）",
            icon = Icons.Outlined.Fullscreen,
            checked = uiState.settings.autoFullscreen,
            onCheckedChange = onToggleAutoFullscreen,
            modifier = Modifier.testTag("settings_auto_fullscreen"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "自动播放详情页视频",
            subtitle = "进入播放器详情时自动开始播放（保持小窗内嵌不自动全屏）",
            icon = Icons.Outlined.PlayCircle,
            checked = uiState.settings.autoplayVideo,
            onCheckedChange = onToggleAutoplayVideo,
            modifier = Modifier.testTag("settings_autoplay_video"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "后台音频继续播放",
            subtitle = "切出播放器或锁屏时保持音频轨道在后台继续播放",
            icon = Icons.Outlined.Headphones,
            checked = uiState.settings.backgroundAudioPlayback,
            onCheckedChange = onToggleBackgroundAudio,
            modifier = Modifier.testTag("settings_background_audio"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "阅读器三段点击翻页",
            subtitle = "左右边缘点击翻页，中间点击显隐阅读 HUD 工具栏",
            icon = Icons.Outlined.TouchApp,
            checked = uiState.settings.readerTapZonesEnabled,
            onCheckedChange = onToggleReaderTapZones,
            modifier = Modifier.testTag("settings_reader_tap_zones"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "阅读器底部状态栏进度",
            subtitle = "沉浸隐藏 HUD 时保留精简页码与时间指示",
            icon = Icons.AutoMirrored.Outlined.ChromeReaderMode,
            checked = uiState.settings.readerShowStatusBar,
            onCheckedChange = onToggleReaderShowStatusBar,
            modifier = Modifier.testTag("settings_reader_status_bar"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "双页宽图自动分割",
            subtitle = "纵屏阅读日漫跨页图时按阅读方向自动拆分为两页",
            icon = Icons.Outlined.AutoStories,
            checked = uiState.settings.readerAutoSplitWidePages,
            onCheckedChange = onToggleReaderAutoSplit,
            modifier = Modifier.testTag("settings_reader_auto_split"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "阅读预加载页数",
            subtitle = "提前缓冲后续页面以减少翻页白屏等待",
            icon = Icons.Outlined.CloudDownload,
            value = sliderPrefetch.toFloat(),
            valueRange = 1f..6f,
            steps = 4,
            valueLabel = "$sliderPrefetch 页",
            onValueChange = { sliderPrefetch = it.roundToInt().coerceIn(1, 6) },
            onValueChangeFinished = { onChangeReaderPrefetch(sliderPrefetch) },
            modifier = Modifier.testTag("settings_reader_prefetch_slider"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "阅读内存解码上限",
            subtitle = "超出当前锚点范围与上限的图片缓存将自动回收",
            icon = Icons.Outlined.Memory,
            value = sliderMemoryMb.toFloat(),
            valueRange = 16f..96f,
            steps = 4,
            valueLabel = "$sliderMemoryMb MiB",
            onValueChange = { sliderMemoryMb = it.roundToInt().coerceIn(16, 96) },
            onValueChangeFinished = { onChangeReaderMemoryBudget(sliderMemoryMb) },
            modifier = Modifier.testTag("settings_reader_memory_slider"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "图集并发加载与下载线程",
            subtitle = "建议 2–3 线程，自动按站点限流策略与浏览器节拍错峰请求",
            icon = Icons.Outlined.CloudDownload,
            value = sliderConcurrency.toFloat(),
            valueRange = 2f..3f,
            steps = 0,
            valueLabel = "$sliderConcurrency 线程",
            onValueChange = { sliderConcurrency = it.roundToInt().coerceIn(2, 3) },
            onValueChangeFinished = { onChangeImageLoadConcurrency(sliderConcurrency) },
            modifier = Modifier.testTag("settings_image_concurrency_slider"),
        )
    }
}

@Composable
internal fun SettingsPlaybackGroup(
    title: String,
    uiState: SettingsUiState,
    onOpenQualityPicker: () -> Unit,
    onChangeDefaultSpeed: (Float) -> Unit,
    onToggleStreamCache: (Boolean) -> Unit,
    onToggleSeekCache: (Boolean) -> Unit,
    onClearReadingCache: () -> Unit,
    onClearStreamingAndSeekCaches: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearAllCaches: () -> Unit,
) {
    var sliderSpeed by remember(uiState.settings.defaultPlaybackSpeed) {
        mutableFloatStateOf(uiState.settings.defaultPlaybackSpeed)
    }

    val cacheSummaryText = when {
        uiState.readingCache.isClearing -> "正在清理…"
        uiState.readingCache.isRefreshing -> "统计中…"
        uiState.readingCache.totalPages == 0 -> "0 页 · 0 B"
        else -> "${uiState.readingCache.totalPages} 页 · ${RavenFormatters.formatByteSize(uiState.readingCache.totalBytes)}"
    }

    RavenGroupedSection(
        title = title,
        footer = "流式缓存使用 512 MiB LRU 空间；Seek 会话缓存（64 MiB MP4 + 32 MiB HLS）用于加速拖动回看。",
    ) {
        RavenGroupedRow(
            title = "默认清晰度",
            subtitle = "新播放视频及下载时优先匹配的分辨率",
            value = SettingsFormatters.qualityLabel(uiState.settings.preferredQuality),
            icon = Icons.Outlined.HighQuality,
            showChevron = true,
            onClick = onOpenQualityPicker,
            modifier = Modifier.testTag("settings_preferred_quality"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "全局默认倍速",
            subtitle = "范围 0.25× – 3.00×，各站点可在播放器内单独覆盖",
            icon = Icons.Outlined.Speed,
            value = sliderSpeed,
            valueRange = 0.25f..3.0f,
            steps = 10,
            valueLabel = SettingsFormatters.formatSpeed(sliderSpeed),
            onValueChange = { sliderSpeed = SettingsFormatters.snapPlaybackSpeed(it) },
            onValueChangeFinished = { onChangeDefaultSpeed(sliderSpeed) },
            modifier = Modifier.testTag("settings_default_speed"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "512 MiB 流式缓存",
            subtitle = "播放时缓存媒体分段，减少重复拉流耗流",
            icon = Icons.Outlined.Cached,
            checked = uiState.settings.streamCacheEnabled,
            onCheckedChange = onToggleStreamCache,
            modifier = Modifier.testTag("settings_stream_cache"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "Seek 会话缓存",
            subtitle = "保留当前播放会话的进度回看缓冲",
            icon = Icons.Outlined.Memory,
            checked = uiState.settings.seekCacheEnabled,
            onCheckedChange = onToggleSeekCache,
            modifier = Modifier.testTag("settings_seek_cache"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "阅读缓存占用",
            subtitle = "临时浏览图页缓存（不影响已永久下载的漫画与写真）",
            value = cacheSummaryText,
            icon = Icons.Outlined.CleaningServices,
            enabled = !uiState.readingCache.isClearing,
            onClick = if (uiState.readingCache.totalPages > 0 || uiState.readingCache.totalBytes > 0L) {
                onClearReadingCache
            } else {
                null
            },
            trailingContent = {
                if (uiState.readingCache.totalPages > 0 || uiState.readingCache.totalBytes > 0L) {
                    RavenTextButton(
                        text = "清理",
                        onClick = onClearReadingCache,
                        modifier = Modifier.testTag("settings_clear_reading_cache"),
                        enabled = !uiState.readingCache.isClearing,
                        size = RavenButtonSize.Small,
                    )
                }
            },
            modifier = Modifier.testTag("settings_reading_cache_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "流媒体与 Seek 缓存",
            subtitle = "视频分段 + 快进回看缓存，可随时安全释放",
            value = RavenFormatters.formatByteSize(uiState.mediaCache.streamBytes + uiState.mediaCache.seekBytes),
            icon = Icons.Outlined.Cached,
            enabled = !uiState.mediaCache.isClearing,
            trailingContent = {
                if (uiState.mediaCache.streamBytes + uiState.mediaCache.seekBytes > 0L) {
                    RavenTextButton(
                        text = "清理",
                        onClick = onClearStreamingAndSeekCaches,
                        modifier = Modifier.testTag("settings_clear_media_cache"),
                        enabled = !uiState.mediaCache.isClearing,
                        size = RavenButtonSize.Small,
                    )
                }
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "封面与缩略图缓存",
            subtitle = "Coil 站点分区磁盘图片缓存（最高 64 MiB）",
            value = RavenFormatters.formatByteSize(uiState.mediaCache.imageBytes),
            icon = Icons.Outlined.CleaningServices,
            enabled = !uiState.mediaCache.isClearing,
            trailingContent = {
                if (uiState.mediaCache.imageBytes > 0L) {
                    RavenTextButton(
                        text = "清理",
                        onClick = onClearImageCache,
                        modifier = Modifier.testTag("settings_clear_image_cache"),
                        enabled = !uiState.mediaCache.isClearing,
                        size = RavenButtonSize.Small,
                    )
                }
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "统一缓存仪表盘",
            subtitle = "全部临时缓存合计（绝不删除离线下载或收藏数据）",
            value = RavenFormatters.formatByteSize(uiState.totalCacheBytes),
            icon = Icons.Outlined.DeleteSweep,
            enabled = !uiState.readingCache.isClearing && !uiState.mediaCache.isClearing,
            trailingContent = {
                if (uiState.totalCacheBytes > 0L) {
                    RavenTextButton(
                        text = "一键全部清理",
                        onClick = onClearAllCaches,
                        modifier = Modifier.testTag("settings_clear_all_caches"),
                        enabled = !uiState.readingCache.isClearing && !uiState.mediaCache.isClearing,
                        size = RavenButtonSize.Small,
                    )
                }
            },
        )
    }
}

@Composable
internal fun SettingsAboutGroup(
    title: String,
    uiState: SettingsUiState,
    onToggleAutoUpdateCheck: (Boolean) -> Unit,
    onManualCheckUpdate: () -> Unit,
    onResetFeatureTutorials: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val versionReadout = buildString {
        append("v${uiState.appInfo.versionName}")
        append(" (${uiState.appInfo.versionCode})")
        if (uiState.appInfo.isDebug && !uiState.appInfo.versionName.contains("debug", ignoreCase = true)) {
            append(" · Debug")
        }
    }

    RavenGroupedSection(
        title = title,
        footer = "更新检查仅向 GitHub Releases 发起无凭据请求，安装前自动校验包名、版本号与签名证书链。",
    ) {
        RavenGroupedRow(
            title = "当前版本",
            subtitle = uiState.appInfo.packageName,
            subtitleMaxLines = 1,
            value = versionReadout,
            icon = Icons.Outlined.Info,
            modifier = Modifier.testTag("settings_version_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "自动检查更新",
            subtitle = "启动时检查 GitHub Release；距上次不足 12 小时则跳过，避免重复请求",
            icon = Icons.Outlined.CloudDownload,
            checked = uiState.settings.autoUpdateCheck,
            onCheckedChange = onToggleAutoUpdateCheck,
            modifier = Modifier.testTag("settings_auto_update_switch"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "检查 GitHub Release 更新",
            subtitle = when (val state = uiState.updateState) {
                UpdateUiState.Checking -> "正在连接 GitHub Releases 检查最新版本…"
                is UpdateUiState.UpToDate -> "当前已是最新正式版本 (${state.latestTag})"
                is UpdateUiState.DebugSkipped -> state.message
                is UpdateUiState.Available -> "发现新版本 ${state.release.tagName}，点击查看详情"
                is UpdateUiState.Error -> state.message
                UpdateUiState.Idle -> "手动获取最新正式发布并校验签名"
            },
            value = if (uiState.updateState is UpdateUiState.Checking) "检查中" else null,
            icon = Icons.Outlined.SystemUpdate,
            iconTint = if (uiState.updateState is UpdateUiState.Available) colors.crimson else colors.inkPrimary,
            showChevron = true,
            enabled = uiState.updateState !is UpdateUiState.Checking,
            onClick = onManualCheckUpdate,
            modifier = Modifier.testTag("settings_check_update_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "重置功能新手引导",
            subtitle = "重新显示首页、详情、阅读器与鸦巢的初次使用说明",
            icon = Icons.Outlined.AutoStories,
            showChevron = true,
            onClick = onResetFeatureTutorials,
            modifier = Modifier.testTag("settings_reset_tutorials_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "开源许可与免责说明",
            subtitle = "第三方开源组件清单及使用合规声明",
            icon = Icons.Outlined.Description,
            showChevron = true,
            onClick = onOpenLicenses,
            modifier = Modifier.testTag("settings_licenses_row"),
        )
    }
}
