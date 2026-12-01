package com.raven.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.network.ravenImageRequestDecorator
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerNavigator
import com.raven.app.feature.player.PlayerViewModel
import com.raven.app.feature.player.VideoPlayerScreen
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.PrivateSpaceCoordinator
import com.raven.app.feature.settings.RavenPrivacyGate
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

/**
 * Dedicated PiP-capable single-top video playback Activity (`ARCHITECTURE.md` §5.1).
 *
 * - Switches related and sequential-queue videos IN-PLACE via [onNewIntent] -> `viewModel.open(args)`
 *   with zero Activity task-stack accumulation.
 * - Supports API 26+ Picture-in-Picture with aspect-ratio clamping, sensor fullscreen orientation
 *   with transient immersive system bars, window brightness gestures, and clean return navigation
 *   to [MainActivity] (`FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP`).
 */
class PlayerActivity : ComponentActivity() {

    private val siteRegistry: SiteRegistry by inject()
    private val preferencesRepository: PreferencesRepository by inject()
    private val appLockCoordinator: AppLockSessionCoordinator by inject()
    private val privateLibrary: PrivateLibraryAccess by inject()
    private val privateSpace: PrivateSpaceCoordinator by inject()
    private val playbackController: PlayerSessionController by inject()
    private val audioPlaybackController: AudioPlaybackController by inject()

