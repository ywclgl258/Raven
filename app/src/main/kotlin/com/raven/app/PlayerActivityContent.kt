package com.raven.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.captionBarPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.ravenSafeWindowFrame
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.feature.player.VideoPlayerScreen
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.RavenPrivacyGate

@Composable
internal fun PlayerActivity.PlayerContent() {
    val loadedSettings by preferencesRepository.settings.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val appSettings = loadedSettings ?: AppSettings()
    latestAppSettings = appSettings
    val lockState by appLockCoordinator.state.collectAsStateWithLifecycle()
    val safeCoverMode = lockState.safeCoverMode || lockState.isDecoySession
    latestSafeCoverMode = safeCoverMode
    val visibility by remember { privateLibrary.observe() }
        .collectAsState(initial = privateLibrary.snapshot())
    val privateSession by privateLibrary.session.collectAsState()
    val hostSnackbarState = rememberHostSnackbar(hostNotices)
    val target = deferredLaunchArgs ?: activeLaunchArgs ?: initialLaunchArgs
    val canShowPlayback = target != null && visibility?.allowsMedia(target.siteId, target.mediaId) == true
    LaunchedEffect(visibility, canShowPlayback) {
        if (visibility != null && !canShowPlayback) {
            if (hasPlayer) playerViewModel.pause()
            finish()
        }
    }
    LaunchedEffect(lockState.isLocked) {
        if (lockState.isLocked && hasPlayer) {
            playerViewModel.pause()
            window.keepMediaScreenOn(false)
            updatePipParams()
            // The privacy gate removes PlaybackContent and its window effects when locked.
            updatePlayerWindowColorMode()
            updatePlayerRefreshRate()
            if (isInPipMode) {
                // PiP keeps the Activity started, so the lock gate never renders over it.
                // Close the floating video and let the normal lock screen take over.
                finish()
            }
        }
    }
    SecureHostWindow(
        loadedSettings?.privacyScreenSecure,
        privateSession.unlocked,
        lockState,
        trustedSettings = !preferenceRouter.isUsingEmergencyStore,
    )
    RavenHostTheme(appSettings, safeCoverMode, darkMediaChrome = isFullscreen || isInPipMode) {
        RavenPrivacyGate(coordinator = appLockCoordinator) {
            val startup by sites.state.collectAsStateWithLifecycle()
            if (startup.pending && target != null && !target.siteId.isLocal && !target.offlineOnly) {
                SiteSetup(startup, onRetry = { sites.retry() }, onOffline = {
                    sites.offline()
                    startActivity(android.content.Intent(this, MainActivity::class.java))
                    finish()
                })
            } else if (canShowPlayback) {
                PlaybackContent(appSettings, lockState, safeCoverMode, visibility, hostSnackbarState)
            }
        }
    }
}

@Composable
private fun PlayerActivity.PlaybackContent(
    appSettings: AppSettings,
    lockState: AppLockSessionState,
    safeCoverMode: Boolean,
    visibility: PrivateLibraryVisibility?,
    hostSnackbarState: SnackbarHostState,
) {
    val uiState by playerViewModel.structuralUiState.collectAsStateWithLifecycle()
    LaunchedEffect(deferredLaunchArgs) {
        deferredLaunchArgs?.let { args ->
            if (!privateLibrary.current().allowsMedia(args.siteId, args.mediaId)) return@LaunchedEffect
            activeLaunchArgs = args
            deferredLaunchArgs = null
            playerViewModel.open(args)
        }
    }
    LaunchedEffect(uiState.isPlaying) {
        window.keepMediaScreenOn(uiState.isPlaying)
    }

    LaunchedEffect(
        uiState.isPlaying, uiState.videoWidth, uiState.videoHeight,
        appSettings.backgroundAudioPlayback, visibility, lockState.isLocked, isInPipMode,
    ) { updatePipParams() }

    LaunchedEffect(uiState.isPlaying, isInPipMode, safeCoverMode) {
        updatePlayerWindowColorMode()
    }

    LaunchedEffect(uiState.isPlaying, isInPipMode, hasInteractiveOverlay) {
        updatePlayerRefreshRate()
    }

    val viewportModifier = when {
        isInPipMode -> Modifier
        isFullscreen -> Modifier.captionBarPadding()
        else -> Modifier.ravenSafeWindowFrame()
    }
    Box(modifier = Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
        Box(Modifier.fillMaxSize().then(viewportModifier)) {
            VideoPlayerScreen(
                viewModel = playerViewModel,
                navigator = playerNavigator,
                isInPipMode = isInPipMode,
                isFullscreen = isFullscreen,
                onVideoBoundsChanged = { bounds ->
                    latestVideoBounds = bounds
                    updatePipParams(bounds)
                },
                onInteractiveOverlayChanged = { active ->
                    hasInteractiveOverlay = active
                },
                registerKeyboardHandler = { playerKeyboardHandler = it },
            )
        }
        RavenSnackbarHost(
            hostState = hostSnackbarState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
