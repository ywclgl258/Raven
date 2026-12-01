package com.raven.app

import android.Manifest
import android.app.ActivityOptions
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.download.VideoDownloadService
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.ravenImageRequestDecorator
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.reader.ReaderWindowSession
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.LauncherAppearance
import com.raven.app.feature.settings.RavenPrivacyGate
import com.raven.app.feature.settings.RavenUpdateInstaller
import com.raven.app.feature.settings.auth.SiteAuthActivity
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Primary single-top Activity hosting the entire Raven adaptive navigation shell, Type-Safe
 * 31-route [NavHost], incoming `ACTION_SEND` URL resolver sheet,
 * FileProvider sharing, APK installer handoff, and Reader window/hardware-key controls.
 */
class MainActivity : ComponentActivity(), MainActivityHostActions {

    private val siteRegistry: SiteRegistry by inject()
    private val historyRepository: HistoryRepository by inject()
    private val preferencesRepository: PreferencesRepository by inject()
    private val subscriptionRepository: SubscriptionRepository by inject()
    private val appLockCoordinator: AppLockSessionCoordinator by inject()
    private val privateLibrary: PrivateLibraryAccess by inject()
    private val galleryPageRepository: GalleryPageRepository by inject()
    private val launcherAppearance: LauncherAppearance by inject()
    private val audioPlaybackController: AudioPlaybackController by inject()

    private val pendingStateStorage by lazy { PendingHostStateStorage(cacheDir) }
    private var pendingNavigationRoute by mutableStateOf<RavenRoute?>(null)
    private var pendingSharedLink by mutableStateOf<SharedLinkPrompt?>(null)
    private var pendingLauncherShortcut by mutableStateOf<LauncherShortcut?>(null)
    private var pendingOpenActiveAudioWork by mutableStateOf(false)
    private val hostNotices = MutableSharedFlow<HostNotice>(extraBufferCapacity = 8)

    private var pendingInstallApk: File? = null
    private var biometricCancelSignal: CancellationSignal? = null

    private var volumeKeyHandler: ((up: Boolean, isLongPress: Boolean) -> Boolean)? = null
    private var volumeKeyConsumedDown: Boolean = false
    private var volumeLongPressTriggered: Boolean = false
    private var readerKeyboardHandler: ((KeyEvent) -> Boolean)? = null
    private val readerWindowController = ReaderWindowHostController(
        applySystemBarsVisible = ::setSystemBarsVisible,
        applyReaderBrightness = ::setReaderBrightness,
        applyKeepScreenOn = ::setKeepScreenOn,
        applyVolumeKeyHandler = ::registerVolumeKeyHandler,
    )

    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (RavenUpdateInstaller.canRequestPackageInstalls(this)) {
            resumePendingInstall()
        } else {
            pendingInstallApk = null
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Permission status is checked directly before posting notifications */ }

