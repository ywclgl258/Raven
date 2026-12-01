package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import kotlin.math.roundToInt

@Composable
internal fun ReaderNavigationRows(
    uiState: SettingsUiState,
    onToggleReaderTapZones: (Boolean) -> Unit,
    onToggleReaderShowStatusBar: (Boolean) -> Unit,
    onToggleReaderAutoSplit: (Boolean) -> Unit,
) {
    RavenGroupedSwitchRow(
        title = "阅读器三段点击翻页",
        subtitle = "左右边缘点击翻页，中间点击显隐阅读 HUD 工具栏",
        icon = RavenIcons.Outlined.TouchApp,
        checked = uiState.settings.readerTapZonesEnabled,
        onCheckedChange = onToggleReaderTapZones,
        modifier = Modifier.testTag("settings_reader_tap_zones"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "阅读器底部状态栏进度",
        subtitle = "沉浸隐藏 HUD 时保留精简页码与时间指示",
        icon = RavenIcons.AutoMirrored.ChromeReaderMode,
        checked = uiState.settings.readerShowStatusBar,
        onCheckedChange = onToggleReaderShowStatusBar,
        modifier = Modifier.testTag("settings_reader_status_bar"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "双页宽图自动分割",
        subtitle = "纵屏阅读日漫跨页图时按阅读方向自动拆分为两页",
        icon = RavenIcons.Outlined.AutoStories,
        checked = uiState.settings.readerAutoSplitWidePages,
        onCheckedChange = onToggleReaderAutoSplit,
        modifier = Modifier.testTag("settings_reader_auto_split"),
    )
    RavenGroupedDivider(insetWithIcon = true)
}

/** 组 3：漫画与写真阅读 —— 阅读器行为独立成组，不再与外观混排。 */
@Composable
internal fun SettingsReadingGroup(
    title: String,
    uiState: SettingsUiState,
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
        footer = "阅读内存解码上限按设备分档约束单页位图尺寸，超出当前锚点范围与上限的缓存自动回收。",
    ) {
        ReaderNavigationRows(uiState, onToggleReaderTapZones, onToggleReaderShowStatusBar, onToggleReaderAutoSplit)
        RavenGroupedSliderRow(
            title = "阅读预加载页数",
            subtitle = "提前缓冲后续页面以减少翻页白屏等待",
            icon = RavenIcons.Outlined.CloudDownload,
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
            icon = RavenIcons.Outlined.Memory,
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
            icon = RavenIcons.Outlined.CloudDownload,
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
