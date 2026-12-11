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
        onDismissRequest = actions.panelActions.dismissSheet,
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
        onSetPerBookOverride = actions.pagePreferences.setPerBookOverride,
        onResetToSiteDefault = actions.pagePreferences.resetToSiteDefault,
    )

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

    ReaderAppearanceSettings(
        prefs = prefs,
        onSelectPalette = actions.automationPreferences.setBackgroundPalette,
        onSelectAnimation = actions.pagePreferences.setPageAnimation,
    )

    ReaderInteractionSettings(
        uiState = uiState,
        onSelectTapZonePreset = actions.automationPreferences.setTapZonePreset,
        onTapZonesReversedChange = actions.automationPreferences.setTapZonesReversed,
        onMemoryBudgetMbChange = actions.automationPreferences.setMemoryBudgetMb,
        onTapZonesEnabledChange = actions.automationPreferences.setTapZonesEnabled,
        onTapZoneActionsChange = actions.automationPreferences.setTapZoneActions,
    )

    ReaderColorSettings(
        onSelectColorFilter = actions.pagePreferences.setColorFilter,
        onColorFilterIntensityChange = actions.pagePreferences.setColorFilterIntensity,
        prefs = prefs,
    )

    ReaderDeviceSettings(
        onBrightnessPercentChange = actions.pagePreferences.setBrightnessPercent,
        onKeepScreenOnChange = actions.pagePreferences.setKeepScreenOn,
        onVolumeKeyPagingChange = actions.automationPreferences.setVolumeKeyPaging,
        onReverseVolumeKeysChange = actions.automationPreferences.setReverseVolumeKeys,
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
        onAutoScrollSpeedChange = actions.automationPreferences.setAutoScrollSpeedDp,
        onSmoothStripScrollChange = actions.automationPreferences.setSmoothStripScroll,
        onResumeStripScrollAfterTouchChange = actions.automationPreferences.setResumeStripScrollAfterTouch,
        onAutoPageIntervalChange = actions.automationPreferences.setAutoPageInterval,
        onSlideshowOrderChange = actions.pagePreferences.setSlideshowOrder,
        prefs = prefs,
    )

    ReaderPageExportSettings(
        onDismiss = actions.panelActions.dismissSheet,
        uiState = uiState,
        onToggleBookmark = actions.panelActions.toggleCurrentPageBookmark,
        onToggleImageFavorite = actions.panelActions.toggleCurrentPageImageFavorite,
        onExportCurrentPage = actions.exportActions.exportCurrentPage,
        onExportCbz = actions.exportActions.exportCbz,
    )
}
