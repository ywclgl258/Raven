package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTracksSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectAudioTrack: (Int, Int) -> Unit,
    onSelectSubtitleTrack: (Int, Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickSubtitle: () -> Unit,
    onSelectExternalSubtitle: () -> Unit,
    onRemoveExternalSubtitle: () -> Unit,
    subtitleAppearance: PlayerSubtitleAppearance,
    onSubtitleAppearanceChanged: (PlayerSubtitleAppearance) -> Unit,
    subtitleOffsetMs: Int,
    onSubtitleOffsetChanged: (Float) -> Unit,
    onAdjustSubtitleOffsetMs: (Int) -> Unit = {},
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "音轨与字幕",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PlayerAudioTrackOptions(uiState, onDismiss, onSelectAudioTrack)

            PlayerSubtitleTrackOptions(
                uiState, onDismiss, onSelectSubtitleTrack, onDisableSubtitles, onPickSubtitle,
                onSelectExternalSubtitle,
            )

            PlayerSubtitleAppearanceControls(
                externalLoaded = uiState.externalSubtitleLabel != null,
                externalSelected = uiState.externalSubtitleSelected,
                appearance = subtitleAppearance,
                offsetMs = subtitleOffsetMs,
                onAppearanceChanged = onSubtitleAppearanceChanged,
                onOffsetChanged = onSubtitleOffsetChanged,
                onAdjustOffsetMs = onAdjustSubtitleOffsetMs,
                onRemoveExternalSubtitle = onRemoveExternalSubtitle,
            )
        }
    }
}
