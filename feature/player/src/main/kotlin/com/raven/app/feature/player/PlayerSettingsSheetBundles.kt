package com.raven.app.feature.player

/** 播放设置弹层的功能入口。 */
internal data class PlayerSettingsSheetActions(
    val onOpenPicture: () -> Unit,
    val onOpenTracks: () -> Unit,
    val onOpenShelfPicker: () -> Unit,
    val onOpenCast: () -> Unit,
    val onOpenAbLoop: () -> Unit,
    val onOpenSleepTimer: () -> Unit,
    val onOpenQueue: () -> Unit,
    val onOpenSkipRule: () -> Unit,
    val onLockScreen: () -> Unit,
    val onRequestPip: () -> Unit,
    val onOpenAddBookmark: () -> Unit,
    val onOpenDownload: () -> Unit,
    val onOpenExternalPlayers: () -> Unit,
    val onOpenQuality: () -> Unit,
)

/** 播放设置弹层的偏好写入口。 */
internal data class PlayerSettingsSheetPreferences(
    val onUpdateDefaultSpeed: (Float) -> Unit,
    val onUpdateLongPressSpeed: (Float) -> Unit,
    val onUpdateSeekStepSeconds: (Int) -> Unit,
    val onUpdateGestureSensitivitySeconds: (Int) -> Unit,
    val onUpdateAutoFullscreen: (Boolean) -> Unit,
    val onUpdateAutoDownload: (Boolean) -> Unit,
    val onUpdateVolumeBoostPercent: (Int) -> Unit,
    val onResetSitePreferences: () -> Unit,
    val onUpdateDiagnosticsHud: (Boolean) -> Unit,
)
