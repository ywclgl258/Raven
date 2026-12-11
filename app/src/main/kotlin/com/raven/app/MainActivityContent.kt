package com.raven.app

import android.os.Build
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.RavenRoute
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.RavenPrivacyGate
import kotlinx.coroutines.launch
import com.raven.app.core.media.reader.clearIncognitoCache

@Composable
internal fun MainActivity.MainContent() {
    val loadedSettings by preferencesRepository.settings.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val appSettings = loadedSettings ?: AppSettings()
    val unreadCountFlow = remember(subscriptionRepository) { subscriptionRepository.observeUnreadCount() }
    val unreadCount by unreadCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val startupUpdate by StartupUpdateNotifier.latestUpdate.collectAsStateWithLifecycle()
    val lockState by appLockCoordinator.state.collectAsStateWithLifecycle()
    val safeCoverMode = lockState.safeCoverMode || lockState.isDecoySession
    val hostSnackbarState = rememberHostSnackbar(hostNotices)
    val privateSession by privateLibrary.session.collectAsState()
    SecureHostWindow(loadedSettings?.privacyScreenSecure, privateSession.unlocked)
    LaunchedEffect(startupUpdate?.release?.tagName, lockState.isLocked, lockState.lockInitialized) {
        val available = startupUpdate ?: return@LaunchedEffect
        if (lockState.isLocked || !lockState.lockInitialized) return@LaunchedEffect
        if (!StartupUpdateNotifier.consumeToastFor(available.release.tagName)) return@LaunchedEffect
        postHostNotice(
            message = "发现新版本 ${available.release.tagName}，可在设置中查看",
            actionLabel = "查看",
            duration = SnackbarDuration.Long,
        ) {
            requests.pendingNavigationRoute = RavenRoute.Settings()
        }
    }
    RavenHostTheme(appSettings, safeCoverMode) {
        RavenPrivacyGate(
            coordinator = appLockCoordinator,
            onBiometricClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && biometrics.canOfferBiometricUnlock()) {
                { biometrics.triggerBiometricUnlock() }
            } else null,
        ) {
            HandlePrivateLaunchRequests(lockState)
            key(privateSession.revision) {
                MainNavigation(appSettings, unreadCount, safeCoverMode, lockState.isDecoySession, hostSnackbarState)
            }
        }
    }
}

@Composable
private fun MainActivity.HandlePrivateLaunchRequests(lockState: AppLockSessionState) {
    LaunchedEffect(Unit) { systemActions.resumePendingInstall() }
    LaunchedEffect(requests.pendingLauncherShortcut) {
        val shortcut = requests.pendingLauncherShortcut ?: return@LaunchedEffect
        openLauncherShortcut(shortcut)
        requests.pendingLauncherShortcut = null
    }
    LaunchedEffect(requests.pendingOpenActiveAudioWork, lockState.isDecoySession) {
        if (!requests.pendingOpenActiveAudioWork || lockState.isDecoySession) return@LaunchedEffect
        privateLibrary.current()
        val route = resolveActiveAudioWorkRoute(audioPlaybackController, appLockCoordinator.state.value, privateLibrary)
        requests.completeAudioLaunch(route)
    }
}

@Composable
private fun MainActivity.MainNavigation(
    appSettings: AppSettings,
    unreadCount: Int,
    safeCoverMode: Boolean,
    decoy: Boolean,
    hostSnackbarState: SnackbarHostState,
) {
    val toggleSafeCoverMode: () -> Unit = remember(appLockCoordinator, safeCoverMode) {
        { appLockCoordinator.setSafeCoverMode(!safeCoverMode) }
    }
    val toggleRailExtended: () -> Unit = remember(preferencesRepository, appSettings.railExtended) {
        { lifecycleScope.launch { preferencesRepository.appearance.setRailExtended(!appSettings.railExtended) } }
    }
    val exitIncognito: () -> Unit = remember(preferencesRepository, galleryPageRepository) {
        {
            lifecycleScope.launch {
                preferencesRepository.privacy.setIncognitoMode(false)
                galleryPageRepository.clearIncognitoCache()
                postHostNotice(getString(R.string.shortcut_incognito_off))
            }
        }
    }
    RavenAppShell(
        siteRegistry = siteRegistry,
        hostActions = this,
        unreadInboxCount = unreadCount,
        pending = RavenAppShellPending(
            route = requests.pendingNavigationRoute.takeUnless { decoy },
            onConsumeRoute = { requests.pendingNavigationRoute = null },
            sharedLink = requests.pendingSharedLink.takeUnless { decoy },
            onDismissSharedLink = { requests.pendingSharedLink = null },
        ),
        privateLibrary = privateLibrary,
        modes = RavenAppShellModes(
            isIncognito = appSettings.incognitoMode,
            onExitIncognito = exitIncognito,
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = toggleSafeCoverMode,
            railExtended = appSettings.railExtended,
            onToggleRailExtended = toggleRailExtended,
        ),
        navController = rememberNavController(),
        hostSnackbarState = hostSnackbarState,
    )
}
