package com.raven.app

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.RavenBloubLoadingIndicator
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.media.reader.clearIncognitoCache
import com.raven.app.core.model.RavenRoute
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.RavenPrivacyGate
import com.raven.app.feature.settings.StartupUpdateDialog
import kotlinx.coroutines.launch

@Composable
internal fun MainActivity.MainContent() {
    if (com.raven.app.v2.AndroidRavenV2Runtime.shouldUseV2Shell(intent)) {
        com.raven.app.v2.RavenV2AndroidHost(
            runtime = v2Runtime,
            onOpenSiteAuth = { siteId -> launchWebViewAuth(siteId) },
        )
        return
    }
    val loadedSettings by preferencesRepository.settings.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val appSettings = loadedSettings ?: AppSettings()
    val unreadCountFlow = remember(subscriptionRepository) { subscriptionRepository.observeUnreadCount() }
    val unreadCount by unreadCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val lockState by appLockCoordinator.state.collectAsStateWithLifecycle()
    val safeCoverMode = lockState.safeCoverMode || lockState.isDecoySession
    val hostSnackbarState = rememberHostSnackbar(hostNotices)
    val privateSession by privateLibrary.session.collectAsState()
    SecureHostWindow(loadedSettings?.privacyScreenSecure, privateSession.unlocked)
    RavenHostTheme(appSettings, safeCoverMode) {
        RavenPrivacyGate(
            coordinator = appLockCoordinator,
            onBiometricClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && biometrics.canOfferBiometricUnlock()) {
                { biometrics.triggerBiometricUnlock() }
            } else null,
        ) {
            val startup by sites.state.collectAsStateWithLifecycle()
            if (!lockState.isDecoySession && startup.pending) {
                SiteSetup(startup, onRetry = { sites.retry() }, onOffline = { sites.offline() })
                return@RavenPrivacyGate
            }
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
    val navController = rememberNavController()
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
        navController = navController,
        hostSnackbarState = hostSnackbarState,
    )
    if (!decoy && appSettings.autoUpdateCheck && requests.pendingSharedLink == null) {
        StartupUpdatePrompt(navController)
    }
}

@Composable
private fun MainActivity.StartupUpdatePrompt(navController: NavHostController) {
    val pending by startupUpdates.state.collectAsStateWithLifecycle()
    val state = pending ?: return
    val entry by navController.currentBackStackEntryAsState()
    if (entry?.destination?.hasRoute<RavenRoute.Settings>() != false) return
    if (state.update.readyApk != null) {
        LaunchedEffect(state.update.readyApk) {
            lifecycle.withResumed {
                if (appLockCoordinator.state.value.allowsOwnerAccess) {
                    startupUpdates.takePendingInstall()?.let(::openAppUpdateInstaller)
                }
            }
        }
        return
    }
    StartupUpdateDialog(
        state = state,
        onDownload = startupUpdates::downloadAndInstall,
        onRetryHistory = startupUpdates::loadHistory,
        onDismiss = startupUpdates::dismiss,
    )
}

@Composable
internal fun SiteSetup(state: SiteStartup, onRetry: () -> Unit, onOffline: () -> Unit) {
    if (state == SiteStartup.FAILED) {
        RavenErrorState(
            title = "站点插件暂时无法加载",
            message = "首次使用需要联网下载并校验插件。请检查网络后重试，或先查看离线内容。",
            onRetry = onRetry,
            secondaryActionLabel = "打开离线片库",
            onSecondaryActionClick = onOffline,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        RavenBloubLoadingIndicator()
        Text("正在准备站点插件…")
    }
}
