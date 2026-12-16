package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReaderSection

@Composable
internal fun ReaderPreferencesSheet(uiState: ReaderUiState, actions: ReaderScreenActions, initial: ReaderSection?) {
    val scope = if (uiState.isPerBookOverride) "本书独立设置" else "来源默认设置"
    ReaderSettingsMenu(
        onDismiss = actions.panelActions.dismissSheet,
        subtitle = scope + " · " + uiState.siteDisplayName,
        modifier = Modifier.testTag(ReaderTestTags.READER_SETTINGS_SHEET),
        menu = comicMenu(uiState, readerChromeActions(uiState, actions)),
        initial = initial,
    )
}

@Composable
internal fun readerSettingsPages(uiState: ReaderUiState, actions: ReaderScreenActions): List<ReaderSettingsPage> {
    val prefs = uiState.preferences
    return readerNavigationPages(uiState, actions) + readerDevicePages(uiState, actions) + listOf(
        ReaderSettingsPage(ReaderSection.SCOPE, "设置范围", "本书独立设置、恢复来源默认", RavenIcons.Outlined.Tune) {
            ReaderScopeSettings(
                uiState = uiState,
                onSetPerBookOverride = actions.pagePreferences.setPerBookOverride,
                onResetToSiteDefault = actions.pagePreferences.resetToSiteDefault,
            )
        },
        ReaderSettingsPage(ReaderSection.LAYOUT, "排版与画面", "阅读模式、缩放与裁切", RavenIcons.Outlined.Image, livePreview = true) {
            PageLayoutSettings(uiState, actions, prefs)
        },
        ReaderSettingsPage(ReaderSection.APPEARANCE, "背景与翻页", "背景颜色、翻页动画", RavenIcons.Outlined.Palette, livePreview = true) {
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
        ReaderSettingsPage(ReaderSection.FILTER, "色彩滤镜", "滤镜类型与强度", RavenIcons.Outlined.Contrast, livePreview = true) {
            ReaderColorSettings(
                onSelectColorFilter = actions.pagePreferences.setColorFilter,
                onColorFilterIntensityChange = actions.pagePreferences.setColorFilterIntensity,
                prefs = prefs,
            )
        },
        ReaderSettingsPage(
            ReaderSection.EXPORT, "当前页与导出", stringResource(R.string.reader_export_summary), RavenIcons.Outlined.SaveAlt,
        ) {
            ReaderPageExportSettings(
                onDismiss = actions.panelActions.dismissSheet,
                uiState = uiState,
                onToggleImageFavorite = actions.panelActions.toggleCurrentPageImageFavorite,
                onExportCurrentPage = actions.exportActions.exportCurrentPage,
                onExportCbz = actions.exportActions.exportCbz,
            )
        },
    )
}

@Composable
private fun readerDevicePages(uiState: ReaderUiState, actions: ReaderScreenActions) = listOf(
    ReaderSettingsPage(
        ReaderSection.DISPLAY, stringResource(R.string.reader_display), "屏幕常亮与音量键翻页", RavenIcons.Outlined.Brightness6,
        livePreview = true,
    ) {
        ReaderDeviceSettings(
            onBrightnessPercentChange = actions.pagePreferences.setBrightnessPercent,
            onKeepScreenOnChange = actions.pagePreferences.setKeepScreenOn,
            onVolumeKeyPagingChange = actions.automationPreferences.setVolumeKeyPaging,
            onReverseVolumeKeysChange = actions.automationPreferences.setReverseVolumeKeys,
            prefs = uiState.preferences,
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
            prefs = uiState.preferences,
        )
    },
)

@Composable
private fun readerNavigationPages(uiState: ReaderUiState, actions: ReaderScreenActions) = listOf(
    ReaderSettingsPage(
        ReaderSection.THUMBNAILS, stringResource(R.string.reader_thumbnails),
        stringResource(R.string.reader_page_slider_position, uiState.displayCurrentPage, uiState.displayTotalPages),
        RavenIcons.Outlined.GridView,
    ) {
        ReaderThumbnailGrid(uiState, actions.viewportActions.loadThumbnailBitmap) { page ->
            actions.navigationActions.jumpToPage(page, 0, true, uiState.displayMediaId)
        }
    },
    ReaderSettingsPage(
        ReaderSection.BOOKMARKS, stringResource(R.string.reader_bookmarks),
        stringResource(R.string.reader_manage_bookmarks), RavenIcons.Outlined.BookmarkBorder,
    ) {
        ReaderBookmarkList(
            currentPage = uiState.displayCurrentPage,
            bookmarks = uiState.pageBookmarks,
            onToggleCurrentPageBookmark = actions.panelActions.toggleCurrentPageBookmark,
            onJumpToBookmark = actions.navigationActions.jumpToBookmark,
            onDeleteBookmark = actions.pageActions.deletePageBookmark,
        )
    },
)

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
