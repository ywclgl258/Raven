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
        actions = PlayerSettingsSheetActions(
            onOpenPicture = { overlay.show(PlayerSheet.Picture) },
            onOpenTracks = { overlay.show(PlayerSheet.Tracks) },
            onOpenShelfPicker = { overlay.show(PlayerSheet.ShelfPicker) },
            onOpenCast = {
                actions.cast.discoverCast()
                overlay.show(PlayerSheet.Cast)
            },
            onOpenAbLoop = { overlay.show(PlayerSheet.AbLoop) },
            onOpenSleepTimer = { overlay.show(PlayerSheet.SleepTimer) },
            onOpenQueue = { overlay.show(PlayerSheet.Queue) },
            onOpenSkipRule = { overlay.show(PlayerSheet.SkipRule) },
            onLockScreen = {
                overlay.dismiss()
                actions.sheets.setLocked(true)
                overlay.controlsVisible = false
                overlay.unlockPillTick += 1
            },
            onRequestPip = {
                overlay.dismiss()
                navigator.requestPip(actions.sheets.pipAspectRatioPair())
            },
            onOpenAddBookmark = {
                overlay.show(PlayerSheet.BookmarkEditor(initialPositionMs = actions.sheets.currentPlaybackPositionMs()))
            },
            onOpenDownload = { overlay.show(PlayerSheet.Download) },
            onOpenExternalPlayers = { overlay.show(PlayerSheet.ExternalPlayers) },
            onOpenQuality = { overlay.show(PlayerSheet.Quality) },
        ),
        preferences = PlayerSettingsSheetPreferences(
            onUpdateDefaultSpeed = actions.preferences.updateDefaultSpeedPreference,
            onUpdateLongPressSpeed = actions.preferences.updateLongPressSpeedPreference,
            onUpdateSeekStepSeconds = actions.preferences.updateSeekStepSecondsPreference,
            onUpdateGestureSensitivitySeconds = actions.preferences.updateGestureSensitivitySecondsPreference,
            onUpdateAutoFullscreen = actions.preferences.updateAutoFullscreenPreference,
            onUpdateAutoDownload = actions.preferences.updateAutoDownloadPreference,
            onUpdateVolumeBoostPercent = actions.preferences.setVolumeBoostPercent,
            onResetSitePreferences = actions.preferences.resetSitePlaybackPreferences,
            onUpdateDiagnosticsHud = actions.transport.setDiagnosticsHudVisible,
        ),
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
                actions.preferences.updateDefaultResizeMode(mode)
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
        onSelectAudioTrack = actions.subtitles.selectAudioTrack,
        onSelectSubtitleTrack = actions.subtitles.selectSubtitleTrack,
        onDisableSubtitles = actions.subtitles.disableSubtitles,
        onPickSubtitle = pickSubtitle,
        onSelectExternalSubtitle = actions.subtitles.selectExternalSubtitle,
        onRemoveExternalSubtitle = actions.subtitles.removeExternalSubtitle,
        subtitleAppearance = subtitleAppearance,
        onSubtitleAppearanceChanged = { appearance ->
            actions.subtitles.updateSubtitleAppearance(
                appearance.sizePercent,
                appearance.bottomPercent,
                appearance.strokeAlpha,
            )
        },
        subtitleOffsetMs = subtitleOffsetMs,
        onSubtitleOffsetChanged = actions.subtitles.setSubtitleOffsetSeconds,
        onAdjustSubtitleOffsetMs = actions.subtitles.adjustSubtitleOffsetMs,
    )
}
