package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset

@Composable
internal fun PlayerSettingsDestination(
    actions: PlayerModalActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    resizeMode: VideoResizeMode,
) {
    PlayerSettingsSheet(
        uiState = uiState,
        resizeModeLabel = resizeMode.label,
        onDismiss = overlay::dismiss,
        onOpenPicture = { overlay.show(PlayerSheet.Picture) },
        onOpenTracks = { overlay.show(PlayerSheet.Tracks) },
        onOpenShelfPicker = { overlay.show(PlayerSheet.ShelfPicker) },
        onOpenCast = {
            actions.discoverCast()
            overlay.show(PlayerSheet.Cast)
        },
        onOpenAbLoop = { overlay.show(PlayerSheet.AbLoop) },
        onOpenSleepTimer = { overlay.show(PlayerSheet.SleepTimer) },
        onOpenQueue = { overlay.show(PlayerSheet.Queue) },
        onOpenSkipRule = { overlay.show(PlayerSheet.SkipRule) },
        onLockScreen = {
            overlay.dismiss()
            actions.setLocked(true)
            overlay.controlsVisible = false
            overlay.unlockPillTick += 1
        },
        onRequestPip = {
            overlay.dismiss()
            navigator.requestPip(actions.pipAspectRatioPair())
        },
        onOpenAddBookmark = {
            overlay.show(PlayerSheet.BookmarkEditor(initialPositionMs = actions.currentPlaybackPositionMs()))
        },
        onOpenDownload = { overlay.show(PlayerSheet.Download) },
        onOpenExternalPlayers = { overlay.show(PlayerSheet.ExternalPlayers) },
        onOpenQuality = { overlay.show(PlayerSheet.Quality) },
        onUpdateDefaultSpeed = actions.updateDefaultSpeedPreference,
        onUpdateLongPressSpeed = actions.updateLongPressSpeedPreference,
        onUpdateSeekStepSeconds = actions.updateSeekStepSecondsPreference,
        onUpdateGestureSensitivitySeconds = actions.updateGestureSensitivitySecondsPreference,
        onUpdateAutoFullscreen = actions.updateAutoFullscreenPreference,
        onUpdateAutoDownload = actions.updateAutoDownloadPreference,
        onUpdateVolumeBoostPercent = actions.setVolumeBoostPercent,
        onResetSitePreferences = actions.resetSitePlaybackPreferences,
        onUpdateDiagnosticsHud = actions.setDiagnosticsHudVisible,
    )
}

@Composable
internal fun PlayerPictureDestination(
    actions: PlayerModalActions,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    resizeMode: VideoResizeMode,
) {
    PlayerPictureSheet(
        resizeMode = resizeMode,
        mirrored = zoom.mirrored,
        onSelectResizeMode = { mode ->
            if (resizeMode != mode) {
                zoom.zoomSnapJob?.cancel()
                actions.updateDefaultResizeMode(mode)
                zoom.zoomScale = 1f
                zoom.panOffset = Offset.Zero
            }
        },
        onSetMirrored = { zoom.mirrored = it },
        onDismiss = overlay::dismiss,
    )
}

@Composable
internal fun PlayerTracksDestination(
    actions: PlayerModalActions,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    pickSubtitle: () -> Unit,
) {
    PlayerTracksSheet(
        uiState = uiState,
        onDismiss = overlay::dismiss,
        onSelectAudioTrack = actions.selectAudioTrack,
        onSelectSubtitleTrack = actions.selectSubtitleTrack,
        onDisableSubtitles = actions.disableSubtitles,
        onPickSubtitle = pickSubtitle,
        onSelectExternalSubtitle = actions.selectExternalSubtitle,
        onRemoveExternalSubtitle = actions.removeExternalSubtitle,
        subtitleAppearance = subtitleAppearance,
        onSubtitleAppearanceChanged = { appearance ->
            actions.updateSubtitleAppearance(
                appearance.sizePercent,
                appearance.bottomPercent,
                appearance.strokeAlpha,
            )
        },
        subtitleOffsetMs = subtitleOffsetMs,
        onSubtitleOffsetChanged = actions.setSubtitleOffsetSeconds,
        onAdjustSubtitleOffsetMs = actions.adjustSubtitleOffsetMs,
    )
}
