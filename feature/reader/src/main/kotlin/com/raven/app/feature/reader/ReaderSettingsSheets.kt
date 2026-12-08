package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.model.ReaderPreferences

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderPreferencesSheet(uiState: ReaderUiState, actions: ReaderScreenActions) {
    RavenBottomSheet(
        onDismissRequest = actions.dismissSheet,
        title = "阅读设置",
        subtitle = if (uiState.isPerBookOverride) {
            "本书独立设置 · ${uiState.siteDisplayName}"
        } else {
            "来源默认设置 · ${uiState.siteDisplayName}"
        },
        modifier = Modifier.testTag(ReaderTestTags.READER_SETTINGS_SHEET),
    ) {
        ReaderPreferencesContent(uiState, actions, uiState.preferences)
    }
}

@Composable
private fun ReaderPreferencesContent(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    prefs: ReaderPreferences,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.88f)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ReaderDisplayPreferenceSections(uiState, actions, prefs)
        ReaderFlowPreferenceSections(uiState, actions, prefs)
        Spacer(modifier = Modifier.height(12.dp))
    }
}

/** Scope, layout, interaction, color, and device preference groups. */
@Composable
private fun ReaderDisplayPreferenceSections(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    prefs: ReaderPreferences,
) {
    ReaderScopeSettings(
        uiState = uiState,
        onSetPerBookOverride = actions.setPerBookOverride,
        onResetToSiteDefault = actions.resetToSiteDefault,
    )

    ReaderPageLayoutSettings(
        uiState = uiState,
        onSelectMode = actions.setReadingMode,
        onSelectFit = actions.setReaderFit,
        onCropChange = actions.setCropPercent,
        onAutoTrimMarginsChange = actions.setAutoTrimMargins,
        onCombineCoverChange = actions.setCombineCover,
        onSpreadSoloWidePagesChange = actions.setSpreadSoloWidePages,
        onToggleSpreadShift = actions.toggleSpreadPageShift,
        onStripPageGapChange = actions.setStripPageGapDp,
        onSmartEdgeBackgroundChange = actions.setSmartEdgeBackground,
        onAutoWebtoonDetectChange = actions.setAutoWebtoonDetect,
        onShowStatusBarChange = actions.setShowStatusBar,
        onAutoSplitWidePagesChange = actions.setAutoSplitWidePages,
        onImageUpscaleModeChange = actions.setImageUpscaleMode,
        onPreferOriginalChange = actions.setPreferOriginalImages,
        prefs = prefs,
        spreadRtl = uiState.spreadRtl,
        onSpreadRtlChange = actions.setSpreadRtl,
    )

    ReaderAppearanceSettings(
        prefs = prefs,
        onSelectPalette = actions.setBackgroundPalette,
        onSelectAnimation = actions.setPageAnimation,
    )

    ReaderInteractionSettings(
        uiState = uiState,
        onSelectTapZonePreset = actions.setTapZonePreset,
        onTapZonesReversedChange = actions.setTapZonesReversed,
        onMemoryBudgetMbChange = actions.setMemoryBudgetMb,
        onTapZonesEnabledChange = actions.setTapZonesEnabled,
        onTapZoneActionsChange = actions.setTapZoneActions,
    )

    ReaderColorSettings(
        onSelectColorFilter = actions.setColorFilter,
        onColorFilterIntensityChange = actions.setColorFilterIntensity,
        prefs = prefs,
    )

    ReaderDeviceSettings(
        onBrightnessPercentChange = actions.setBrightnessPercent,
        onKeepScreenOnChange = actions.setKeepScreenOn,
        onVolumeKeyPagingChange = actions.setVolumeKeyPaging,
        onReverseVolumeKeysChange = actions.setReverseVolumeKeys,
        prefs = prefs,
    )
}

/** Auto-page and page-export preference groups. */
@Composable
private fun ReaderFlowPreferenceSections(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    prefs: ReaderPreferences,
) {
    ReaderAutoPageSettings(
        uiState = uiState,
        onAutoScrollSpeedChange = actions.setAutoScrollSpeedDp,
        onSmoothStripScrollChange = actions.setSmoothStripScroll,
        onResumeStripScrollAfterTouchChange = actions.setResumeStripScrollAfterTouch,
        onAutoPageIntervalChange = actions.setAutoPageInterval,
        onSlideshowOrderChange = actions.setSlideshowOrder,
        prefs = prefs,
    )

    ReaderPageExportSettings(
        onDismiss = actions.dismissSheet,
        uiState = uiState,
        onToggleBookmark = actions.toggleCurrentPageBookmark,
        onToggleImageFavorite = actions.toggleCurrentPageImageFavorite,
        onExportCurrentPage = actions.exportCurrentPage,
        onExportCbz = actions.exportCbz,
    )
}
