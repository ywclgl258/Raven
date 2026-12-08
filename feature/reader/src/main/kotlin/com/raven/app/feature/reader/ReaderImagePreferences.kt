package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import kotlin.math.roundToInt

@Composable
internal fun ReaderImagePreferences(
    uiState: ReaderUiState,
    onSmartEdgeBackgroundChange: (Boolean) -> Unit,
    onAutoWebtoonDetectChange: (Boolean) -> Unit,
    onShowStatusBarChange: (Boolean) -> Unit,
    onAutoSplitWidePagesChange: (Boolean) -> Unit,
    onImageUpscaleModeChange: (ImageUpscaleMode) -> Unit,
    onPreferOriginalChange: (Boolean) -> Unit,
    prefs: ReaderPreferences,
) {
    ReaderUpscalePreferenceRow(selectedMode = uiState.imageUpscaleMode, onSelectMode = onImageUpscaleModeChange)
    RavenGroupedDivider(insetWithIcon = true)
    if (prefs.mode == ReaderMode.LTR || prefs.mode == ReaderMode.RTL) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "自动分割宽幅跨页（全局）",
            subtitle = "竖屏单页阅读时自动拆分为前后两半页，滑动/点击/音量键/自动翻页全程联动",
            checked = uiState.autoSplitWidePages,
            onCheckedChange = onAutoSplitWidePagesChange,
        )
    }
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "自动识别条漫",
        subtitle = "前 3 页判定为长条漫时自动切至条漫模式（3 秒内可撤销）",
        icon = RavenIcons.Outlined.AutoAwesome,
        checked = prefs.autoWebtoonDetect,
        onCheckedChange = onAutoWebtoonDetectChange,
    )
    if (prefs.mode != ReaderMode.STRIP) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "智能边缘融合背景",
            subtitle = "按页面边缘色生成 OLED 暗化融合背景，减少留白炫光",
            icon = RavenIcons.Outlined.Palette,
            checked = prefs.smartEdgeBackground,
            onCheckedChange = onSmartEdgeBackgroundChange,
        )
    }
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "沉浸角标状态栏（全局）",
        subtitle = "隐藏控制栏时在角落显示时间、电量与页码",
        checked = uiState.showStatusBar,
        onCheckedChange = onShowStatusBarChange,
    )
    if (uiState.supportsOriginalImages) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "优先加载原图",
            subtitle = "请求站点未压缩原图，清晰度更高但更消耗流量与配额",
            icon = RavenIcons.Outlined.HighQuality,
            checked = prefs.preferOriginalImages,
            onCheckedChange = onPreferOriginalChange,
        )
    }
}

@Composable
internal fun ReaderPageLayoutSettings(
    uiState: ReaderUiState,
    onSelectMode: (ReaderMode) -> Unit,
    onSelectFit: (ReaderFit) -> Unit,
    onCropChange: (Int) -> Unit,
    onAutoTrimMarginsChange: (Boolean) -> Unit,
    onCombineCoverChange: (Boolean) -> Unit,
    onSpreadSoloWidePagesChange: (Boolean) -> Unit,
    onToggleSpreadShift: () -> Unit,
    onStripPageGapChange: (Int) -> Unit,
    onSmartEdgeBackgroundChange: (Boolean) -> Unit,
    onAutoWebtoonDetectChange: (Boolean) -> Unit,
    onShowStatusBarChange: (Boolean) -> Unit,
    onAutoSplitWidePagesChange: (Boolean) -> Unit,
    onImageUpscaleModeChange: (ImageUpscaleMode) -> Unit,
    onPreferOriginalChange: (Boolean) -> Unit,
    prefs: ReaderPreferences,
    spreadRtl: Boolean = false,
    onSpreadRtlChange: (Boolean) -> Unit = {},
) {
    RavenGroupedSection(title = "排版与画面") {
        ReaderModePreferences(uiState, onSelectMode, onSelectFit, onStripPageGapChange, prefs)
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "白边裁切",
            subtitle = "裁切页面四周留白（0%–20%）",
            icon = RavenIcons.Outlined.Crop,
            value = prefs.cropPercent.toFloat(),
            onValueChange = { onCropChange(it.roundToInt()) },
            valueLabel = "${prefs.cropPercent}%",
            valueRange = 0f..20f,
            steps = 19,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "自动裁切边距",
            subtitle = "检测并收起扫描图中的白色或黑色页边",
            icon = RavenIcons.Outlined.Crop,
            checked = prefs.autoTrimMargins,
            onCheckedChange = onAutoTrimMarginsChange,
        )
        ReaderSpreadPreferences(
            onCombineCoverChange, onSpreadSoloWidePagesChange, onToggleSpreadShift, prefs,
            spreadRtl = spreadRtl, onSpreadRtlChange = onSpreadRtlChange,
        )
        ReaderImagePreferences(uiState, onSmartEdgeBackgroundChange, onAutoWebtoonDetectChange, onShowStatusBarChange, onAutoSplitWidePagesChange, onImageUpscaleModeChange, onPreferOriginalChange, prefs)
    }
}

@Composable
internal fun ReaderPageLayoutSettingsBound(uiState: ReaderUiState, viewModel: ReaderViewModel) {
    val prefs = uiState.preferences
    ReaderPageLayoutSettings(
        uiState = uiState,
        onSelectMode = viewModel::setReadingMode,
        onSelectFit = viewModel::setReaderFit,
        onCropChange = viewModel::setCropPercent,
        onAutoTrimMarginsChange = viewModel::setAutoTrimMargins,
        onCombineCoverChange = viewModel::setCombineCover,
        onSpreadSoloWidePagesChange = viewModel::setSpreadSoloWidePages,
        onToggleSpreadShift = viewModel::toggleSpreadPageShift,
        onStripPageGapChange = viewModel::setStripPageGapDp,
        onSmartEdgeBackgroundChange = viewModel::setSmartEdgeBackground,
        onAutoWebtoonDetectChange = viewModel::setAutoWebtoonDetect,
        onShowStatusBarChange = viewModel::setShowStatusBar,
        onAutoSplitWidePagesChange = viewModel::setAutoSplitWidePages,
        onImageUpscaleModeChange = viewModel::setImageUpscaleMode,
        onPreferOriginalChange = viewModel::setPreferOriginalImages,
        prefs = prefs,
        spreadRtl = uiState.spreadRtl,
        onSpreadRtlChange = viewModel::setSpreadRtl,
    )
}
