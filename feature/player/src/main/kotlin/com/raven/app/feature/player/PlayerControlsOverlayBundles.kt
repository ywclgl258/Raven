package com.raven.app.feature.player

import android.graphics.Bitmap
import kotlinx.coroutines.flow.StateFlow

/** 控制浮层的可见状态与播放进度快照。 */
internal data class PlayerControlsOverlayState(
    val uiState: PlayerUiState,
    val controlsVisible: Boolean,
    val unlockPillVisible: Boolean,
    val scrubbingPreviewFrame: Bitmap?,
    val scrubbing: Boolean = false,
    val progressStateFlow: StateFlow<PlayerProgressSnapshot>? = null,
)

/** 播放、拖动进度与倍速画质入口。 */
internal data class PlayerControlsOverlayTransportActions(
    val onAddBookmark: () -> Unit,
    val onSeekByStep: (Boolean) -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onScrubStart: () -> Unit,
    val onScrubPositionChange: (Long) -> Unit,
    val onScrubCommit: (Long) -> Unit,
    val onOpenSpeedSheet: () -> Unit,
    val onOpenSeekTime: () -> Unit,
    val onOpenQualitySheet: () -> Unit,
    val onToggleFullscreen: () -> Unit,
    val onScrubCancel: () -> Unit = {},
    val onOpenAbLoopSheet: () -> Unit = {},
)

/** 顶栏、锁屏、画中画与横竖屏锁定入口。 */
internal data class PlayerControlsOverlayChromeActions(
    val onBackClick: () -> Unit,
    val onToggleLock: () -> Unit,
    val onRequestPip: () -> Unit,
    val onOpenSettingsSheet: () -> Unit,
    val onUnlockTempSpeed: () -> Unit = {},
    val onCycleOrientationLock: () -> Unit = {},
)

/** 错误卡片的重试与站点跳转入口。 */
internal data class PlayerControlsOverlayErrorActions(
    val onRetry: () -> Unit,
    val onOpenLocalLibrary: () -> Unit,
    val onOpenSiteAccount: () -> Unit,
    val onOpenExternalPlayers: () -> Unit,
    val onOpenSiteChallenge: () -> Unit = {},
)

/** 队列确认、结束播放与自动连播入口。 */
internal data class PlayerControlsOverlayQueueActions(
    val onConfirmQueueNext: () -> Unit,
    val onEndQueue: () -> Unit,
    val onOpenQueue: () -> Unit,
    val onCancelAutoContinue: () -> Unit,
)

/** 提示条、跳过确认与投屏提示入口。 */
internal data class PlayerControlsOverlayPromptActions(
    val onDismissNotice: () -> Unit,
    val onExecuteSkipPrompt: () -> Unit = {},
    val onDismissSkipPrompt: () -> Unit = {},
    val onConfirmDowngradePrompt: () -> Unit = {},
    val onDismissDowngradePrompt: () -> Unit = {},
    val onStopCast: () -> Unit = {},
)