    override val fileProviderAuthority: String
        get() = "$packageName.fileprovider"

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        val restoredState = savedInstanceState?.takeUnless {
            it.getBoolean(STATE_PRIVATE_SESSION) && !privateLibrary.session.value.unlocked
        }
        super.onCreate(restoredState)
        WindowExperienceController.installNativeSplashExitTransition(this)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
        (application as RavenApplication).observeFirstFrame(window.decorView)
        pendingInstallApk = savedInstanceState?.getString(STATE_INSTALL_APK)?.let(::File)
        pendingLauncherShortcut = savedInstanceState?.getString(STATE_LAUNCHER_SHORTCUT)?.let { name ->
            LauncherShortcut.entries.find { it.name == name }
        }
        if (savedInstanceState?.getBoolean(STATE_OPEN_UPDATE_INBOX) == true) {
            pendingNavigationRoute = RavenRoute.GlobalInbox
        }
        pendingStateStorage.read(savedInstanceState)?.let { pending ->
            pendingNavigationRoute = pending.route ?: pendingNavigationRoute
            pendingOpenActiveAudioWork = pending.openActiveAudio
            pendingSharedLink = pending.sharedText?.let(siteRegistry::sharedLinkPrompt)
        }
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        lifecycle.addObserver(
            RefreshRateEnvironmentObserver(this) {
                DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
            },
        )

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
            requestNotificationPermissionIfNeeded()
        }

        setContent {
            val loadedSettings by preferencesRepository.settings.collectAsStateWithLifecycle(
                initialValue = null,
            )
            val appSettings = loadedSettings ?: AppSettings()
            val unreadCount by subscriptionRepository.observeUnreadCount().collectAsStateWithLifecycle(
                initialValue = 0,
            )
            val startupUpdate by StartupUpdateNotifier.latestUpdate.collectAsStateWithLifecycle()
            val lockState by appLockCoordinator.state.collectAsStateWithLifecycle()
            val safeCoverMode = lockState.safeCoverMode || lockState.isDecoySession
            val hostSnackbarState = remember { SnackbarHostState() }

            LaunchedEffect(Unit) {
                hostNotices.collect { notice ->
                    hostSnackbarState.currentSnackbarData?.dismiss()
                    val result = hostSnackbarState.showSnackbar(
                        message = notice.message,
                        actionLabel = notice.actionLabel,
                        duration = notice.duration,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        notice.onAction?.invoke()
                    }
                }
            }

            LaunchedEffect(startupUpdate?.release?.tagName, lockState.isLocked, lockState.lockInitialized) {
                val available = startupUpdate ?: return@LaunchedEffect
                if (lockState.isLocked || !lockState.lockInitialized) return@LaunchedEffect
                if (!StartupUpdateNotifier.consumeToastFor(available.release.tagName)) return@LaunchedEffect
                postHostNotice(
                    message = "发现新版本 ${available.release.tagName}，可在设置中查看",
                    actionLabel = "查看",
                    duration = SnackbarDuration.Long,
                ) {
                    pendingNavigationRoute = RavenRoute.Settings()
                }
            }

            val privateSession by privateLibrary.session.collectAsState()
            LaunchedEffect(loadedSettings?.privacyScreenSecure, privateSession.unlocked) {
                if (loadedSettings?.privacyScreenSecure != false || privateSession.unlocked) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            val toggleSafeCoverMode: () -> Unit = remember(appLockCoordinator, safeCoverMode) {
                { appLockCoordinator.setSafeCoverMode(!safeCoverMode) }
            }
            val exitIncognito: () -> Unit = remember(preferencesRepository, galleryPageRepository) {
                {
                    lifecycleScope.launch {
                        preferencesRepository.setIncognitoMode(false)
                        galleryPageRepository.clearIncognitoCache()
                        postHostNotice(getString(R.string.shortcut_incognito_off))
                    }
                }
            }

            RavenTheme(
                reduceTransparency = appSettings.reduceTransparency,
                uiSoundEffectsEnabled = appSettings.uiSoundEffectsEnabled,
                safeCoverMode = safeCoverMode,
            ) {
                CompositionLocalProvider(
                    LocalRavenImageRequestDecorator provides ::ravenImageRequestDecorator,
                    LocalSafeCoverMode provides safeCoverMode,
                ) {
                    RavenPrivacyGate(
                        coordinator = appLockCoordinator,
                        onBiometricClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && canOfferBiometricUnlock()) {
                            { triggerBiometricUnlock() }
                        } else null,
                    ) {
                        LaunchedEffect(Unit) { resumePendingInstall() }
                        LaunchedEffect(pendingLauncherShortcut) {
                            val shortcut = pendingLauncherShortcut ?: return@LaunchedEffect
                            openLauncherShortcut(shortcut)
                            pendingLauncherShortcut = null
                        }
                        LaunchedEffect(pendingOpenActiveAudioWork, lockState.isDecoySession) {
                            if (!pendingOpenActiveAudioWork || lockState.isDecoySession) return@LaunchedEffect
                            privateLibrary.current()
                            pendingOpenActiveAudioWork = false
                            resolveActiveAudioWorkRoute(audioPlaybackController, appLockCoordinator.state.value, privateLibrary)
                                ?.let { pendingNavigationRoute = it }
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            key(privateSession.revision) {
                                RavenAppShell(
                                    siteRegistry = siteRegistry,
                                    hostActions = this@MainActivity,
                                    unreadInboxCount = unreadCount,
                                    isIncognito = appSettings.incognitoMode,
                                    onExitIncognito = exitIncognito,
                                    safeCoverMode = safeCoverMode,
                                    onToggleSafeCoverMode = toggleSafeCoverMode,
                                    navController = rememberNavController(),
                                    pendingNavigationRoute = pendingNavigationRoute.takeUnless { lockState.isDecoySession },
                                    onConsumeNavigationRoute = { pendingNavigationRoute = null },
                                    pendingSharedLink = pendingSharedLink.takeUnless { lockState.isDecoySession },
                                    onDismissSharedLink = { pendingSharedLink = null },
                                    privateLibrary = privateLibrary,
                                )
                            }
                            RavenHostSnackbarHost(
                                hostState = hostSnackbarState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val privateSession = privateLibrary.session.value
        outState.putBoolean(STATE_PRIVATE_SESSION, privateSession.unlocked || privateSession.revision > 0)
        outState.putString(STATE_INSTALL_APK, pendingInstallApk?.absolutePath)
        outState.putString(STATE_LAUNCHER_SHORTCUT, pendingLauncherShortcut?.name)
        outState.putBoolean(STATE_OPEN_UPDATE_INBOX, pendingNavigationRoute == RavenRoute.GlobalInbox)
        val pending = PendingHostState(pendingNavigationRoute, pendingSharedLink?.rawText, pendingOpenActiveAudioWork)
        pendingStateStorage.write(outState, pending)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
        resumePendingInstall()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.STANDARD_UI)
    }

    override fun onStop() {
        biometricCancelSignal?.cancel()
        biometricCancelSignal = null
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) pendingStateStorage.discard()
        super.onDestroy()
    }

    private fun postHostNotice(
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

    private fun resumePendingInstall() {
        val apk = pendingInstallApk ?: return
        val lock = appLockCoordinator.state.value
        if (lock.lockInitialized && !lock.isLocked && RavenUpdateInstaller.canRequestPackageInstalls(this)) {
            pendingInstallApk = null
            if (apk.isFile) startApkInstaller(apk)
        }
    }

    private fun canOfferBiometricUnlock(): Boolean {
        val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getSystemService(BiometricManager::class.java)
        } else {
            null
        }
        val result = when {
            manager == null -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val mask = BiometricAuthPolicy.resolvePromptPolicy(Build.VERSION.SDK_INT).allowedAuthenticatorsMask
                    ?: BiometricAuthPolicy.ALLOWED_BIOMETRIC_AUTHENTICATORS
                manager.canAuthenticate(mask)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                @Suppress("DEPRECATION")
                manager.canAuthenticate()
            }
            else -> null
        }
        return BiometricAuthPolicy.canOfferBiometric(
            sdkInt = Build.VERSION.SDK_INT,
            managerAvailable = manager != null,
            canAuthenticateResult = result,
        )
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun triggerBiometricUnlock() {
        biometricCancelSignal?.cancel()
        val signal = CancellationSignal()
        biometricCancelSignal = signal
        val activeAlias = launcherAppearance.activeAlias.value
        val aliasLabel = runCatching { launcherAppearance.label(activeAlias) }.getOrNull()
        val promptPolicy = BiometricAuthPolicy.resolvePromptPolicy(Build.VERSION.SDK_INT)
        val builder = BiometricPrompt.Builder(this)
            .setTitle(resolveBiometricPromptTitle(activeAlias, aliasLabel))
            .setSubtitle("请验证生物识别以继续使用")
            .setNegativeButton("改用 PIN 密码", mainExecutor) { _, _ -> }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && promptPolicy.applyAllowedAuthenticatorsOnBuilder) {
            promptPolicy.allowedAuthenticatorsMask?.let(builder::setAllowedAuthenticators)
        }
        val prompt = builder.build()
        prompt.authenticate(
            signal,
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (biometricCancelSignal === signal) biometricCancelSignal = null
                    appLockCoordinator.onBiometricUnlocked()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (biometricCancelSignal === signal) biometricCancelSignal = null
                    if (BiometricAuthPolicy.shouldReportBiometricError(errorCode)) {
                        appLockCoordinator.onBiometricError(errString?.toString())
                    }
                }
            },
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        LauncherShortcut.fromIntent(intent)?.let { shortcut ->
            pendingLauncherShortcut = shortcut
            return
        }
        if (intent.getBooleanExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, false)) {
            intent.removeExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS)
            pendingNavigationRoute = RavenRoute.Downloads()
            return
        }
        if (intent.getBooleanExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, false)) {
            intent.removeExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK)
            pendingOpenActiveAudioWork = true
            return
        }
        if (intent.action == RavenUpdateNotifications.ACTION_OPEN_INBOX) {
            intent.action = null
            pendingNavigationRoute = RavenRoute.GlobalInbox
            return
        }

        // 1. Return-from-PlayerActivity route handoff (tag / author / gallery / site account)
        val targetRoute = MainActivityIntentContract.parseNavigateRoute(intent)
        if (targetRoute != null) {
            intent.removeExtra(MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE)
            pendingNavigationRoute = targetRoute
            return
        }

        // 2. External ACTION_SEND text/plain URL sharing
        val sharedText = MainActivityIntentContract.extractSharedText(intent)
        if (!sharedText.isNullOrBlank()) {
            pendingSharedLink = siteRegistry.sharedLinkPrompt(sharedText)
        }
    }

    // ---- MainActivityHostActions ----

    override fun launchPlayer(args: PlayerLaunchArgs) {
        lifecycleScope.launch {
            if (privateLibrary.current().allowsMedia(args.siteId, args.mediaId)) {
                startPlayer(args)
            } else {
                pendingNavigationRoute = RavenRoute.Settings(section = "privacy")
            }
        }
    }

    private fun startPlayer(args: PlayerLaunchArgs) {
        val playerIntent = args.toIntent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (DisplayRefreshRateController.isSystemMotionReduced(this)) {
            startActivity(playerIntent)
        } else {
            val options = ActivityOptions.makeCustomAnimation(
                this,
                R.anim.raven_player_enter,
                R.anim.raven_host_hold,
            )
            startActivity(playerIntent, options.toBundle())
        }
    }

    override fun launchWebViewAuth(siteId: SiteId) {
        val authIntent = SiteAuthActivity.createIntent(this, siteId)
        startAuthOrChallengeActivity(authIntent)
    }

    override fun launchChallengeVerification(siteId: SiteId, targetUrl: String?) {
        val challengeIntent = SiteAuthActivity.createChallengeIntent(this, siteId, targetUrl)
        startAuthOrChallengeActivity(challengeIntent)
    }

    private fun startAuthOrChallengeActivity(intent: Intent) {
        if (DisplayRefreshRateController.isSystemMotionReduced(this)) {
            startActivity(intent)
        } else {
            val options = ActivityOptions.makeCustomAnimation(
                this,
                R.anim.raven_player_enter,
                R.anim.raven_host_hold,
            )
            startActivity(intent, options.toBundle())
        }
    }

    override fun setSystemBarsVisible(visible: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun setReaderBrightness(value: Float) {
        val attrs = window.attributes
        attrs.screenBrightness = if (value < 0f) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            value.coerceIn(0.01f, 1.0f)
        }
        window.attributes = attrs
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun registerReaderKeyboardHandler(handler: (KeyEvent) -> Boolean): () -> Unit {
        readerKeyboardHandler = handler
        return { if (readerKeyboardHandler === handler) readerKeyboardHandler = null }
    }

    override fun registerVolumeKeyHandler(
        handler: ((up: Boolean, isLongPress: Boolean) -> Boolean)?,
    ) {
        volumeKeyHandler = handler
        if (handler == null) {
            volumeKeyConsumedDown = false
            volumeLongPressTriggered = false
        }
    }

    override fun acquireReaderWindowSession(sessionToken: String): ReaderWindowSession =
        readerWindowController.acquireSession(sessionToken)

    override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) {
        if (uris.isEmpty()) return
        val resolvedMime = mimeType.ifBlank { "image/*" }
        val shareIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = resolvedMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = resolvedMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }.apply {
            if (subject.isNotBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, subject)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val clip = ClipData.newUri(contentResolver, subject.ifBlank { "分享" }, uris.first())
            for (index in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[index]))
            }
            clipData = clip
        }

        runCatching {
            startActivity(Intent.createChooser(shareIntent, subject.ifBlank { "分享" }))
        }.onFailure {
            postHostNotice("未找到可用的分享应用")
        }
    }

    override fun openAppUpdateInstaller(apkFile: File) {
        if (!apkFile.isFile) {
            postHostNotice("未找到已校验的安装包文件")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !RavenUpdateInstaller.canRequestPackageInstalls(this)
        ) {
            pendingInstallApk = apkFile
            runCatching {
                unknownSourcesLauncher.launch(
                    RavenUpdateInstaller.unknownSourcesPermissionIntent(this),
                )
            }.onFailure {
                pendingInstallApk = null
                postHostNotice("无法打开安装未知应用权限页面")
            }
            return
        }
        startApkInstaller(apkFile)
    }

    private fun startApkInstaller(apkFile: File) {
        runCatching {
            startActivity(RavenUpdateInstaller.createInstallIntent(this, apkFile))
        }.onFailure {
            postHostNotice("无法启动系统安装程序")
        }
    }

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

    private suspend fun openLauncherShortcut(shortcut: LauncherShortcut) {
        when (shortcut) {
            LauncherShortcut.SEARCH -> pendingNavigationRoute = RavenRoute.Search(crossSite = true)
            LauncherShortcut.DOWNLOADS -> pendingNavigationRoute = RavenRoute.Downloads()
            LauncherShortcut.INCOGNITO -> {
                val enabled = !preferencesRepository.settings.first().incognitoMode
                preferencesRepository.setIncognitoMode(enabled)
                if (!enabled) {
                    galleryPageRepository.clearIncognitoCache()
                }
                val message = if (enabled) R.string.shortcut_incognito_on else R.string.shortcut_incognito_off
                postHostNotice(getString(message))
            }
            LauncherShortcut.CONTINUE_LATEST -> {
                when (val target = historyRepository.observeShortcutHistory(siteRegistry).first()) {
                    is ShortcutHistoryTarget.Audio -> {
                        val progress = target.progress
                        pendingNavigationRoute = RavenRoute.AudioWork(
                            progress.siteId.value, progress.mediaId, progress.url, progress.title, progress.coverUrl,
                        )
                    }
                    is ShortcutHistoryTarget.Video -> {
                        val progress = target.progress
                        launchPlayer(
                            PlayerLaunchArgs(
                                siteId = progress.siteId,
                                mediaId = progress.mediaId,
                                url = progress.url,
                                title = progress.title,
                                coverUrl = progress.coverUrl,
                                offlineOnly = progress.siteId.isLocal,
                            ),
                        )
                    }
                    is ShortcutHistoryTarget.Gallery -> {
                        val progress = target.progress
                        pendingNavigationRoute = RavenRoute.Reader(
                            siteId = progress.siteId.value,
                            mediaId = progress.mediaId,
                            url = progress.url,
                            startPage = progress.currentPage.coerceAtLeast(1),
                            offlineOnly = progress.siteId.isLocal,
                            parent = progress.seriesId?.let { seriesId ->
                                RavenRoute.ReaderParent(seriesId, progress.seriesTitle.orEmpty(), progress.seriesUrl.orEmpty())
                            },
                        )
                    }
                    null -> pendingNavigationRoute = RavenRoute.History
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (readerKeyboardHandler?.invoke(event) == true) return true
        val handler = volumeKeyHandler
        if (handler != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val isUp = keyCode == KeyEvent.KEYCODE_VOLUME_UP
            if (event.repeatCount == 0) {
                volumeLongPressTriggered = false
                volumeKeyConsumedDown = handler(isUp, false)
                if (volumeKeyConsumedDown) return true
            } else if (volumeKeyConsumedDown) {
                if (!volumeLongPressTriggered && (event.isLongPress || event.repeatCount >= 1)) {
                    volumeLongPressTriggered = handler(isUp, true)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (readerKeyboardHandler?.invoke(event) == true) return true
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            volumeKeyConsumedDown
        ) {
            volumeKeyConsumedDown = false
            volumeLongPressTriggered = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private companion object {
        const val STATE_PRIVATE_SESSION = "private_session_open"
        const val STATE_INSTALL_APK = "pending_install_apk"
        const val STATE_OPEN_UPDATE_INBOX = "pending_open_update_inbox"
        const val STATE_LAUNCHER_SHORTCUT = "pending_launcher_shortcut"
    }
}

private fun SiteRegistry.sharedLinkPrompt(text: String): SharedLinkPrompt {
    val matched = resolveLinkFromText(text)
    return SharedLinkPrompt(rawText = text, plugin = matched?.first, resolved = matched?.second)
}
