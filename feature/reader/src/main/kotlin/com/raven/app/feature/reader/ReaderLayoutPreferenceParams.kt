package com.raven.app.feature.reader

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode

/** 排版偏好（阅读模式、画面适配、裁切、跨页与条漫间距）的写入回调集合。 */
@Immutable
internal data class ReaderLayoutPreferenceActions(
    val onSelectMode: (ReaderMode) -> Unit,
    val onSelectFit: (ReaderFit) -> Unit,
    val onCropChange: (Int) -> Unit,
    val onAutoTrimMarginsChange: (Boolean) -> Unit,
    val onCombineCoverChange: (Boolean) -> Unit,
    val onSpreadSoloWidePagesChange: (Boolean) -> Unit,
    val onToggleSpreadShift: () -> Unit,
    val onStripPageGapChange: (Int) -> Unit,
    val spreadRtl: Boolean = false,
    val onSpreadRtlChange: (Boolean) -> Unit = {},
)

/** 图像与状态栏偏好的写入回调集合。 */
@Immutable
internal data class ReaderImagePreferenceActions(
    val onSmartEdgeBackgroundChange: (Boolean) -> Unit,
    val onAutoWebtoonDetectChange: (Boolean) -> Unit,
    val onShowStatusBarChange: (Boolean) -> Unit,
    val onAutoSplitWidePagesChange: (Boolean) -> Unit,
    val onImageUpscaleModeChange: (ImageUpscaleMode) -> Unit,
    val onPreferOriginalChange: (Boolean) -> Unit,
)
