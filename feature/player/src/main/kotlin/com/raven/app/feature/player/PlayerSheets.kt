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
    // The sheet dispatch is a state machine; it is split per functional domain so no single
    // branch table grows past a readable size.
    when (val activeSheet = overlay.activeSheet) {
        null -> Unit
        is PlayerSheet.SeekTime, PlayerSheet.Speed, PlayerSheet.Quality, PlayerSheet.AbLoop, PlayerSheet.SkipRule, PlayerSheet.SleepTimer ->
            PlayerPlaybackSheetHost(activeSheet, actions, uiState, overlay)
        PlayerSheet.Picture, PlayerSheet.ExternalPlayers, PlayerSheet.Cast ->
            PlayerDeviceSheetHost(activeSheet, actions, navigator, uiState, overlay, zoom, resizeMode)
        else -> PlayerLibrarySheetHost(
            activeSheet = activeSheet,
            actions = actions,
            navigator = navigator,
            uiState = uiState,
            overlay = overlay,
            resizeMode = resizeMode,
            subtitleAppearance = subtitleAppearance,
            subtitleOffsetMs = subtitleOffsetMs,
            pickSubtitle = pickSubtitle,
        )
    }
}

@Composable
private fun PlayerPlaybackSheetHost(
    activeSheet: PlayerSheet,
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) {
    when (activeSheet) {
        is PlayerSheet.SeekTime -> PlayerSeekTimeSheet(
            positionMs = activeSheet.initialPositionMs,
            durationMs = uiState.effectiveDurationMs,
            onDismiss = overlay::dismiss,
            onSeek = { target ->
                actions.transport.seekPrecisely(target)
                overlay.dismiss()
            },
        )
        PlayerSheet.Speed -> PlayerSpeedSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectSpeed = actions.sheets.setSessionSpeed,
            onResetToDefault = actions.sheets.resetSessionSpeedToDefault,
        )
        PlayerSheet.Quality -> PlayerQualitySheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onRetrySource = actions.sheets.retryPlaybackSource,
            onOpenExternal = { overlay.show(PlayerSheet.ExternalPlayers) },
            onSelectQuality = { stream, saveDefault ->
                actions.sheets.selectStream(stream, saveDefault)
                overlay.dismiss()
            },
        )
        PlayerSheet.AbLoop -> PlayerAbLoopDestination(actions, uiState, overlay)
        PlayerSheet.SkipRule -> PlayerSkipRuleDestination(actions, uiState, overlay)
        PlayerSheet.SleepTimer -> PlayerSleepTimerDestination(actions, uiState, overlay)
        else -> Unit
    }
}

@Composable
private fun PlayerDeviceSheetHost(
    activeSheet: PlayerSheet,
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    resizeMode: VideoResizeMode,
) {
    when (activeSheet) {
        PlayerSheet.Picture -> PlayerPictureDestination(actions, overlay, zoom, resizeMode)
        PlayerSheet.ExternalPlayers -> PlayerExternalPlayersSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onOpenUrl = { url, sitePlayer ->
                overlay.dismiss()
                if (sitePlayer) navigator.openSitePlayerPage(url) else navigator.openExternalUrl(url)
            },
            onLaunchSystemExternalPlayer = actions.sheets.launchSystemExternalPlayer,
        )
        PlayerSheet.Cast -> PlayerCastSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onScanDevices = actions.cast.discoverCast,
            onCastToDevice = actions.cast.castToDevice,
            onStopCast = actions.cast.stopCast,
            onToggleCastPlayback = actions.cast.toggleCastPlayback,
            onCastSeek = actions.cast.castSeek,
            onCastVolume = actions.cast.castVolume,
            onLaunchSystemExternalPlayer = actions.sheets.launchSystemExternalPlayer,
        )
        else -> Unit
    }
}

@Composable
private fun PlayerLibrarySheetHost(
    activeSheet: PlayerSheet,
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    resizeMode: VideoResizeMode,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    pickSubtitle: () -> Unit,
) {
    when (activeSheet) {
        PlayerSheet.Settings -> PlayerSettingsDestination(actions, navigator, uiState, overlay, resizeMode)
        PlayerSheet.Queue -> PlayerQueueSheet(
            uiState = uiState,
            onDismiss = overlay::dismiss,
            onSelectItem = { index ->
                if (actions.queue.selectQueueItem(index)) overlay.dismiss()
            },
            onRemoveItem = { index -> actions.queue.removeQueueItem(index) },
            onUpdateAutoContinue = actions.queue.updateAutoContinuePreference,
            onCancelAutoContinue = actions.queue.cancelAutoContinueCountdown,
            onSelectRepeatMode = actions.queue.setQueueRepeatMode,
            onToggleShuffle = actions.queue.setQueueShuffle,
        )
        is PlayerSheet.BookmarkEditor -> PlayerBookmarkEditorDestination(actions, uiState, overlay, activeSheet)
        is PlayerSheet.TagActions -> PlayerTagActionsDestination(actions, navigator, uiState, overlay, activeSheet)
        is PlayerSheet.AuthorActions -> PlayerAuthorActionsDestination(actions, navigator, uiState, overlay, activeSheet)
        PlayerSheet.Download -> PlayerDownloadSheet(
            uiState = uiState,
            hasVideoDownloadSource = uiState.url.isNotBlank() && actions.sheets.hasVideoDownloadSource(uiState.siteId),
            onDismiss = overlay::dismiss,
            onDelete = { item ->
                actions.sheets.deleteDownload(item)
                overlay.dismiss()
            },
            onEnqueue = { stream, group ->
                actions.sheets.enqueueDownload(stream, group)
                overlay.dismiss()
            },
        )
        PlayerSheet.Tracks -> PlayerTracksDestination(actions, uiState, overlay, subtitleAppearance, subtitleOffsetMs, pickSubtitle)
        PlayerSheet.ShelfPicker -> PlayerShelfPickerDestination(actions, uiState, overlay)
        else -> Unit
    }
}
