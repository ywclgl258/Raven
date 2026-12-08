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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderPreferencesSheet(uiState: ReaderUiState, viewModel: ReaderViewModel) {
    val prefs = uiState.preferences
    RavenBottomSheet(
        onDismissRequest = viewModel::dismissSheet,
        title = "阅读设置",
        subtitle = if (uiState.isPerBookOverride) {
            "本书独立设置 · ${uiState.siteDisplayName}"
        } else {
            "来源默认设置 · ${uiState.siteDisplayName}"
        },
        modifier = Modifier.testTag(ReaderTestTags.READER_SETTINGS_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ReaderScopeSettings(
                uiState = uiState,
                onSetPerBookOverride = viewModel::setPerBookOverride,
                onResetToSiteDefault = viewModel::resetToSiteDefault,
            )

            ReaderPageLayoutSettingsBound(uiState, viewModel)

            ReaderAppearanceSettings(
                prefs = prefs,
                onSelectPalette = viewModel::setBackgroundPalette,
                onSelectAnimation = viewModel::setPageAnimation,
            )

            ReaderInteractionSettings(
                uiState = uiState,
                onSelectTapZonePreset = viewModel::setTapZonePreset,
                onTapZonesReversedChange = viewModel::setTapZonesReversed,
                onMemoryBudgetMbChange = viewModel::setMemoryBudgetMb,
                onTapZonesEnabledChange = viewModel::setTapZonesEnabled,
                onTapZoneActionsChange = viewModel::setTapZoneActions,
            )

            ReaderColorSettings(
                onSelectColorFilter = viewModel::setColorFilter,
                onColorFilterIntensityChange = viewModel::setColorFilterIntensity,
                prefs = prefs,
            )

            ReaderDeviceSettings(
                onBrightnessPercentChange = viewModel::setBrightnessPercent,
                onKeepScreenOnChange = viewModel::setKeepScreenOn,
                onVolumeKeyPagingChange = viewModel::setVolumeKeyPaging,
                onReverseVolumeKeysChange = viewModel::setReverseVolumeKeys,
                prefs = prefs,
            )

            ReaderAutoPageSettingsBound(uiState, viewModel)

            ReaderPageExportSettingsBound(uiState, viewModel)

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
