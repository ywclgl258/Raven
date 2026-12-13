package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ImageUpscaleMode
import kotlin.math.roundToInt

@Composable
internal fun SettingsListContent.ReaderNavigationRows() {
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_tap_zones),
        subtitle = stringResource(R.string.settings_tap_hint),
        icon = RavenIcons.Outlined.TouchApp,
        checked = uiState.settings.readerTapZonesEnabled,
        onCheckedChange = actions.reader.onToggleReaderTapZones,
        modifier = Modifier.testTag("settings_reader_tap_zones"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_status_bar),
        subtitle = stringResource(R.string.settings_status_bar_hint),
        icon = RavenIcons.AutoMirrored.ChromeReaderMode,
        checked = uiState.settings.readerShowStatusBar,
        onCheckedChange = actions.reader.onToggleReaderShowStatusBar,
        modifier = Modifier.testTag("settings_reader_status_bar"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "双页宽图自动分割",
        subtitle = stringResource(R.string.settings_split_hint),
        icon = RavenIcons.Outlined.AutoStories,
        checked = uiState.settings.readerAutoSplitWidePages,
        onCheckedChange = actions.reader.onToggleReaderAutoSplit,
        modifier = Modifier.testTag("settings_reader_auto_split"),
    )
}

@Composable
internal fun SettingsListContent.ReaderLoadingRows() {
    var sliderPrefetch by remember(uiState.settings.readerPrefetchPages) {
        mutableIntStateOf(uiState.settings.readerPrefetchPages)
    }
    var sliderMemoryMb by remember(uiState.settings.readerMemoryBudgetMb) {
        mutableIntStateOf(uiState.settings.readerMemoryBudgetMb)
    }

    RavenGroupedSliderRow(
        title = "阅读预加载页数",
        subtitle = stringResource(R.string.settings_prefetch_hint),
        icon = RavenIcons.Outlined.CloudDownload,
        value = sliderPrefetch.toFloat(),
        valueRange = 1f..6f,
        steps = 4,
        valueLabel = "$sliderPrefetch 页",
        onValueChange = { sliderPrefetch = it.roundToInt().coerceIn(1, 6) },
        onValueChangeFinished = { actions.reader.onChangeReaderPrefetch(sliderPrefetch) },
        modifier = Modifier.testTag("settings_reader_prefetch_slider"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSliderRow(
        title = "阅读内存解码上限",
        subtitle = stringResource(R.string.settings_memory_hint),
        icon = RavenIcons.Outlined.Memory,
        value = sliderMemoryMb.toFloat(),
        valueRange = 16f..96f,
        steps = 4,
        valueLabel = "$sliderMemoryMb MiB",
        onValueChange = { sliderMemoryMb = it.roundToInt().coerceIn(16, 96) },
        onValueChangeFinished = { actions.reader.onChangeReaderMemoryBudget(sliderMemoryMb) },
        modifier = Modifier.testTag("settings_reader_memory_slider"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    ImageLoadConcurrencyRow(
        selectedThreads = uiState.settings.imageLoadConcurrency.coerceIn(2, 3),
        onSelectThreads = actions.diagnostics.onChangeImageLoadConcurrency,
    )
}

@Composable
internal fun SettingsListContent.ReaderUpscaleRows() {
    ImageUpscaleChipRow(
        selectedFactor = uiState.settings.readerImageUpscaleScale,
        onSelectFactor = actions.reader.onChangeReaderImageUpscaleScale,
    )
    RavenGroupedDivider(insetWithIcon = true)
    AiUpscaleModelRow(upscale)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageLoadConcurrencyRow(
    selectedThreads: Int,
    onSelectThreads: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_image_concurrency_chips"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.CloudDownload,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "图集并发加载与下载线程",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = stringResource(R.string.settings_threads_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(2, 3).forEach { threads ->
                RavenFilterChip(
                    label = "$threads 线程",
                    selected = selectedThreads == threads,
                    onClick = { onSelectThreads(threads) },
                    modifier = Modifier.testTag("settings_image_concurrency_$threads"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageUpscaleChipRow(
    selectedFactor: Int,
    onSelectFactor: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_reader_upscale_chips"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(
                imageVector = RavenIcons.Outlined.Memory,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("图片阅读超分放大", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                Text(
                    "2x 使用 AI 模型（按需下载，未安装时不放大）。AI 超分会持续占用 GPU 与电量，" +
                        "阅读时可能卡顿；已下载作品可在「下载中心 → 超分处理」离线预处理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageUpscaleMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = selectedFactor == mode.factor,
                    onClick = { onSelectFactor(mode.factor) },
                    modifier = Modifier.testTag("settings_reader_upscale_${mode.factor}"),
                )
            }
        }
    }
}
