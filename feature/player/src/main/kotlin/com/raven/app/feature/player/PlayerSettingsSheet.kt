package com.raven.app.feature.player

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSheetContentColumn

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSettingsSheet(
    uiState: PlayerUiState,
    resizeModeLabel: String,
    onDismiss: () -> Unit,
    actions: PlayerSettingsSheetActions,
    preferences: PlayerSettingsSheetPreferences,
) {
    val prefs = uiState.playbackPreferences
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val hasExternal = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http")

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放设置",
        subtitle = uiState.local.siteDisplayName.takeIf { it.isNotBlank() }?.let { "当前站点：$it" },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SETTINGS_SHEET),
    ) {
        RavenSheetContentColumn(spacing = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerPlaybackActions(
                    uiState, actions.onOpenAbLoop, actions.onOpenSleepTimer,
                    actions.onLockScreen, actions.onRequestPip, supportsPip,
                )

                PlayerMediaActions(
                    uiState, actions.onOpenAddBookmark, actions.onOpenDownload,
                    actions.onOpenExternalPlayers, actions.onOpenQuality, hasExternal,
                )

                PlayerPresentationActions(
                    uiState, resizeModeLabel, actions.onOpenPicture, actions.onOpenTracks,
                    actions.onOpenShelfPicker, actions.onOpenCast,
                )

                PlayerQueueActions(uiState, actions.onOpenQueue, actions.onOpenSkipRule)
            }

            PlayerVolumePreference(uiState, preferences.onUpdateVolumeBoostPercent)

            PlayerDiagnosticsPreference(uiState, preferences.onUpdateDiagnosticsHud)

            PlayerSitePreferences(
                uiState, preferences.onUpdateDefaultSpeed, preferences.onUpdateLongPressSpeed,
                preferences.onUpdateSeekStepSeconds, preferences.onUpdateGestureSensitivitySeconds,
                preferences.onUpdateAutoFullscreen, preferences.onUpdateAutoDownload,
                preferences.onResetSitePreferences, prefs,
            )
        }
    }
}
