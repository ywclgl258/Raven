package com.raven.app.feature.player

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
internal fun PlayerSettingsSheet(
    uiState: PlayerUiState,
    resizeModeLabel: String,
    onDismiss: () -> Unit,
    onOpenPicture: () -> Unit,
    onOpenTracks: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenAbLoop: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSkipRule: () -> Unit,
    onLockScreen: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onOpenDownload: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onOpenQuality: () -> Unit,
    onUpdateDefaultSpeed: (Float) -> Unit,
    onUpdateLongPressSpeed: (Float) -> Unit,
    onUpdateSeekStepSeconds: (Int) -> Unit,
    onUpdateGestureSensitivitySeconds: (Int) -> Unit,
    onUpdateAutoFullscreen: (Boolean) -> Unit,
    onUpdateAutoDownload: (Boolean) -> Unit,
    onUpdateVolumeBoostPercent: (Int) -> Unit,
    onResetSitePreferences: () -> Unit,
    onUpdateDiagnosticsHud: (Boolean) -> Unit,
) {
    val prefs = uiState.playbackPreferences
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val hasExternal = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http")

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放设置",
        subtitle = uiState.siteDisplayName.takeIf { it.isNotBlank() }?.let { "当前站点：$it" },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SETTINGS_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerPlaybackActions(uiState, onOpenAbLoop, onOpenSleepTimer, onLockScreen, onRequestPip, supportsPip)

                PlayerMediaActions(uiState, onOpenAddBookmark, onOpenDownload, onOpenExternalPlayers, onOpenQuality, hasExternal)

                PlayerPresentationActions(uiState, resizeModeLabel, onOpenPicture, onOpenTracks, onOpenShelfPicker, onOpenCast)

                PlayerQueueActions(uiState, onOpenQueue, onOpenSkipRule)
            }

            PlayerVolumePreference(uiState, onUpdateVolumeBoostPercent)

            PlayerDiagnosticsPreference(uiState, onUpdateDiagnosticsHud)

            PlayerSitePreferences(uiState, onUpdateDefaultSpeed, onUpdateLongPressSpeed, onUpdateSeekStepSeconds, onUpdateGestureSensitivitySeconds, onUpdateAutoFullscreen, onUpdateAutoDownload, onResetSitePreferences, prefs)
        }
    }
}
