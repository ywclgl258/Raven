package com.raven.app.feature.player

import android.provider.Settings
import androidx.compose.runtime.Composable

/** Label refresh cadence for the A-B sheet's live "current position" readout. */
internal const val AB_LOOP_LABEL_REFRESH_MS: Long = 500L

@Composable
internal fun PlayerModalHost(
    actions: PlayerModalActions,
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
        PlayerSheet.Settings -> PlayerSettingsDestination(actions, navigator, uiState, overlay, resizeMode)
        PlayerSheet.Picture -> PlayerPictureDestination(actions, overlay, zoom, resizeMode)
        PlayerSheet.Speed -> PlayerSpeedSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectSpeed = actions.setSessionSpeed,
            onResetToDefault = actions.resetSessionSpeedToDefault,
        )
        PlayerSheet.Quality -> PlayerQualitySheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectQuality = { stream, saveDefault ->
                actions.selectStream(stream, saveDefault)
                overlay.dismiss()
            },
        )
        PlayerSheet.AbLoop -> PlayerAbLoopDestination(actions, uiState, overlay)
        PlayerSheet.SkipRule -> PlayerSkipRuleDestination(actions, uiState, overlay)
        PlayerSheet.SleepTimer -> PlayerSleepTimerDestination(actions, uiState, overlay)
        PlayerSheet.Queue -> PlayerQueueSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectItem = { index ->
                if (actions.selectQueueItem(index)) overlay.dismiss()
            },
            onRemoveItem = { index -> actions.removeQueueItem(index) },
            onUpdateAutoContinue = actions.updateAutoContinuePreference,
            onCancelAutoContinue = actions.cancelAutoContinueCountdown,
            onSelectRepeatMode = actions.setQueueRepeatMode,
            onToggleShuffle = actions.setQueueShuffle,
        )
        is PlayerSheet.BookmarkEditor -> PlayerBookmarkEditorDestination(actions, uiState, overlay, activeSheet)
        is PlayerSheet.TagActions -> PlayerTagActionsDestination(actions, navigator, uiState, overlay, activeSheet)
        PlayerSheet.Download -> PlayerDownloadSheet(
            uiState = uiState,
            hasVideoDownloadSource = uiState.url.isNotBlank() && actions.hasVideoDownloadSource(uiState.siteId),
            onDismiss = overlay::dismiss,
            onEnqueue = { stream, group ->
                actions.enqueueDownload(stream, group)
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
        PlayerSheet.Tracks -> PlayerTracksDestination(actions, uiState, overlay, subtitleAppearance, subtitleOffsetMs, pickSubtitle)
        PlayerSheet.ShelfPicker -> PlayerShelfPickerDestination(actions, uiState, overlay)
        PlayerSheet.Cast -> PlayerCastSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onScanDevices = actions.discoverCast,
            onCastToDevice = actions.castToDevice,
            onStopCast = actions.stopCast,
            onToggleCastPlayback = actions.toggleCastPlayback,
            onCastSeek = actions.castSeek,
            onCastVolume = actions.castVolume,
            onLaunchSystemExternalPlayer = actions.launchSystemExternalPlayer,
        )
    }
}
