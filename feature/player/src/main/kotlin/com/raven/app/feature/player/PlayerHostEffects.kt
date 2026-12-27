package com.raven.app.feature.player

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeAutoOpenGate
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

@Composable
internal fun PlayerHostEffects(
    sideEffects: Flow<PlayerSideEffect>,
    pendingQueueNavigation: Flow<PlayerQueueNavigation?>,
    deliverQueueNavigation: (Long, (PlayerSideEffect.QueueNavigation) -> Unit) -> Unit,
    activeLaunchArgs: Flow<PlayerLaunchArgs?>,
    runForegroundTicker: suspend () -> Unit,
    setFullscreenState: (Boolean) -> Unit,
    navigator: PlayerNavigator,
    isInPipMode: Boolean,
    snackbarHostState: SnackbarHostState,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPipState by rememberUpdatedState(isInPipMode)
    val currentTicker by rememberUpdatedState(runForegroundTicker)
    // Lifecycle-aware foreground polling (ZERO background idle polling!)
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            currentTicker()
        }
    }

    LaunchedEffect(lifecycleOwner, pendingQueueNavigation, navigator) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            pendingQueueNavigation.collect { request ->
                if (request != null) deliverQueueNavigation(request.id, navigator::openQueuedMedia)
            }
        }
    }

    LaunchedEffect(lifecycleOwner, activeLaunchArgs, navigator) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            activeLaunchArgs.filterNotNull().collect(navigator::onActiveMediaChanged)
        }
    }

    // Collect one-shot ViewModel side effects (launch snackbars asynchronously so they never stall navigation)
    LaunchedEffect(sideEffects, navigator) {
        var snackbarJob: Job? = null
        sideEffects.collect { effect ->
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
                        setFullscreenState(true)
                        navigator.requestFullscreen(landscape = effect.landscape)
                    }
                }
                is PlayerSideEffect.QueueNavigation -> Unit
                PlayerSideEffect.CloseAfterRemoval -> navigator.onClose()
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
    setActiveSheetOpen: (Boolean) -> Unit,
    setFullscreenState: (Boolean) -> Unit,
    stopTemporarySpeed: () -> Unit,
    clearSeekPreviewFrame: () -> Unit,
    retryLoad: () -> Unit,
    clearNotice: () -> Unit,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    zoom: PlayerViewportState,
    isFullscreen: Boolean?,
    isInPipMode: Boolean,
    navigator: PlayerNavigator,
    onInteractiveOverlayChanged: (Boolean) -> Unit,
    isTabletopPosture: Boolean = false,
) {
    val currentOverlayCallback by rememberUpdatedState(onInteractiveOverlayChanged)
    LaunchedEffect(overlay.activeSheet) {
        setActiveSheetOpen(overlay.activeSheet != null)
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
            setFullscreenState(isFullscreen)
        }
    }

    // Close sheets & transient HUD when entering Picture-in-Picture mode
    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            overlay.activeSheet = null
            overlay.controlsVisible = false
            overlay.gestureHudState = PlayerGestureHudState.Hidden
            stopTemporarySpeed()
            clearSeekPreviewFrame()
        }
    }
    PlayerChallengeAutoOpen(
        siteId = uiState.siteId,
        challengeRequired = uiState.local.challengeRequired,
        onOpen = { navigator.openSiteChallenge(it, uiState.url) },
    )
    PlayerChallengeAutoRetry(
        siteId = uiState.siteId,
        challengeRequired = uiState.local.challengeRequired,
        onRetry = retryLoad,
    )
    PlayerOverlayTimers(clearNotice, uiState, overlay, isInPipMode, isTabletopPosture)
}

/**
 * Opens the visible verification page once when a challenge blocks playback and no session exists.
 *
 * It never solves a challenge: the real page completes it, the verification activity stores the
 * clearance, and [PlayerChallengeAutoRetry] reloads the stream afterwards.
 */
@Composable
internal fun PlayerChallengeAutoOpen(
    siteId: SiteId?,
    challengeRequired: Boolean,
    onOpen: (SiteId) -> Unit,
    sessionStore: SiteSessionStore? = GlobalContext.getOrNull()?.getOrNull(),
    gate: ChallengeAutoOpenGate = ChallengeAutoOpenGate.shared,
) {
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(siteId, challengeRequired, sessionStore, gate) {
        val id = siteId ?: return@LaunchedEffect
        if (!challengeRequired || sessionStore == null) return@LaunchedEffect
        if (sessionStore.getChallengeSession(id)?.isValid() == true) return@LaunchedEffect
        if (!gate.tryAcquire(id, System.currentTimeMillis())) return@LaunchedEffect
        open(id)
    }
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
