package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.rememberTouchExplorationEnabled
import com.raven.app.core.designsystem.state.RavenPlayerPosture
import com.raven.app.core.designsystem.state.shouldAutoHidePlayerControls
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

private const val CONTROLS_AUTO_HIDE_MS: Long = 4_500L
private const val UNLOCK_PILL_AUTO_HIDE_MS: Long = 3_000L
private const val NOTICE_AUTO_DISMISS_MS: Long = 3_500L

@Composable
internal fun PlayerHostEffects(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    isInPipMode: Boolean,
    snackbarHostState: SnackbarHostState,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPipState by rememberUpdatedState(isInPipMode)
    // Lifecycle-aware foreground polling (ZERO background idle polling!)
    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.runForegroundTicker()
        }
    }

    LaunchedEffect(lifecycleOwner, viewModel, navigator) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.pendingQueueNavigation.collect { request ->
                if (request != null) viewModel.deliverQueueNavigation(request.id, navigator::openQueuedMedia)
            }
        }
    }

    LaunchedEffect(lifecycleOwner, viewModel, navigator) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.activeLaunchArgs.filterNotNull().collect(navigator::onActiveMediaChanged)
        }
    }

    // Collect one-shot ViewModel side effects (launch snackbars asynchronously so they never stall navigation)
    LaunchedEffect(viewModel, navigator) {
        var snackbarJob: Job? = null
        viewModel.sideEffects.collect { effect ->
            when (effect) {
                is PlayerSideEffect.ShowMessage -> {
                    snackbarJob?.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarJob = launch {
                        snackbarHostState.showSnackbar(
                            message = effect.message,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
                is PlayerSideEffect.RequestAutoFullscreen -> {
                    if (!currentPipState && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        viewModel.setFullscreenState(true)
                        navigator.requestFullscreen(landscape = effect.landscape)
                    }
                }
                is PlayerSideEffect.QueueNavigation -> Unit
                PlayerSideEffect.SuppressAutoPipOnce -> {
                    navigator.suppressAutoPipAndBackgroundOnce()
                }
            }
        }
    }
}

private fun PlayerNavigator.openQueuedMedia(effect: PlayerSideEffect.QueueNavigation) {
    when (effect) {
        is PlayerSideEffect.OpenAudioFromQueue -> openAudioFromQueue(effect.item, effect.queueToken)
        is PlayerSideEffect.OpenGalleryFromQueue -> openGallery(
            siteId = effect.item.siteId,
            mediaId = effect.item.id,
            url = effect.item.url,
            offlineOnly = effect.offlineOnly,
            queueToken = effect.queueToken,
        )
    }
}

@Composable
internal fun PlayerOverlayEffects(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    isFullscreen: Boolean?,
    isInPipMode: Boolean,
    onInteractiveOverlayChanged: (Boolean) -> Unit,
    isTabletopPosture: Boolean = false,
) {
    val currentOverlayCallback by rememberUpdatedState(onInteractiveOverlayChanged)
    LaunchedEffect(overlay.activeSheet) {
        viewModel.setActiveSheetOpen(overlay.activeSheet != null)
    }

    LaunchedEffect(overlay.controlsVisible, overlay.activeSheet, overlay.isScrubbing, overlay.gestureHudState) {
        currentOverlayCallback(
            overlay.controlsVisible ||
                overlay.activeSheet != null ||
                overlay.isScrubbing ||
                overlay.gestureHudState !is PlayerGestureHudState.Hidden,
        )
    }
    LaunchedEffect(uiState.siteId, uiState.mediaId) {
        overlay.activeSheet = null
    }

    LaunchedEffect(uiState.siteId, uiState.mediaId, isInPipMode) {
        zoom.zoomSnapJob?.cancel()
        zoom.zoomScale = 1f
        zoom.panOffset = Offset.Zero
    }

    // Keep ViewModel fullscreen state synchronized when host controls it explicitly
    LaunchedEffect(isFullscreen) {
        if (isFullscreen != null) {
            viewModel.setFullscreenState(isFullscreen)
        }
    }

    // Close sheets & transient HUD when entering Picture-in-Picture mode
    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            overlay.activeSheet = null
            overlay.controlsVisible = false
            overlay.gestureHudState = PlayerGestureHudState.Hidden
            viewModel.stopTemporarySpeed()
            viewModel.clearSeekPreviewFrame()
        }
    }
    PlayerChallengeAutoRetry(
        siteId = uiState.siteId,
        challengeRequired = uiState.challengeRequired,
        onRetry = { viewModel.retryLoad() },
    )
    PlayerOverlayTimers(viewModel, uiState, overlay, isInPipMode, isTabletopPosture)
}

@OptIn(FlowPreview::class)
@Composable
internal fun PlayerChallengeAutoRetry(
    siteId: SiteId?,
    challengeRequired: Boolean,
    onRetry: () -> Unit,
    sessionStore: SiteSessionStore? = GlobalContext.getOrNull()?.getOrNull(),
) {
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(siteId, challengeRequired, sessionStore) {
        if (siteId == null || !challengeRequired || sessionStore == null) return@LaunchedEffect
        sessionStore.challengeEpochFlow(siteId)
            .drop(1)
            .debounce(250L)
            .collect { retry() }
    }
}

@Composable
internal fun PlayerOverlayTimers(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    isInPipMode: Boolean,
    isTabletopPosture: Boolean = false,
) {
    val touchExplorationEnabled = rememberTouchExplorationEnabled()
    val posture = when {
        isInPipMode -> RavenPlayerPosture.PIP
        isTabletopPosture -> RavenPlayerPosture.TABLETOP
        uiState.isFullscreen -> RavenPlayerPosture.FULLSCREEN
        else -> RavenPlayerPosture.PORTRAIT
    }
    val allowAutoHide = !touchExplorationEnabled && (
        shouldAutoHidePlayerControls(posture, touchExplorationEnabled) ||
            posture == RavenPlayerPosture.PORTRAIT
        )

    // Auto-hide controls after 4.5s while playing (disabled when TalkBack is active)
    LaunchedEffect(
        overlay.controlsVisible,
        uiState.isPlaying,
        overlay.activeSheet,
        overlay.isScrubbing,
        isInPipMode,
        uiState.isLocked,
        allowAutoHide,
    ) {
        if (allowAutoHide &&
            overlay.controlsVisible &&
            uiState.isPlaying &&
            overlay.activeSheet == null &&
            !overlay.isScrubbing &&
            !isInPipMode &&
            !uiState.isLocked
        ) {
            delay(CONTROLS_AUTO_HIDE_MS)
            overlay.controlsVisible = false
        }
    }

    // Auto-fade lock unlock pill after 3s (tapping surface reveals it again)
    LaunchedEffect(uiState.isLocked, overlay.unlockPillTick) {
        if (uiState.isLocked) {
            overlay.unlockPillVisible = true
            delay(UNLOCK_PILL_AUTO_HIDE_MS)
            overlay.unlockPillVisible = false
        } else {
            overlay.unlockPillVisible = true
        }
    }

    // Auto-dismiss transient surface notices (refresh / resume / loop)
    LaunchedEffect(uiState.noticeMessage) {
        if (!uiState.noticeMessage.isNullOrBlank()) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }
}
