package com.raven.app

import android.Manifest
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.LauncherAppearance
import com.raven.app.feature.settings.StartupUpdateController
import com.raven.app.feature.settings.auth.GalleryUnlockActivity
import com.raven.app.feature.settings.auth.SiteAuthActivity
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity(), MainActivityHostActions {

    private val startupWait by lazy { !(application as RavenApplication).runtimeReady }
    internal val preferenceRouter: SwitchablePreferencesDataStore by inject()
    internal val settingsDataStore: SettingsDataStore by inject()
    internal val sites: SiteBootstrap by inject()
    internal val siteRegistry: SiteRegistry by inject()
    internal val historyRepository: HistoryRepository by inject()
    internal val preferencesRepository: PreferencesRepository by inject()
    internal val subscriptionRepository: SubscriptionRepository by inject()
    internal val appLockCoordinator: AppLockSessionCoordinator by inject()
    internal val startupUpdates: StartupUpdateController by inject()
    internal val privateLibrary: PrivateLibraryAccess by inject()
    internal val galleryPageRepository: GalleryPageRepository by inject()
    private val launcherAppearance: LauncherAppearance by inject()
    internal val audioPlaybackController: AudioPlaybackController by inject()

    private val dispatchers: AppDispatchers by inject()

    internal val requests by viewModels<MainLaunchRequests>()
    internal val hostNotices = MutableSharedFlow<HostNotice>(extraBufferCapacity = 8)
    private val readerWindow by lazy { MainReaderWindow(window) }
    internal val biometrics by lazy { MainBiometricUnlock(this, launcherAppearance, appLockCoordinator) }
    internal val systemActions = MainSystemActions(this, { appLockCoordinator.state.value }, { postHostNotice(it) })

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Permission status is checked directly before posting notifications */ }

    override val fileProviderAuthority: String
        get() = "$packageName.fileprovider"

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (startupWait) {
            super.onCreate(null)
            showStartupWait((application as RavenApplication).startup)
            return
        }
        // A waiting page has never handled the launch intent or shown the permission request.
        val launchState = savedInstanceState?.takeUnless { it.getBoolean(STATE_STARTUP_WAIT) }
        val restoredState = launchState?.takeUnless {
            it.getBoolean(STATE_PRIVATE_SESSION) && !privateLibrary.session.value.unlocked
        }
        super.onCreate(restoredState)
        window.enableRavenEdgeToEdge()
        WindowExperienceController.installNativeSplashExitTransition(this)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
        (application as RavenApplication).observeFirstFrame(window.decorView)
        systemActions.pendingInstallApk = launchState?.getString(STATE_INSTALL_APK)?.let(::File)
        lifecycleScope.launch {
            val mode = sites.awaitNavigation()
            startLaunchRequests(launchState, mode)
        }
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        lifecycle.addObserver(
            RefreshRateEnvironmentObserver(this) {
                DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
            },
        )

        if (launchState == null) {
            requestNotificationPermissionIfNeeded()
        }

        setContent { MainContent() }
    }

    private fun startLaunchRequests(savedInstanceState: Bundle?, mode: SiteStartup) {
        val started = requests.startPersistence(
            PendingHostStateStorage(cacheDir), savedInstanceState, siteRegistry, dispatchers.io,
        )
        if (started) {
            requests.pendingLauncherShortcut = savedInstanceState?.getString(STATE_LAUNCHER_SHORTCUT)?.let { name ->
                LauncherShortcut.entries.find { it.name == name }
            }
            if (savedInstanceState?.getBoolean(STATE_OPEN_UPDATE_INBOX) == true &&
                PendingHostStateStorage.copySavedState(savedInstanceState) == null
            ) {
                requests.pendingNavigationRoute = RavenRoute.GlobalInbox
            }
            if (mode == SiteStartup.OFFLINE && savedInstanceState == null) {
                requests.pendingNavigationRoute = RavenRoute.Library
            } else {
                requests.handleIncomingIntent(intent, siteRegistry, savedInstanceState)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (startupWait) {
            super.onSaveInstanceState(outState)
            outState.putBoolean(STATE_STARTUP_WAIT, true)
            return
        }
        val privateSession = privateLibrary.session.value
        outState.putBoolean(STATE_PRIVATE_SESSION, privateSession.unlocked || privateSession.revision > 0)
        outState.putString(STATE_INSTALL_APK, systemActions.pendingInstallApk?.absolutePath)
        outState.putString(STATE_LAUNCHER_SHORTCUT, requests.pendingLauncherShortcut?.name)
        outState.putBoolean(STATE_OPEN_UPDATE_INBOX, requests.pendingNavigationRoute == RavenRoute.GlobalInbox)
        requests.savePreparedState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
        if (!startupWait) systemActions.resumePendingInstall()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
    }

    override fun onStop() {
        if (!startupWait) biometrics.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        if (!startupWait && isFinishing) requests.finishPersistence()
        super.onDestroy()
    }

    internal fun postHostNotice(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.Short,
        onAction: (() -> Unit)? = null,
    ) {
        hostNotices.tryEmit(
            HostNotice(
                message = message,
                actionLabel = actionLabel,
                duration = duration,
                onAction = onAction,
            ),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (startupWait) return
        lifecycleScope.launch {
            sites.awaitNavigation()
            requests.handleIncomingIntent(intent, siteRegistry)
        }
    }

    override fun launchPlayer(args: PlayerLaunchArgs) {
        lifecycleScope.launch {
            if (privateLibrary.current().allowsMedia(args.siteId, args.mediaId)) {
                startMediaActivity(args.internalPlayerIntent(this@MainActivity).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } else {
                requests.pendingNavigationRoute = RavenRoute.Settings(section = "privacy")
            }
        }
    }

    override suspend fun launchQueuedPlayer(args: PlayerLaunchArgs): Boolean = deliverQueuedMedia(args.siteId, args.mediaId) {
        startMediaActivity(args.toIntent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    override suspend fun deliverQueuedMedia(siteId: SiteId, mediaId: String, open: () -> Unit): Boolean =
        deliverMediaWhenResumed(siteId, mediaId, open)

    override fun launchWebViewAuth(siteId: SiteId) {
        val authIntent = SiteAuthActivity.createIntent(this, siteId)
        startMediaActivity(authIntent)
    }

    override fun launchChallengeVerification(siteId: SiteId, targetUrl: String?) {
        val descriptor = siteRegistry.get(siteId)?.descriptor ?: return
        if (descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) {
            startMediaActivity(SiteAuthActivity.createChallengeIntent(this, siteId, targetUrl))
            return
        }

        val url = targetUrl?.let(UrlSanitizer::parseUriOrNull)?.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.rawUserInfo == null &&
                (it.port == -1 || it.port == 443) && it.host?.let(descriptor::matchesHost) == true
        } ?: run { postHostNotice("无法打开站点的官方 HTTPS 页面"); return }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, url.toASCIIString().toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        }.onFailure { postHostNotice("未找到可用的外部浏览器") }
    }

    override fun launchGalleryUnlock(siteId: SiteId, albumUrl: String) {
        val descriptor = siteRegistry.get(siteId)?.descriptor ?: return
        if (!descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) return
        val url = UrlSanitizer.parseUriOrNull(albumUrl)?.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.rawUserInfo == null &&
                (it.port == -1 || it.port == 443) && it.host?.let(descriptor::matchesHost) == true
        } ?: return
        startMediaActivity(GalleryUnlockActivity.createIntent(this, siteId, url.toASCIIString()))
    }
    private fun startMediaActivity(intent: Intent) {
        currentFocus?.clearFocus()
        WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        val noMotion = DisplayRefreshRateController.isSystemMotionReduced(this)
        val options = ActivityOptions.makeCustomAnimation(
            this,
            if (noMotion) R.anim.raven_window_no_motion else R.anim.raven_player_enter,
            if (noMotion) R.anim.raven_window_no_motion else R.anim.raven_host_hold,
        )
        startActivity(intent, options.toBundle())
    }

    override fun setSystemBarsVisible(visible: Boolean) = readerWindow.setSystemBarsVisible(visible)
    override fun setReaderBrightness(value: Float) = readerWindow.setReaderBrightness(value)
    override fun setKeepScreenOn(enabled: Boolean) = readerWindow.setKeepScreenOn(enabled)
    override fun registerReaderKeyboardHandler(handler: (KeyEvent) -> Boolean) = readerWindow.registerReaderKeyboardHandler(handler)
    override fun registerVolumeKeyHandler(handler: ((Boolean, Boolean) -> Boolean)?) = readerWindow.registerVolumeKeyHandler(handler)
    override fun acquireReaderWindowSession(sessionToken: String) = readerWindow.acquireReaderWindowSession(sessionToken)

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = readerWindow.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = readerWindow.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)

    override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) = systemActions.shareFiles(uris, mimeType, subject)
    override fun openAppUpdateInstaller(apkFile: File) = systemActions.openAppUpdateInstaller(apkFile)

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    private companion object {
        const val STATE_STARTUP_WAIT = "startup_wait"
        const val STATE_PRIVATE_SESSION = "private_session_open"
        const val STATE_INSTALL_APK = "pending_install_apk"
        const val STATE_OPEN_UPDATE_INBOX = "pending_open_update_inbox"
        const val STATE_LAUNCHER_SHORTCUT = "pending_launcher_shortcut"
    }
}
