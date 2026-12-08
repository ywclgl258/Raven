package com.raven.app.feature.player

import android.provider.Settings
import androidx.compose.runtime.Composable

/** Label refresh cadence for the A-B sheet's live "current position" readout. */
internal const val AB_LOOP_LABEL_REFRESH_MS: Long = 500L

@Composable
internal fun PlayerModalHost(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    resizeMode: VideoResizeMode,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    pickSubtitle: () -> Unit,
) {
    when (val activeSheet = overlay.activeSheet) {
        null -> Unit
        PlayerSheet.Settings -> PlayerSettingsDestination(viewModel, navigator, uiState, overlay, resizeMode)
        PlayerSheet.Picture -> PlayerPictureDestination(viewModel, overlay, zoom, resizeMode)
        PlayerSheet.Speed -> PlayerSpeedSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectSpeed = viewModel::setSessionSpeed,
            onResetToDefault = viewModel::resetSessionSpeedToDefault,
        )
        PlayerSheet.Quality -> PlayerQualitySheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectQuality = { stream, saveDefault ->
                viewModel.selectStream(stream, saveDefault)
                overlay.dismiss()
            },
        )
        PlayerSheet.AbLoop -> PlayerAbLoopDestination(viewModel, uiState, overlay)
        PlayerSheet.SkipRule -> PlayerSkipRuleDestination(viewModel, uiState, overlay)
        PlayerSheet.SleepTimer -> PlayerSleepTimerDestination(viewModel, uiState, overlay)
        PlayerSheet.Queue -> PlayerQueueSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectItem = { index ->
                if (viewModel.selectQueueItem(index)) overlay.dismiss()
            },
            onRemoveItem = { index -> viewModel.removeQueueItem(index) },
            onUpdateAutoContinue = viewModel::updateAutoContinuePreference,
            onCancelAutoContinue = viewModel::cancelAutoContinueCountdown,
            onSelectRepeatMode = viewModel.playbackExtras::setQueueRepeatMode,
            onToggleShuffle = viewModel.playbackExtras::setQueueShuffle,
        )
        is PlayerSheet.BookmarkEditor -> PlayerBookmarkEditorDestination(viewModel, uiState, overlay, activeSheet)
        is PlayerSheet.TagActions -> PlayerTagActionsDestination(viewModel, navigator, uiState, overlay, activeSheet)
        PlayerSheet.Download -> PlayerDownloadSheet(
            uiState = uiState,
            hasVideoDownloadSource = uiState.url.isNotBlank() && viewModel.hasVideoDownloadSource(uiState.siteId),
            onDismiss = overlay::dismiss,
            onEnqueue = { stream, group ->
                viewModel.enqueueDownload(stream, group)
                overlay.dismiss()
            },
        )
        PlayerSheet.ExternalPlayers -> PlayerExternalPlayersSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onOpenUrl = { url ->
                overlay.dismiss()
                navigator.openExternalUrl(url)
            },
        )
        PlayerSheet.Tracks -> PlayerTracksDestination(viewModel, uiState, overlay, subtitleAppearance, subtitleOffsetMs, pickSubtitle)
        PlayerSheet.ShelfPicker -> PlayerShelfPickerDestination(viewModel, uiState, overlay)
        PlayerSheet.Cast -> PlayerCastSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onScanDevices = viewModel.cast::discover,
            onCastToDevice = viewModel.cast::cast,
            onStopCast = viewModel.cast::stop,
            onToggleCastPlayback = viewModel.cast::toggleCastPlayback,
            onCastSeek = viewModel.cast::seekCastTo,
            onCastVolume = viewModel.cast::setCastVolume,
            onLaunchSystemExternalPlayer = viewModel::launchSystemExternalPlayer,
        )
    }
}