    private var initialLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)
    private var activeLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)
    private val playerDelegate = viewModel<PlayerViewModel> {
        parametersOf(initialLaunchArgs)
    }

    private val playerViewModel by playerDelegate
    private var deferredLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)

    private var isInPipMode by mutableStateOf(false)
    private var hasInteractiveOverlay by mutableStateOf(true)
    private var isFullscreen by mutableStateOf(false)
    private var suppressAutoPipOnce: Boolean = false
    private var suppressBackgroundAudioOnce: Boolean = false
    private var backgroundAudioHandedOff: Boolean = false
    private var documentPickerOpen: Boolean = false
    private var latestVideoBounds: android.graphics.Rect? = null
    private var latestAppSettings: AppSettings = AppSettings()
    private var latestSafeCoverMode: Boolean = false
    private var pipLockTimerJob: Job? = null
    private var playerKeyboardHandler: ((KeyEvent) -> Boolean)? = null
    private val hostNotices = MutableSharedFlow<HostNotice>(extraBufferCapacity = 4)

    private val playerNavigator: PlayerNavigator = object : PlayerNavigator {
        override fun openTagFeed(siteId: SiteId, tag: TagRef) {
            navigateBackToMain(MainActivityIntentContract.resolveTagRoute(siteRegistry, siteId, tag))
        }

        override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) {
            navigateBackToMain(MainActivityIntentContract.resolveAuthorFeedRoute(siteRegistry, siteId, author))
        }

        override fun openCrossSiteWorkSearch(siteId: SiteId, query: String) {
            navigateBackToMain(
                RavenRoute.Search(
                    initialQuery = query,
                    crossSite = true,
                    sourceSiteId = siteId.value,
                    initialMediaKind = MediaKind.VIDEO.name,
                ),
            )
        }

        override fun openExternalUrl(url: String) {
            if (!UrlSanitizer.isSafeHttpUrl(url, allowHttp = true)) {
                hostNotices.tryEmit(HostNotice("已拦截不安全的外部链接协议"))
                return
            }
            suppressAutoPipOnce = true
            suppressBackgroundAudioOnce = true
            updatePipParams()
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            }.onFailure {
                suppressAutoPipOnce = false
                suppressBackgroundAudioOnce = false
                updatePipParams()
                hostNotices.tryEmit(HostNotice("无法打开外部链接"))
            }
        }

        override fun openAudioFromQueue(item: com.raven.app.core.model.MediaItem, queueToken: String) {
            navigateBackToMain(RavenRoute.AudioWork(item.siteId.value, item.id, item.url, item.title, item.coverUrl, queueToken))
        }

        override fun openGallery(
            siteId: SiteId,
            mediaId: String,
            url: String,
            offlineOnly: Boolean,
            queueToken: String?,
        ) {
            if (!queueToken.isNullOrBlank()) {
                navigateBackToMain(
                    RavenRoute.Reader(
                        siteId = siteId.value,
                        mediaId = mediaId,
                        url = url,
                        startPage = 1,
                        offlineOnly = offlineOnly,
                        queueToken = queueToken,
                    ),
                )
            } else {
                navigateBackToMain(
                    RavenRoute.GalleryDetail(
                        siteId = siteId.value,
                        mediaId = mediaId,
                        url = url,
                    ),
                )
            }
        }

        override fun openSiteAccount(siteId: SiteId) {
            navigateBackToMain(RavenRoute.SiteAccount(siteId = siteId.value))
        }

        override fun requestPip(aspectRatio: Pair<Int, Int>?) {
            enterPipMode(aspectRatio)
        }

        override fun setDocumentPickerOpen(open: Boolean) {
            documentPickerOpen = open
            updatePipParams()
        }

        override fun requestFullscreen(landscape: Boolean) {
            isFullscreen = true
            requestedOrientation = if (landscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            applySystemBarsVisible(false)
        }

        override fun exitFullscreen() {
            isFullscreen = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            applySystemBarsVisible(true)
        }

        override fun setWindowBrightness(value: Float) {
            val attrs = window.attributes
            attrs.screenBrightness = if (value < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                value.coerceIn(0.01f, 1.0f)
            }
            window.attributes = attrs
        }

        override fun onActiveMediaChanged(args: PlayerLaunchArgs) {
            activeLaunchArgs = args
            if (!canExposePlayback()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            updatePipParams()
            args.writeToIntent(intent)
        }

        override fun suppressAutoPipAndBackgroundOnce() {
            suppressAutoPipOnce = true
            suppressBackgroundAudioOnce = true
            updatePipParams()
        }

        override fun onClose() {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.VIDEO_PLAYER)
        (application as RavenApplication).observeFirstFrame(window.decorView)
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        lifecycle.addObserver(RefreshRateEnvironmentObserver(this, ::updatePlayerRefreshRate))
        WindowExperienceController.installPlayerCloseTransition(this)

        val launchArgs = PlayerLaunchArgs.fromIntent(intent)
        if (launchArgs == null) {
            finish()
            return
        }
        initialLaunchArgs = launchArgs
        // 视频起播即打断后台音声（保留会话，视频关闭后可从迷你栏续播）。
        runCatching { audioPlaybackController.stopForVideo() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            isInPipMode = isInPictureInPictureMode
        }

        setContent {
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
            val hostSnackbarState = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                hostNotices.collect { notice ->
                    hostSnackbarState.currentSnackbarData?.dismiss()
                    hostSnackbarState.showSnackbar(
                        message = notice.message,
                        duration = notice.duration,
                    )
                }
            }
            val target = deferredLaunchArgs ?: activeLaunchArgs ?: initialLaunchArgs
            val canShowPlayback = target != null && visibility?.allowsMedia(target.siteId, target.mediaId) == true
            LaunchedEffect(visibility, canShowPlayback) {
                if (visibility != null && !canShowPlayback) {
                    if (playerDelegate.isInitialized()) playerViewModel.pause()
                    finish()
                }
            }
            LaunchedEffect(lockState.isLocked) {
                if (lockState.isLocked && playerDelegate.isInitialized()) {
                    playerViewModel.pause()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    updatePipParams()
                    if (isInPipMode) {
                        // PiP keeps the Activity started, so the lock gate never renders over it.
                        // Close the floating video and let the normal lock screen take over.
                        finish()
                    }
                }
            }

            LaunchedEffect(loadedSettings?.privacyScreenSecure, privateSession.unlocked) {
                if (loadedSettings?.privacyScreenSecure != false || privateSession.unlocked) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
                    RavenPrivacyGate(coordinator = appLockCoordinator) {
                        if (!canShowPlayback) return@RavenPrivacyGate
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
                            if (uiState.isPlaying) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                        }

                        LaunchedEffect(
                            uiState.isPlaying, uiState.videoWidth, uiState.videoHeight,
                            appSettings.backgroundAudioPlayback, visibility, lockState.isLocked, isInPipMode,
                        ) { updatePipParams() }

                        LaunchedEffect(uiState.isPlaying, isInPipMode, lockState.isLocked, safeCoverMode) {
                            updatePlayerWindowColorMode()
                        }

                        LaunchedEffect(uiState.isPlaying, isInPipMode, hasInteractiveOverlay) {
                            updatePlayerRefreshRate()
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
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

    // dispatchKeyEvent 是框架派发回调，重写并调用 super 属正常用法；
    // androidx lint 数据库将其标为 RestrictedApi，此处抑制。
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val lock = appLockCoordinator.state.value
        if (lock.lockInitialized && !lock.isLocked && canAccessPlayback() &&
            playerKeyboardHandler?.invoke(event) == true
        ) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_SHOW_ACTIVE_PLAYBACK) return
        setIntent(intent)
        val nextArgs = PlayerLaunchArgs.fromIntent(intent) ?: return
        runCatching { audioPlaybackController.stopForVideo() }
        if (playerDelegate.isInitialized()) deferredLaunchArgs = nextArgs else initialLaunchArgs = nextArgs
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (DisplayRefreshRateController.isSystemMotionReduced(this)) {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.raven_host_resume, R.anim.raven_player_exit)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        backgroundAudioHandedOff = false
        playbackController.setPlaybackHostVisible(true)
    }

    override fun onPause() {
        // Screen-off / power-button locks bypass onUserLeaveHint() on many Android builds;
        // initiate the foreground-service handoff while the Activity is still foreground-eligible.
        if (!isChangingConfigurations && !isFinishing && latestAppSettings.backgroundAudioPlayback) {
            tryStartBackgroundAudioHandoff()
        }
        super.onPause()
    }

    override fun onStop() {
        if (playerDelegate.isInitialized() && !isChangingConfigurations) {
            val inPip = isInPipMode ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode)
            playbackController.setPlaybackHostVisible(inPip && !isFinishing)
            val keepBackgroundAudio = !isFinishing && !inPip && !suppressBackgroundAudioOnce &&
                latestAppSettings.backgroundAudioPlayback && !appLockCoordinator.state.value.isLocked &&
                (backgroundAudioHandedOff || tryStartBackgroundAudioHandoff())
            playerViewModel.onBackgrounded(isInPipMode = inPip && !isFinishing, keepBackgroundAudio = keepBackgroundAudio)
            suppressBackgroundAudioOnce = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations && playerDelegate.isInitialized()) {
            playerViewModel.releaseLanCast()
        }
        super.onDestroy()
    }

    private fun tryStartBackgroundAudioHandoff(): Boolean {
        if (backgroundAudioHandedOff) return true
        if (suppressBackgroundAudioOnce || documentPickerOpen || isFinishing || isChangingConfigurations) return false
        if (!playerDelegate.isInitialized() || appLockCoordinator.state.value.isLocked) return false
        if (!latestAppSettings.backgroundAudioPlayback) return false
        val inPip = isInPipMode ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode)
        if (inPip) return false
        val started = startBackgroundPlayback()
        if (started) backgroundAudioHandedOff = true
        return started
    }

    private fun startBackgroundPlayback(): Boolean {
        if (!canExposePlayback()) return false
        val state = playerViewModel.uiState.value
        val activityIntent = Intent(this, PlayerActivity::class.java)
            .setAction(ACTION_SHOW_ACTIVE_PLAYBACK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val sessionActivity = PendingIntent.getActivity(this, 0, activityIntent, PendingIntent.FLAG_IMMUTABLE)
        return playbackController.beginBackgroundPlayback(sessionActivity, state.title, state.coverUrl)
    }

    override fun onResume() {
        super.onResume()
        if (backgroundAudioHandedOff) {
            backgroundAudioHandedOff = false
            playbackController.setPlaybackHostVisible(true)
        }
        suppressAutoPipOnce = false
        suppressBackgroundAudioOnce = false
        if (documentPickerOpen) {
            documentPickerOpen = false
        }
        updatePipParams()
        updatePlayerRefreshRate()
        updatePlayerWindowColorMode()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updatePlayerRefreshRate()
        updatePlayerWindowColorMode()
    }

    private fun updatePlayerWindowColorMode() {
        val isPlaying = playerDelegate.isInitialized() && playerViewModel.structuralUiState.value.isPlaying
        WindowColorModeController.applyWindowColorMode(
            activity = this,
            role = WindowColorRole.VIDEO_PLAYER,
            isVideoPlaying = isPlaying,
            isInPipMode = isInPipMode,
            isPrivacyLocked = appLockCoordinator.state.value.isLocked,
            safeCoverMode = latestSafeCoverMode,
        )
    }

    private fun updatePlayerRefreshRate() {
        val allowVideoRateMatch = isInPipMode || (playerDelegate.isInitialized() &&
            !appLockCoordinator.state.value.isLocked && playerViewModel.structuralUiState.value.isPlaying &&
            !hasInteractiveOverlay)
        DisplayRefreshRateController.applyHighRefreshRate(
            activity = this,
            allowVideoFrameRateMatching = allowVideoRateMatch,
        )
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (suppressAutoPipOnce) {
            suppressAutoPipOnce = false
            return
        }
        if (documentPickerOpen || !playerDelegate.isInitialized() || appLockCoordinator.state.value.isLocked ||
            !canExposePlayback()
        ) return
        if (latestAppSettings.backgroundAudioPlayback) {
            // Android 12–16 (API 31+) may revoke foreground-service start eligibility by onStop().
            // Hand off to RavenPlaybackService while the Activity is still leaving the foreground.
            tryStartBackgroundAudioHandoff()
            return
        }
        if (initialLaunchArgs != null &&
            Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
            !isInPictureInPictureMode
        ) {
            val state = playerViewModel.uiState.value
            if (state.isPlaying) {
                val ratio = if (state.videoWidth > 0 && state.videoHeight > 0) {
                    state.videoWidth to state.videoHeight
                } else {
                    16 to 9
                }
                enterPipMode(ratio)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode && (appLockCoordinator.state.value.isLocked || !canExposePlayback())) {
            finish()
            return
        }
        if (isInPictureInPictureMode) {
            privateSpace.lock()
            playbackController.setPlaybackHostVisible(true)
            // PiP activities stay started, so the process-wide lifecycle callback never sees a
            // background transition. Arm the lock timeout explicitly while the video is floating.
            privateSpace.onForegroundChanged(false)
            appLockCoordinator.onAppBackgrounded()
            armPipLockTimer()
        } else {
            pipLockTimerJob?.cancel()
            pipLockTimerJob = null
            privateSpace.onForegroundChanged(true)
            appLockCoordinator.onAppForegrounded()
        }
        updatePlayerRefreshRate()
        updatePlayerWindowColorMode()
        if (!isInPictureInPictureMode && isFullscreen) {
            applySystemBarsVisible(false)
        }
    }

    private fun armPipLockTimer() {
        pipLockTimerJob?.cancel()
        pipLockTimerJob = lifecycleScope.launch {
            val settings = runCatching { preferencesRepository.currentSettings() }
                .getOrElse { latestAppSettings }
            if (!settings.appLockEnabled) return@launch
            delay(settings.appLockTimeoutSeconds.coerceAtLeast(0) * 1_000L)
            // Equivalent to returning to the foreground: the coordinator decides whether the
            // configured timeout elapsed and flips `isLocked`, which pauses/exit the PiP window.
            appLockCoordinator.onAppForegrounded()
        }
    }

    private fun updatePipParams(sourceRectHint: android.graphics.Rect? = latestVideoBounds) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) || !playerDelegate.isInitialized()) return
        val state = playerViewModel.uiState.value
        val ratio = if (state.videoWidth > 0 && state.videoHeight > 0) {
            state.videoWidth to state.videoHeight
        } else {
            16 to 9
        }
        val policy = WindowExperienceController.resolvePipParamsPolicy(
            PipPolicyInput(
                sdkInt = Build.VERSION.SDK_INT,
                isPlaying = state.isPlaying,
                isLocked = appLockCoordinator.state.value.isLocked,
                canExposePlayback = canExposePlayback(),
                documentPickerOpen = documentPickerOpen,
                suppressAutoPipOnce = suppressAutoPipOnce,
                backgroundAudioPlayback = latestAppSettings.backgroundAudioPlayback,
                isInPipMode = isInPipMode,
                rawSourceRect = sourceRectHint?.toPipRectBounds(),
                viewportWidth = window.decorView.width,
                viewportHeight = window.decorView.height,
            ),
        )
        if (!policy.supported) return
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(toSafePipRational(ratio))
        policy.sourceRectHint?.let { builder.setSourceRectHint(it.toAndroidRect()) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(policy.seamlessResizeEnabled)
            builder.setAutoEnterEnabled(policy.autoEnterEnabled)
        }
        runCatching {
            setPictureInPictureParams(builder.build())
        }
    }

    private fun enterPipMode(aspectRatio: Pair<Int, Int>?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !canExposePlayback()) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(toSafePipRational(aspectRatio))
        val normalizedHint = WindowExperienceController.normalizeSourceRectHint(
            raw = latestVideoBounds?.toPipRectBounds(),
            viewportWidth = window.decorView.width,
            viewportHeight = window.decorView.height,
        )
        normalizedHint?.let { builder.setSourceRectHint(it.toAndroidRect()) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true)
        }
        runCatching {
            if (enterPictureInPictureMode(builder.build())) isInPipMode = true
        }
    }

    private fun canAccessPlayback(): Boolean = playbackAllowed(includeUnlocked = true)

    private fun canExposePlayback(): Boolean = playbackAllowed(includeUnlocked = false)

    private fun playbackAllowed(includeUnlocked: Boolean): Boolean {
        val policy = privateLibrary.snapshot(includeUnlocked) ?: return false
        val args = deferredLaunchArgs ?: activeLaunchArgs ?: initialLaunchArgs ?: return false
        if (!policy.allowsMedia(args.siteId, args.mediaId)) return false
        val state = if (playerDelegate.isInitialized()) playerViewModel.uiState.value else return true
        return state.siteId?.let { policy.allowsMedia(it, state.mediaId) } != false
    }

    private fun navigateBackToMain(route: RavenRoute) {
        suppressAutoPipOnce = true
        startActivity(MainActivityIntentContract.createNavigateIntent(this, route))
        finish()
    }

    private fun applySystemBarsVisible(visible: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val ACTION_SHOW_ACTIVE_PLAYBACK = "com.raven.app.action.SHOW_ACTIVE_PLAYBACK"
        private const val MIN_PIP_RATIO: Float = 0.42f
        private const val MAX_PIP_RATIO: Float = 2.38f

        internal fun clampPipDimensions(aspectRatio: Pair<Int, Int>?): Pair<Int, Int> {
            if (aspectRatio == null) return 16 to 9
            val (w, h) = aspectRatio
            if (w <= 0 || h <= 0) return 16 to 9
            val rawRatio = w.toFloat() / h.toFloat()
            val clamped = rawRatio.coerceIn(MIN_PIP_RATIO, MAX_PIP_RATIO)
            return (clamped * 1_000f).roundToInt() to 1_000
        }

        internal fun toSafePipRational(aspectRatio: Pair<Int, Int>?): Rational {
            val (w, h) = clampPipDimensions(aspectRatio)
            return Rational(w, h)
        }
    }
}
