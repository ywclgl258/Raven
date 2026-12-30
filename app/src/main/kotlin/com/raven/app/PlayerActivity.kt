package com.raven.app

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerViewModel
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.PrivateSpaceCoordinator
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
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

    private val startupWait by lazy { !(application as RavenApplication).runtimeReady }
    internal val preferenceRouter: SwitchablePreferencesDataStore by inject()
    internal val sites: SiteBootstrap by inject()
    internal val siteRegistry: SiteRegistry by inject()
    internal val preferencesRepository: PreferencesRepository by inject()
    internal val appLockCoordinator: AppLockSessionCoordinator by inject()
    internal val privateLibrary: PrivateLibraryAccess by inject()
    internal val privateSpace: PrivateSpaceCoordinator by inject()
    internal val playbackController: PlayerSessionController by inject()
    private val audioPlaybackController: AudioPlaybackController by inject()

    internal var initialLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)
    internal var activeLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)
    private val playerDelegate = viewModel<PlayerViewModel> {
        parametersOf(initialLaunchArgs)
    }

    internal val hasPlayer get() = playerDelegate.isInitialized()
    internal val playerViewModel by playerDelegate
    internal var deferredLaunchArgs by mutableStateOf<PlayerLaunchArgs?>(null)

    internal var isInPipMode by mutableStateOf(false)
    internal var hasInteractiveOverlay by mutableStateOf(true)
    internal var isFullscreen by mutableStateOf(false)
    internal var suppressAutoPipOnce: Boolean = false
    internal var suppressBackgroundAudioOnce: Boolean = false
    internal var backgroundAudioHandedOff: Boolean = false
    internal var documentPickerOpen: Boolean = false
    internal var latestVideoBounds: android.graphics.Rect? = null
    internal var latestAppSettings: AppSettings = AppSettings()
    internal var latestSafeCoverMode: Boolean = false
    internal var pipLockTimerJob: Job? = null
    internal var playerKeyboardHandler: ((KeyEvent) -> Boolean)? = null
    internal var pipActionReceiver: BroadcastReceiver? = null
    internal val hostNotices = MutableSharedFlow<HostNotice>(extraBufferCapacity = 4)

    internal val playerNavigator = createPlayerNavigator()

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (startupWait) {
            super.onCreate(null)
            showStartupWait((application as RavenApplication).startup)
            return
        }
        super.onCreate(savedInstanceState)
        window.enableRavenEdgeToEdge()
        WindowColorModeController.applyWindowColorMode(this, role = WindowColorRole.VIDEO_PLAYER)
        (application as RavenApplication).observeFirstFrame(window.decorView)
        DisplayRefreshRateController.applyHighRefreshRate(this, allowVideoFrameRateMatching = false)
        lifecycle.addObserver(RefreshRateEnvironmentObserver(this, ::updatePlayerRefreshRate))
        WindowExperienceController.installPlayerCloseTransition(this)

        val launchArgs = intent.consumePlayerArgs()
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
        setContent { PlayerContent() }
        registerPipActionReceiver()
    }

    // dispatchKeyEvent 是框架派发回调，重写并调用 super 属正常用法；
    // androidx lint 数据库将其标为 RestrictedApi，此处抑制。
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (startupWait) return super.dispatchKeyEvent(event)
        val lock = appLockCoordinator.state.value
        if (lock.lockInitialized && !lock.isLocked && canAccessPlayback() &&
            playerKeyboardHandler?.invoke(event) == true
        ) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (startupWait) {
            setIntent(intent)
            return
        }
        if (intent.action == ACTION_SHOW_ACTIVE_PLAYBACK) return
        setIntent(intent)
        val nextArgs = intent.consumePlayerArgs() ?: return
        runCatching { audioPlaybackController.stopForVideo() }
        if (playerDelegate.isInitialized()) deferredLaunchArgs = nextArgs else initialLaunchArgs = nextArgs
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        // Refresh the API 34+ override before finishing in case the motion setting changed.
        WindowExperienceController.installPlayerCloseTransition(this)
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val noMotion = DisplayRefreshRateController.isSystemMotionReduced(this)
            overridePendingTransition(
                if (noMotion) 0 else R.anim.raven_host_resume,
                if (noMotion) 0 else R.anim.raven_player_exit,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        if (startupWait) return
        backgroundAudioHandedOff = false
        playbackController.setPlaybackHostVisible(true)
    }

    override fun onPause() {
        // Screen-off / power-button locks bypass onUserLeaveHint() on many Android builds;
        // initiate the foreground-service handoff while the Activity is still foreground-eligible.
        if (!startupWait && !isChangingConfigurations && !isFinishing && latestAppSettings.backgroundAudioPlayback) {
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
        if (!startupWait) unregisterPipActionReceiver()
        if (!isChangingConfigurations && playerDelegate.isInitialized()) {
            playerViewModel.releaseLanCast()
        }
        super.onDestroy()
    }


    override fun onResume() {
        super.onResume()
        if (startupWait) return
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
        if (startupWait) return
        updatePlayerRefreshRate()
        updatePlayerWindowColorMode()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (startupWait) return
        leavePlayback()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (startupWait) return
        handlePipChange(isInPictureInPictureMode)
    }

    companion object {
        internal const val ACTION_SHOW_ACTIVE_PLAYBACK = "com.raven.app.action.SHOW_ACTIVE_PLAYBACK"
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
