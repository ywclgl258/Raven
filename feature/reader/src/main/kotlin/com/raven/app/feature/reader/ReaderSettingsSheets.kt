package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReaderSection

@Composable
internal fun ReaderPreferencesSheet(uiState: ReaderUiState, actions: ReaderScreenActions) {
    val scope = if (uiState.isPerBookOverride) "本书独立设置" else "来源默认设置"
    val prefs = uiState.preferences
    ReaderSettingsMenu(
        onDismiss = actions.panelActions.dismissSheet,
        subtitle = scope + " · " + uiState.siteDisplayName,
        modifier = Modifier.testTag(ReaderTestTags.READER_SETTINGS_SHEET),
        work = actions.work.collectAsStateWithLifecycle().value,
        pages = listOf(
            ReaderSettingsPage(ReaderSection.SCOPE, "设置范围", "本书独立设置、恢复来源默认", RavenIcons.Outlined.Tune) {
                ReaderScopeSettings(
                    uiState = uiState,
                    onSetPerBookOverride = actions.pagePreferences.setPerBookOverride,
                    onResetToSiteDefault = actions.pagePreferences.resetToSiteDefault,
                )
            },
            ReaderSettingsPage(ReaderSection.LAYOUT, "排版与画面", "阅读模式、缩放与裁切", RavenIcons.Outlined.Image) {
                PageLayoutSettings(uiState, actions, prefs)
            },
            ReaderSettingsPage(ReaderSection.APPEARANCE, "背景与翻页", "背景颜色、翻页动画", RavenIcons.Outlined.Palette) {
                ReaderAppearanceSettings(
                    prefs = prefs,
                    onSelectPalette = actions.automationPreferences.setBackgroundPalette,
                    onSelectAnimation = actions.pagePreferences.setPageAnimation,
                )
            },
            ReaderSettingsPage(ReaderSection.CONTROLS, "操控与内存", "点按区域、缓存预算", RavenIcons.Outlined.TouchApp) {
                ReaderInteractionSettings(
                    uiState = uiState,
                    onSelectTapZonePreset = actions.automationPreferences.setTapZonePreset,
                    onTapZonesReversedChange = actions.automationPreferences.setTapZonesReversed,
                    onMemoryBudgetMbChange = actions.automationPreferences.setMemoryBudgetMb,
                    onTapZonesEnabledChange = actions.automationPreferences.setTapZonesEnabled,
                    onTapZoneActionsChange = actions.automationPreferences.setTapZoneActions,
                )
            },
            ReaderSettingsPage(ReaderSection.FILTER, "色彩滤镜", "滤镜类型与强度", RavenIcons.Outlined.Contrast) {
                ReaderColorSettings(
                    onSelectColorFilter = actions.pagePreferences.setColorFilter,
                    onColorFilterIntensityChange = actions.pagePreferences.setColorFilterIntensity,
                    prefs = prefs,
                )
            },
            ReaderSettingsPage(ReaderSection.DISPLAY, "屏幕与按键", "亮度、常亮与音量键翻页", RavenIcons.Outlined.Brightness6) {
                ReaderDeviceSettings(
                    onBrightnessPercentChange = actions.pagePreferences.setBrightnessPercent,
                    onKeepScreenOnChange = actions.pagePreferences.setKeepScreenOn,
                    onVolumeKeyPagingChange = actions.automationPreferences.setVolumeKeyPaging,
                    onReverseVolumeKeysChange = actions.automationPreferences.setReverseVolumeKeys,
                    prefs = prefs,
                )
            },
            ReaderSettingsPage(ReaderSection.AUTO_PAGE, "自动翻页", "滚动速度、翻页间隔与幻灯片", RavenIcons.Outlined.AutoMode) {
                ReaderAutoPageSettings(
                    uiState = uiState,
                    onAutoScrollSpeedChange = actions.automationPreferences.setAutoScrollSpeedDp,
                    onSmoothStripScrollChange = actions.automationPreferences.setSmoothStripScroll,
                    onResumeStripScrollAfterTouchChange = actions.automationPreferences.setResumeStripScrollAfterTouch,
                    onAutoPageIntervalChange = actions.automationPreferences.setAutoPageInterval,
                    onSlideshowOrderChange = actions.pagePreferences.setSlideshowOrder,
                    prefs = prefs,
                )
            },
            ReaderSettingsPage(ReaderSection.EXPORT, "当前页与导出", "书签、图片保存与 CBZ 导出", RavenIcons.Outlined.SaveAlt) {
                ReaderPageExportSettings(
                    onDismiss = actions.panelActions.dismissSheet,
                    uiState = uiState,
                    onToggleBookmark = actions.panelActions.toggleCurrentPageBookmark,
                    onToggleImageFavorite = actions.panelActions.toggleCurrentPageImageFavorite,
                    onExportCurrentPage = actions.exportActions.exportCurrentPage,
                    onExportCbz = actions.exportActions.exportCbz,
                )
            },
        ),
    )
}

@Composable
private fun PageLayoutSettings(uiState: ReaderUiState, actions: ReaderScreenActions, prefs: ReaderPreferences) {
    ReaderPageLayoutSettings(
        uiState = uiState,
        prefs = prefs,
        layout = ReaderLayoutPreferenceActions(
            onSelectMode = actions.layoutPreferences.setReadingMode,
            onSelectFit = actions.layoutPreferences.setReaderFit,
            onCropChange = actions.layoutPreferences.setCropPercent,
            onAutoTrimMarginsChange = actions.layoutPreferences.setAutoTrimMargins,
            onCombineCoverChange = actions.layoutPreferences.setCombineCover,
            onSpreadSoloWidePagesChange = actions.layoutPreferences.setSpreadSoloWidePages,
            onToggleSpreadShift = actions.layoutPreferences.toggleSpreadPageShift,
            onStripPageGapChange = actions.layoutPreferences.setStripPageGapDp,
            spreadRtl = uiState.spreadRtl,
            onSpreadRtlChange = actions.layoutPreferences.setSpreadRtl,
        ),
        image = ReaderImagePreferenceActions(
            onSmartEdgeBackgroundChange = actions.layoutPreferences.setSmartEdgeBackground,
            onAutoWebtoonDetectChange = actions.layoutPreferences.setAutoWebtoonDetect,
            onShowStatusBarChange = actions.layoutPreferences.setShowStatusBar,
            onAutoSplitWidePagesChange = actions.pagePreferences.setAutoSplitWidePages,
            onImageUpscaleModeChange = actions.pagePreferences.setImageUpscaleMode,
            onPreferOriginalChange = actions.pagePreferences.setPreferOriginalImages,
        ),
    )
}
