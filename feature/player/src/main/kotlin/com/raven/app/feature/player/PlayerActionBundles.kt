package com.raven.app.feature.player

import com.raven.app.core.media.playback.PlayerPlaybackDiagnostics
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.flow.StateFlow

/**
 * Immutable action bundles used to keep the ViewModel confined to the screen entry point for the
 * viewport / gesture / tabletop clusters. Each bundle is built once at the screen boundary from the
 * ViewModel and passed down as plain lambdas / flows.
 */
internal class PlayerViewportSnapshot(
    val progressStateFlow: StateFlow<PlayerProgressSnapshot>,
    val playbackDiagnostics: () -> PlayerPlaybackDiagnostics?,
)

/** 播放控制、进度与锁屏。 */
internal class PlayerViewportTransportActions(
    val currentPlaybackPositionMs: () -> Long,
    val seekByConfiguredStep: (Boolean) -> Unit,
    val togglePlayPause: () -> Unit,
    val requestSeekPreviewFrame: (Long) -> Unit,
    val clearSeekPreviewFrame: () -> Unit,
    val seekTo: (Long) -> Unit,
    val toggleLock: () -> Unit,
    val pipAspectRatioPair: () -> Pair<Int, Int>?,
    val retryLoad: () -> Unit,
    val confirmAdvanceQueue: () -> Boolean,
    val endQueue: () -> Unit,
    val cancelAutoContinueCountdown: () -> Unit,
)

/** 提示条、跳过确认与横竖屏锁定。 */
internal class PlayerViewportPromptActions(
    val clearNotice: () -> Unit,
    val unlockTemporarySpeed: () -> Unit,
    val executeSkipPrompt: () -> Unit,
    val dismissSkipPrompt: () -> Unit,
    val confirmDowngradePrompt: () -> Unit,
    val dismissDowngradePrompt: () -> Unit,
    val stopCast: () -> Unit,
    val cycleOrientationLock: () -> Unit,
)

internal class PlayerViewportActions(
    val snapshot: PlayerViewportSnapshot,
    val transport: PlayerViewportTransportActions,
    val prompts: PlayerViewportPromptActions,
)

internal class PlayerGestureActions(
    val currentPositionMs: () -> Long,
    val seekByConfiguredStep: (Boolean) -> Unit,
    val startTemporarySpeed: () -> Unit,
    val updateTemporarySpeed: (Float) -> Unit,
    val lockTemporarySpeed: () -> Unit,
    val stopTemporarySpeed: () -> Unit,
    val requestSeekPreviewFrame: (Long) -> Unit,
    val clearSeekPreviewFrame: () -> Unit,
    val seekTo: (Long) -> Unit,
)

internal class PlayerTabletopActions(
    val progressStateFlow: StateFlow<PlayerProgressSnapshot>,
    val togglePlayPause: () -> Unit,
    val seekByConfiguredStep: (Boolean) -> Unit,
    val requestSeekPreviewFrame: (Long) -> Unit,
    val clearSeekPreviewFrame: () -> Unit,
    val seekTo: (Long) -> Unit,
    val currentPlaybackPositionMs: () -> Long,
    val jumpToTimeBookmark: (TimeBookmark) -> Unit,
    val executeSkipPrompt: () -> Unit,
)

internal fun playerViewportActions(viewModel: PlayerViewModel) = PlayerViewportActions(
    snapshot = PlayerViewportSnapshot(
        progressStateFlow = viewModel.progressState,
        playbackDiagnostics = viewModel.playbackExtras::playbackDiagnostics,
    ),
    transport = PlayerViewportTransportActions(
        currentPlaybackPositionMs = viewModel::currentPlaybackPositionMs,
        seekByConfiguredStep = viewModel::seekByConfiguredStep,
        togglePlayPause = viewModel::togglePlayPause,
        requestSeekPreviewFrame = viewModel::requestSeekPreviewFrame,
        clearSeekPreviewFrame = viewModel::clearSeekPreviewFrame,
        seekTo = viewModel::seekTo,
        toggleLock = viewModel::toggleLock,
        pipAspectRatioPair = viewModel::pipAspectRatioPair,
        retryLoad = viewModel::retryLoad,
        confirmAdvanceQueue = viewModel::confirmAdvanceQueue,
        endQueue = viewModel::endQueue,
        cancelAutoContinueCountdown = viewModel::cancelAutoContinueCountdown,
    ),
    prompts = PlayerViewportPromptActions(
        clearNotice = viewModel::clearNotice,
        unlockTemporarySpeed = viewModel::unlockTemporarySpeed,
        executeSkipPrompt = viewModel::executeSkipPrompt,
        dismissSkipPrompt = viewModel::dismissSkipPrompt,
        confirmDowngradePrompt = viewModel::confirmDowngradePrompt,
        dismissDowngradePrompt = viewModel::dismissDowngradePrompt,
        stopCast = { viewModel.cast.stop() },
        cycleOrientationLock = viewModel.playbackExtras::cycleOrientationLock,
    ),
)

internal fun playerGestureActions(viewModel: PlayerViewModel) = PlayerGestureActions(
    currentPositionMs = viewModel::currentPlaybackPositionMs,
    seekByConfiguredStep = viewModel::seekByConfiguredStep,
    startTemporarySpeed = viewModel::startTemporarySpeed,
    updateTemporarySpeed = viewModel::updateTemporarySpeed,
    lockTemporarySpeed = viewModel::lockTemporarySpeed,
    stopTemporarySpeed = viewModel::stopTemporarySpeed,
    requestSeekPreviewFrame = viewModel::requestSeekPreviewFrame,
    clearSeekPreviewFrame = viewModel::clearSeekPreviewFrame,
    seekTo = viewModel::seekTo,
)

internal fun playerTabletopActions(viewModel: PlayerViewModel) = PlayerTabletopActions(
    progressStateFlow = viewModel.progressState,
    togglePlayPause = viewModel::togglePlayPause,
    seekByConfiguredStep = viewModel::seekByConfiguredStep,
    requestSeekPreviewFrame = viewModel::requestSeekPreviewFrame,
    clearSeekPreviewFrame = viewModel::clearSeekPreviewFrame,
    seekTo = viewModel::seekTo,
    currentPlaybackPositionMs = viewModel::currentPlaybackPositionMs,
    jumpToTimeBookmark = viewModel::jumpToTimeBookmark,
    executeSkipPrompt = viewModel::executeSkipPrompt,
)
