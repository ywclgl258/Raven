package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset

@Composable
internal fun PlayerSettingsDestination(
    viewModel: PlayerViewModel,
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
            viewModel.cast.discover()
            overlay.show(PlayerSheet.Cast)
        },
        onOpenAbLoop = { overlay.show(PlayerSheet.AbLoop) },
        onOpenSleepTimer = { overlay.show(PlayerSheet.SleepTimer) },
        onOpenQueue = { overlay.show(PlayerSheet.Queue) },
        onOpenSkipRule = { overlay.show(PlayerSheet.SkipRule) },
        onLockScreen = {
            overlay.dismiss()
            viewModel.setLocked(true)
            overlay.controlsVisible = false
            overlay.unlockPillTick += 1
        },
        onRequestPip = {
            overlay.dismiss()
            navigator.requestPip(viewModel.pipAspectRatioPair())
        },
        onOpenAddBookmark = {
            overlay.show(PlayerSheet.BookmarkEditor(initialPositionMs = viewModel.currentPlaybackPositionMs()))
        },
        onOpenDownload = { overlay.show(PlayerSheet.Download) },
        onOpenExternalPlayers = { overlay.show(PlayerSheet.ExternalPlayers) },
        onOpenQuality = { overlay.show(PlayerSheet.Quality) },
        onUpdateDefaultSpeed = viewModel::updateDefaultSpeedPreference,
        onUpdateLongPressSpeed = viewModel::updateLongPressSpeedPreference,
        onUpdateSeekStepSeconds = viewModel::updateSeekStepSecondsPreference,
        onUpdateGestureSensitivitySeconds = viewModel::updateGestureSensitivitySecondsPreference,
        onUpdateAutoFullscreen = viewModel::updateAutoFullscreenPreference,
        onUpdateAutoDownload = viewModel::updateAutoDownloadPreference,
        onUpdateVolumeBoostPercent = viewModel::setVolumeBoostPercent,
        onResetSitePreferences = viewModel::resetSitePlaybackPreferences,
        onUpdateDiagnosticsHud = viewModel.playbackExtras::setDiagnosticsHudVisible,
    )
}

@Composable
internal fun PlayerPictureDestination(
    viewModel: PlayerViewModel,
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
                viewModel.updateDefaultResizeMode(mode)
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
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    pickSubtitle: () -> Unit,
) {
    PlayerTracksSheet(
        uiState = uiState,
        onDismiss = overlay::dismiss,
        onSelectAudioTrack = viewModel::selectAudioTrack,
        onSelectSubtitleTrack = viewModel::selectSubtitleTrack,
        onDisableSubtitles = viewModel::disableSubtitles,
        onPickSubtitle = pickSubtitle,
        onSelectExternalSubtitle = viewModel::selectExternalSubtitle,
        onRemoveExternalSubtitle = viewModel::removeExternalSubtitle,
        subtitleAppearance = subtitleAppearance,
        onSubtitleAppearanceChanged = { appearance ->
            viewModel.updateSubtitleAppearance(
                sizePercent = appearance.sizePercent,
                bottomPercent = appearance.bottomPercent,
                strokeAlpha = appearance.strokeAlpha,
            )
        },
        subtitleOffsetMs = subtitleOffsetMs,
        onSubtitleOffsetChanged = viewModel::setSubtitleOffsetSeconds,
        onAdjustSubtitleOffsetMs = viewModel::adjustSubtitleOffsetMs,
    )
}
