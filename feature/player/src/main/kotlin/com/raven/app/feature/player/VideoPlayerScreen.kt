package com.raven.app.feature.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val CONTROLS_AUTO_HIDE_MS: Long = 4_500L
private const val UNLOCK_PILL_AUTO_HIDE_MS: Long = 3_000L
private const val NOTICE_AUTO_DISMISS_MS: Long = 3_500L
private const val DOUBLE_TAP_HUD_MS: Long = 800L

/**
 * Full-featured Dark Obsidian × Apple HIG × Netflix Cinema video player screen.
 *
 * - Strictly binds active progress/A-B loop/sleep-timer/stall polling to
 *   `repeatOnLifecycle(Lifecycle.State.STARTED)` (zero background idle polling).
 * - Adapts seamlessly between portrait, wide-screen split (`>= 840dp`), fullscreen, lock mode,
 *   and PiP mode (`isInPipMode == true` hides all overlays & detail pane cleanly).
 * - Switches related videos and sequential queue items IN-PLACE without stacking Activities.
 */
@Composable
fun VideoPlayerScreen(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    modifier: Modifier = Modifier,
    isInPipMode: Boolean = false,
    isFullscreen: Boolean? = null,
    onVideoBoundsChanged: (android.graphics.Rect) -> Unit = {},
    onInteractiveOverlayChanged: (Boolean) -> Unit = {},
    registerKeyboardHandler: (((KeyEvent) -> Boolean)?) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val uiState by viewModel.structuralUiState.collectAsStateWithLifecycle()
    val seekPreviewFrame by viewModel.seekPreviewFrame.collectAsStateWithLifecycle()
    val externalSubtitle by viewModel.externalSubtitle.collectAsStateWithLifecycle()
    val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
    val subtitleAppearance = PlayerSubtitleAppearance(
        sizePercent = (uiState.subtitleFontScale * 100f).roundToInt().coerceIn(50, 200),
        bottomPercent = (uiState.subtitleBottomMarginFraction * 100f).roundToInt().coerceIn(0, 30),
        strokeAlpha = uiState.subtitleStrokeAlpha.coerceIn(0f, 1f),
    )
    var subtitlePickerMediaKey by rememberSaveable { mutableStateOf<String?>(null) }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetKey = subtitlePickerMediaKey
        subtitlePickerMediaKey = null
        navigator.setDocumentPickerOpen(false)
        if (uri != null && targetKey != null) viewModel.loadPickedSubtitle(targetKey, uri)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    var controlsVisible by remember { mutableStateOf(true) }
    var isScrubbing by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var gestureHudState by remember { mutableStateOf<PlayerGestureHudState>(PlayerGestureHudState.Hidden) }
    var doubleTapHudJob by remember { mutableStateOf<Job?>(null) }
    val doubleTapAccumulator = remember { DoubleTapSkipAccumulator() }
    var unlockPillVisible by remember { mutableStateOf(true) }
    var unlockPillTick by remember { mutableIntStateOf(0) }
    val currentOverlayCallback by rememberUpdatedState(onInteractiveOverlayChanged)
    val adaptiveInfo = currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)
    val isTabletopPosture = adaptiveInfo.windowPosture.isTabletop

    LaunchedEffect(activeSheet) {
        viewModel.setActiveSheetOpen(activeSheet != null)
    }

    LaunchedEffect(controlsVisible, activeSheet, isScrubbing, gestureHudState) {
        currentOverlayCallback(
            controlsVisible ||
                activeSheet != null ||
                isScrubbing ||
                gestureHudState !is PlayerGestureHudState.Hidden,
        )
    }

    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var currentBrightness by remember(context) {
        mutableFloatStateOf(readSystemBrightnessFraction(context))
    }

    val currentPipState by rememberUpdatedState(isInPipMode)
    val effectiveFullscreen = isFullscreen ?: uiState.isFullscreen
    val resizeMode = VideoResizeMode.fromName(uiState.defaultResizeMode)
    var mirrored by rememberSaveable { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(uiState.siteId, uiState.mediaId) {
        activeSheet = null
    }

    LaunchedEffect(uiState.siteId, uiState.mediaId, isInPipMode) {
        zoomScale = 1f
        panOffset = Offset.Zero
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
            activeSheet = null
            controlsVisible = false
            gestureHudState = PlayerGestureHudState.Hidden
            viewModel.stopTemporarySpeed()
            viewModel.clearSeekPreviewFrame()
        }
    }

    // Lifecycle-aware foreground polling (ZERO background idle polling!)
    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.runForegroundTicker()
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
                is PlayerSideEffect.OpenAudioFromQueue -> navigator.openAudioFromQueue(effect.item, effect.queueToken)
                is PlayerSideEffect.OpenGalleryFromQueue -> {
                    navigator.openGallery(
                        siteId = effect.item.siteId,
                        mediaId = effect.item.id,
                        url = effect.item.url,
                        offlineOnly = effect.offlineOnly,
                        queueToken = effect.queueToken,
                    )
                }
                is PlayerSideEffect.ActiveMediaChanged -> {
                    navigator.onActiveMediaChanged(effect.args)
                }
                PlayerSideEffect.SuppressAutoPipOnce -> {
                    navigator.suppressAutoPipAndBackgroundOnce()
                }
            }
        }
    }

    // Auto-hide controls after 4.5s while playing
    LaunchedEffect(controlsVisible, uiState.isPlaying, activeSheet, isScrubbing, isInPipMode, uiState.isLocked) {
        if (controlsVisible &&
            uiState.isPlaying &&
            activeSheet == null &&
            !isScrubbing &&
            !isInPipMode &&
            !uiState.isLocked
        ) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    // Auto-fade lock unlock pill after 3s (tapping surface reveals it again)
    LaunchedEffect(uiState.isLocked, unlockPillTick) {
        if (uiState.isLocked) {
            unlockPillVisible = true
            delay(UNLOCK_PILL_AUTO_HIDE_MS)
            unlockPillVisible = false
        } else {
            unlockPillVisible = true
        }
    }

    // Auto-dismiss transient surface notices (refresh / resume / loop)
    LaunchedEffect(uiState.noticeMessage) {
        if (!uiState.noticeMessage.isNullOrBlank()) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    val enterFullscreenAction = {
        val landscape = if (uiState.videoWidth > 0 && uiState.videoHeight > 0) {
            uiState.videoWidth >= uiState.videoHeight
        } else {
            true
        }
        viewModel.setFullscreenState(true)
        navigator.requestFullscreen(landscape = landscape)
    }

    val exitFullscreenAction = {
        viewModel.setFullscreenState(false)
        navigator.exitFullscreen()
    }

    val toggleFullscreenAction = {
        if (effectiveFullscreen) exitFullscreenAction() else enterFullscreenAction()
    }

    val keyboardHandler by rememberUpdatedState<(KeyEvent) -> Boolean> { event ->
        if (isInPipMode || uiState.isLocked || activeSheet != null ||
            !event.isFromSource(InputDevice.SOURCE_KEYBOARD) ||
            event.isCtrlPressed || event.isAltPressed || event.isMetaPressed ||
            (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP)
        ) {
            return@rememberUpdatedState false
        }

        val pressed = event.action == KeyEvent.ACTION_DOWN
        val firstPress = pressed && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE -> if (firstPress) {
                viewModel.togglePlayPause()
                controlsVisible = true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (pressed) viewModel.seekByConfiguredStep(forward = false)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (pressed) viewModel.seekByConfiguredStep(forward = true)
            KeyEvent.KEYCODE_DPAD_UP -> if (pressed) {
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (pressed) {
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            }
            KeyEvent.KEYCODE_F -> if (firstPress) toggleFullscreenAction()
            KeyEvent.KEYCODE_M -> if (firstPress) {
                viewModel.currentPlayer()?.let { player ->
                    if (player.volume > 0f) player.mute() else player.unmute()
                }
            }
            KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET -> if (pressed) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_LEFT_BRACKET) -0.25f else 0.25f
                viewModel.setSessionSpeed(viewModel.uiState.value.effectivePlaybackSpeed + delta)
                controlsVisible = true
            }
            else -> return@rememberUpdatedState false
        }
        true
    }
    val currentRegisterKeyboardHandler by rememberUpdatedState(registerKeyboardHandler)
    DisposableEffect(Unit) {
        currentRegisterKeyboardHandler { event -> keyboardHandler(event) }
        onDispose { currentRegisterKeyboardHandler(null) }
    }

    val backAction: () -> Unit = {
        when {
            uiState.isLocked -> viewModel.setLocked(false)
            effectiveFullscreen -> exitFullscreenAction()
            else -> {
                scope.launch {
                    runCatching { viewModel.flushWatchProgress() }
                    navigator.onClose()
                }
            }
        }
    }

    // Back-key unlocks screen in Lock Mode, exits fullscreen when fullscreen, or closes player cleanly
    BackHandler(enabled = !isInPipMode) {
        backAction()
    }

    // Observe active ExoPlayer instance (re-evaluated whenever initialization/stream changes)
    val exoPlayer: ExoPlayer? = remember(
        uiState.isInitialized,
        uiState.currentStream,
        uiState.siteId,
        uiState.mediaId,
    ) {
        viewModel.currentPlayer()
    }

    val currentExoPlayer by rememberUpdatedState(exoPlayer)
    val currentKeepScreenOn by rememberUpdatedState(uiState.isPlaying)
    val currentVideoRecoveryGeneration by rememberUpdatedState(uiState.videoRecoveryGeneration)
    val currentResizeMode by rememberUpdatedState(resizeMode)
    val currentMirrored by rememberUpdatedState(mirrored)
    val currentSubtitlesEnabled by rememberUpdatedState(uiState.canLoadExternalSubtitle && uiState.subtitlesEnabled)
    val currentExternalSubtitle by rememberUpdatedState(externalSubtitle.takeIf { uiState.externalSubtitleSelected })
    val currentSubtitleAppearance by rememberUpdatedState(subtitleAppearance)
    val currentSubtitleOffsetMs by rememberUpdatedState(subtitleOffsetMs)
    val currentBoundsCallback by rememberUpdatedState(onVideoBoundsChanged)
    var zoomSnapJob by remember { mutableStateOf<Job?>(null) }

    val movableMediaSurface = remember {
        movableContentOf {
            Media3PlayerSurface(
                player = currentExoPlayer,
                keepScreenOn = currentKeepScreenOn,
                videoRecoveryGeneration = currentVideoRecoveryGeneration,
                resizeMode = currentResizeMode,
                mirrored = currentMirrored,
                externalSubtitle = currentExternalSubtitle,
                subtitlesEnabled = currentSubtitlesEnabled,
                subtitleAppearance = currentSubtitleAppearance,
                subtitleOffsetMs = currentSubtitleOffsetMs,
                transformProvider = { zoomScale to panOffset },
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        if (!currentPipState) {
                            val b = coords.boundsInWindow()
                            if (b.width > 0f && b.height > 0f) {
                                currentBoundsCallback(
                                    android.graphics.Rect(
                                        b.left.toInt(),
                                        b.top.toInt(),
                                        b.right.toInt(),
                                        b.bottom.toInt(),
                                    ),
                                )
                            }
                        }
                    },
            )
        }
    }

    // PiP mode: render ONLY the crisp Media3 video surface with zero overlays or detail pane
    if (isInPipMode) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .clipToBounds()
                .background(colors.canvas)
                .testTag(PlayerTestTags.PLAYER_SCREEN),
        ) {
            movableMediaSurface()
        }
        return
    }

    val resetZoomAction: () -> Unit = {
        zoomSnapJob?.cancel()
        val startScale = zoomScale
        val startPan = panOffset
        if (motionReduced || startScale <= 1.005f) {
            zoomScale = 1f
            panOffset = Offset.Zero
        } else {
            zoomSnapJob = scope.launch {
                val anim = Animatable(0f)
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = RavenMotion.interactiveSpringSpec(),
                ) {
                    val t = value
                    zoomScale = startScale + (1f - startScale) * t
                    panOffset = Offset(
                        x = startPan.x * (1f - t),
                        y = startPan.y * (1f - t),
                    )
                }
                zoomScale = 1f
                panOffset = Offset.Zero
            }
        }
    }

    val reduceTransparency = LocalReduceTransparency.current

    val playerViewportContent: @Composable (Modifier) -> Unit = { viewportModifier ->
        Box(
            modifier = viewportModifier
                .clipToBounds()
                .background(colors.canvas)
                .onSizeChanged { viewportSize = it }
                .pointerInput(uiState.isLocked) {
                    if (uiState.isLocked) return@pointerInput
                    awaitEachGesture {
                        zoomSnapJob?.cancel()
                        var zoomDetected = false
                        var singleFingerPanning = false
                        var downPos: Offset? = null
                        val touchSlop = viewConfiguration.touchSlop
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedChanges = event.changes.filter { it.pressed }
                            val pressedCount = pressedChanges.size
                            if (pressedCount >= 2) {
                                zoomDetected = true
                                singleFingerPanning = false
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3f)
                                val maxOffsetX = (viewportSize.width * (nextScale - 1f)) * 0.5f
                                val maxOffsetY = (viewportSize.height * (nextScale - 1f)) * 0.5f
                                zoomScale = nextScale
                                panOffset = if (zoomScale <= 1.005f) {
                                    Offset.Zero
                                } else {
                                    Offset(
                                        x = (panOffset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                                        y = (panOffset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY),
                                    )
                                }
                                event.changes.forEach { it.consume() }
                            } else if (pressedCount == 1 && !zoomDetected && zoomScale > 1.01f) {
                                // Phase 3: When zoomed in (> 1.01x), take over single-finger drag for panning
                                // so it never conflicts with seek/brightness/volume gestures below.
                                val single = pressedChanges.first()
                                val anchor = downPos ?: single.position.also { downPos = it }
                                if (!singleFingerPanning) {
                                    val dx = single.position.x - anchor.x
                                    val dy = single.position.y - anchor.y
                                    if (hypot(dx, dy) > touchSlop) {
                                        singleFingerPanning = true
                                    }
                                }
                                if (singleFingerPanning) {
                                    val panChange = event.calculatePan()
                                    val maxOffsetX = (viewportSize.width * (zoomScale - 1f)) * 0.5f
                                    val maxOffsetY = (viewportSize.height * (zoomScale - 1f)) * 0.5f
                                    panOffset = Offset(
                                        x = (panOffset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                                        y = (panOffset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY),
                                    )
                                    single.consume()
                                }
                            } else if (zoomDetected && pressedCount == 0) {
                                if (zoomScale < 1.05f) {
                                    resetZoomAction()
                                }
                                break
                            } else if (pressedCount == 0) {
                                break
                            }
                        }
                    }
                },
        ) {
            movableMediaSurface()

            PlayerGestureLayer(
                isLocked = uiState.isLocked,
                durationMs = uiState.effectiveDurationMs,
                currentPositionMs = uiState.positionMs,
                // `uiState.positionMs` is structurally zeroed and `progressState` is a
                // WhileSubscribed flow that freezes once the controls leave composition (4.5s auto
                // hide). A swipe that starts from a frozen/zero value would jump wildly, so the
                // gesture start must read the live player position instead.
                currentPositionMsProvider = { viewModel.currentPlaybackPositionMs() },
                sensitivitySeconds = uiState.playbackPreferences.gestureSensitivitySeconds,
                longPressBaseSpeed = uiState.playbackPreferences.longPressSpeed,
                currentBrightnessProvider = { currentBrightness },
                currentVolumeRatioProvider = { readMediaVolumeRatio(audioManager) },
                onSingleTap = { controlsVisible = !controlsVisible },
                onLockedTap = {
                    unlockPillVisible = true
                    unlockPillTick += 1
                },
                onDoubleTapZone = { zone ->
                    when (zone) {
                        PlayerTapZone.LEFT_REWIND,
                        PlayerTapZone.RIGHT_FORWARD,
                        -> {
                            val forward = zone == PlayerTapZone.RIGHT_FORWARD
                            viewModel.seekByConfiguredStep(forward = forward)
                            val skip = doubleTapAccumulator.recordSkip(
                                zone = zone,
                                stepSeconds = uiState.playbackPreferences.seekStepSeconds,
                                nowMs = SystemClock.uptimeMillis(),
                            )
                            doubleTapHudJob?.cancel()
                            gestureHudState = PlayerGestureHudState.DoubleTapSkip(
                                forward = skip.forward,
                                stepSeconds = skip.totalSeconds,
                                pulseKey = skip.pulseKey,
                            )
                            doubleTapHudJob = scope.launch {
                                delay(DOUBLE_TAP_HUD_MS)
                                if (gestureHudState is PlayerGestureHudState.DoubleTapSkip) {
                                    gestureHudState = PlayerGestureHudState.Hidden
                                }
                            }
                        }
                        PlayerTapZone.CENTER_FULLSCREEN -> {
                            doubleTapAccumulator.reset()
                            toggleFullscreenAction()
                        }
                    }
                },
                onLongPressStart = { viewModel.startTemporarySpeed() },
                onLongPressSpeedChange = { speed -> viewModel.updateTemporarySpeed(speed) },
                onLongPressLock = { viewModel.lockTemporarySpeed() },
                onLongPressEnd = { viewModel.stopTemporarySpeed() },
                onSeekDragPreview = { targetMs, deltaMs ->
                    doubleTapHudJob?.cancel()
                    gestureHudState = PlayerGestureHudState.Seek(
                        targetMs = targetMs,
                        durationMs = uiState.effectiveDurationMs,
                        deltaMs = deltaMs,
                    )
                    viewModel.requestSeekPreviewFrame(targetMs)
                },
                onSeekDragCommit = { targetMs ->
                    gestureHudState = PlayerGestureHudState.Hidden
                    viewModel.clearSeekPreviewFrame()
                    viewModel.seekTo(targetMs)
                },
                onSeekDragCancel = {
                    gestureHudState = PlayerGestureHudState.Hidden
                    viewModel.clearSeekPreviewFrame()
                },
                onBrightnessChange = { fraction ->
                    doubleTapHudJob?.cancel()
                    currentBrightness = fraction
                    navigator.setWindowBrightness(fraction)
                    gestureHudState = PlayerGestureHudState.Brightness(fraction)
                },
                onVolumeChange = { fraction ->
                    doubleTapHudJob?.cancel()
                    val quantized = applyMediaVolumeRatio(audioManager, fraction)
                    gestureHudState = PlayerGestureHudState.Volume(quantized)
                },
                onVerticalDragEnd = {
                    gestureHudState = PlayerGestureHudState.Hidden
                },
            )

            PlayerControlsOverlay(
                uiState = uiState.copy(isFullscreen = effectiveFullscreen),
                progressStateFlow = viewModel.progressState,
                controlsVisible = controlsVisible,
                unlockPillVisible = unlockPillVisible,
                scrubbingPreviewFrame = if (isScrubbing) seekPreviewFrame else null,
                onBackClick = backAction,
                onTogglePlayPause = {
                    viewModel.togglePlayPause()
                    controlsVisible = true
                },
                onScrubStart = {
                    isScrubbing = true
                    controlsVisible = true
                },
                onScrubPositionChange = { posMs ->
                    viewModel.requestSeekPreviewFrame(posMs)
                },
                onScrubCommit = { posMs ->
                    isScrubbing = false
                    viewModel.clearSeekPreviewFrame()
                    viewModel.seekTo(posMs)
                },
                onScrubCancel = {
                    isScrubbing = false
                    viewModel.clearSeekPreviewFrame()
                },
                onOpenAbLoopSheet = { activeSheet = PlayerSheet.AbLoop },
                onOpenSpeedSheet = { activeSheet = PlayerSheet.Speed },
                onOpenQualitySheet = {
                    if (uiState.canChooseQuality) {
                        activeSheet = PlayerSheet.Quality
                    }
                },
                onToggleFullscreen = toggleFullscreenAction,
                onToggleLock = {
                    viewModel.toggleLock()
                    if (!uiState.isLocked) {
                        controlsVisible = false
                        unlockPillTick += 1
                    } else {
                        controlsVisible = true
                    }
                },
                onRequestPip = {
                    navigator.requestPip(viewModel.pipAspectRatioPair())
                },
                onOpenSleepTimerSheet = { activeSheet = PlayerSheet.SleepTimer },
                onOpenSettingsSheet = { activeSheet = PlayerSheet.Settings },
                onRetry = { viewModel.retryLoad() },
                onOpenSiteAccount = {
                    uiState.siteId?.let(navigator::openSiteAccount)
                },
                onOpenExternalPlayers = { activeSheet = PlayerSheet.ExternalPlayers },
                onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
                onEndQueue = { viewModel.endQueue() },
                onOpenQueue = { activeSheet = PlayerSheet.Queue },
                onCancelAutoContinue = { viewModel.cancelAutoContinueCountdown() },
                onDismissNotice = { viewModel.clearNotice() },
                onUnlockTempSpeed = { viewModel.unlockTemporarySpeed() },
                onExecuteSkipPrompt = { viewModel.executeSkipPrompt() },
                onDismissSkipPrompt = { viewModel.dismissSkipPrompt() },
                onStopCast = { viewModel.stopCast() },
            )

            // Phase 3: Corner zoom reset pill (`2.0× 重置`) when zoomed in
            AnimatedVisibility(
                visible = zoomScale > 1.01f && !uiState.isLocked,
                enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150)),
                exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .then(if (effectiveFullscreen) Modifier.displayCutoutPadding().statusBarsPadding() else Modifier)
                    .padding(top = if (controlsVisible) 60.dp else 14.dp, end = 14.dp),
            ) {
                RavenFrostedBox(
                    shape = RavenShapes.PillShape,
                    reduceTransparency = reduceTransparency,
                    borderColor = colors.crimson.copy(alpha = 0.55f),
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = resetZoomAction)
                        .testTag(PlayerTestTags.PLAYER_ZOOM_RESET_PILL),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.ZoomOutMap,
                            contentDescription = null,
                            tint = colors.crimson,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = String.format(Locale.US, "%.1f× 重置", zoomScale),
                            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                    }
                }
            }

            PlayerGestureHudOverlay(
                hudState = gestureHudState,
                previewFrame = if (gestureHudState is PlayerGestureHudState.Seek) seekPreviewFrame else null,
            )
        }
    }

    val detailPaneContent: @Composable (Boolean, Modifier) -> Unit = { compactRelated, paneModifier ->
        PlayerDetailPane(
            uiState = uiState,
            compactRelatedList = compactRelated,
            onToggleWatchLater = { viewModel.toggleWatchLater() },
            onToggleFavorite = { viewModel.toggleFavorite() },
            onOpenDownloadSheet = { activeSheet = PlayerSheet.Download },
            onOpenAddBookmark = {
                activeSheet = PlayerSheet.BookmarkEditor(
                    initialPositionMs = viewModel.currentPlaybackPositionMs(),
                )
            },
            onShareClick = {
                shareVideoText(context, uiState.title, uiState.url)
            },
            onOpenExternalPlayers = { activeSheet = PlayerSheet.ExternalPlayers },
            onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
            onEndQueue = { viewModel.endQueue() },
            onOpenQueue = { activeSheet = PlayerSheet.Queue },
            onSeekTo = { positionMs -> viewModel.seekTo(positionMs) },
            onAuthorClick = { author ->
                uiState.siteId?.let { siteId -> navigator.openAuthorFeed(siteId, author) }
            },
            onCrossSiteWorkSearch = { query ->
                uiState.siteId?.let { siteId -> navigator.openCrossSiteWorkSearch(siteId, query) }
            },
            onTagClick = { tag ->
                uiState.siteId?.let { siteId -> navigator.openTagFeed(siteId, tag) }
            },
            onTagLongClick = { tagDisplay ->
                activeSheet = PlayerSheet.TagActions(tagDisplay)
            },
            onJumpBookmark = { bookmark -> viewModel.jumpToTimeBookmark(bookmark) },
            onEditBookmark = { bookmark ->
                activeSheet = PlayerSheet.BookmarkEditor(editingBookmark = bookmark)
            },
            onDeleteBookmark = { bookmark -> viewModel.deleteTimeBookmark(bookmark.id) },
            onRelatedClick = { item ->
                if (item.kind.isVideo) {
                    viewModel.selectRelatedVideo(item)
                } else {
                    navigator.openGallery(item.siteId, item.id, item.url)
                }
            },
            onToggleLike = viewModel::toggleLike,
            onOpenCast = {
                viewModel.discoverCastDevices()
                activeSheet = PlayerSheet.Cast
            },
            onOpenShelfPicker = { activeSheet = PlayerSheet.ShelfPicker },
            modifier = paneModifier,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag(PlayerTestTags.PLAYER_SCREEN),
    ) {
        if (isTabletopPosture) {
            // Phase 4: Foldable Tabletop Posture — upper half video, lower half interactive deck.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                playerViewportContent(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(colors.hairline),
                )
                PlayerTabletopControlDeck(
                    uiState = uiState,
                    progressStateFlow = viewModel.progressState,
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onSeekByStep = { forward -> viewModel.seekByConfiguredStep(forward) },
                    onScrubStart = { isScrubbing = true },
                    onScrubPositionChange = { posMs -> viewModel.requestSeekPreviewFrame(posMs) },
                    onScrubCommit = { posMs ->
                        isScrubbing = false
                        viewModel.clearSeekPreviewFrame()
                        viewModel.seekTo(posMs)
                    },
                    onScrubCancel = {
                        isScrubbing = false
                        viewModel.clearSeekPreviewFrame()
                    },
                    onOpenSpeedSheet = { activeSheet = PlayerSheet.Speed },
                    onOpenQualitySheet = { if (uiState.canChooseQuality) activeSheet = PlayerSheet.Quality },
                    onOpenSettingsSheet = { activeSheet = PlayerSheet.Settings },
                    onOpenQueueSheet = { activeSheet = PlayerSheet.Queue },
                    onOpenAddBookmark = {
                        activeSheet = PlayerSheet.BookmarkEditor(
                            initialPositionMs = viewModel.currentPlaybackPositionMs(),
                        )
                    },
                    onJumpBookmark = { bm -> viewModel.jumpToTimeBookmark(bm) },
                    onExecuteSkipPrompt = { viewModel.executeSkipPrompt() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }
        } else if (effectiveFullscreen) {
            playerViewportContent(Modifier.fillMaxSize())
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isWideLayout = maxWidth >= 840.dp
                if (isWideLayout) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding(),
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1.35f)
                                .fillMaxHeight()
                                .background(colors.canvas),
                            contentAlignment = Alignment.Center,
                        ) {
                            val ratio = RavenFormatters.VIDEO_ASPECT_RATIO
                            val fittedWidth = minOf(maxWidth, maxHeight * ratio)
                            val fittedHeight = fittedWidth / ratio
                            playerViewportContent(
                                Modifier.size(width = fittedWidth, height = fittedHeight),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .background(colors.hairline),
                        )
                        detailPaneContent(
                            true,
                            Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding(),
                    ) {
                        playerViewportContent(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(RavenFormatters.VIDEO_ASPECT_RATIO),
                        )
                        detailPaneContent(
                            false,
                            Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }

        // Raven Obsidian SnackbarHost (P1-V5: clears system navigation bar / gesture bar)
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RavenShapes.CardShape,
                containerColor = colors.surface2,
                contentColor = colors.inkPrimary,
                actionColor = colors.crimson,
            )
        }

        // Single active Apple HIG grouped modal bottom sheet
        PlayerSheetHost(
            activeSheet = activeSheet,
            uiState = uiState,
            onDismiss = { activeSheet = null },
            onSwitchSheet = { next -> activeSheet = next },
            onSelectSpeed = { speed -> viewModel.setSessionSpeed(speed) },
            onResetSpeedToDefault = { viewModel.resetSessionSpeedToDefault() },
            onSelectQuality = { stream, saveDefault -> viewModel.selectStream(stream, saveDefault) },
            onSetLoopA = { viewModel.setLoopA() },
            onSetLoopB = { viewModel.setLoopB() },
            onJumpToLoopA = { viewModel.jumpToLoopStart() },
            onClearLoop = { viewModel.clearLoop() },
            onSetSleepTimer = { minutes -> viewModel.setSleepTimerMinutes(minutes) },
            onCancelSleepTimer = { viewModel.cancelSleepTimer() },
            onSelectQueueItem = { index -> viewModel.selectQueueItem(index) },
            onRemoveQueueItem = { index -> viewModel.removeQueueItem(index) },
            onUpdateAutoContinue = { enabled -> viewModel.updateAutoContinuePreference(enabled) },
            onCancelAutoContinue = { viewModel.cancelAutoContinueCountdown() },
            onLockScreen = {
                viewModel.setLocked(true)
                controlsVisible = false
                unlockPillTick += 1
            },
            onRequestPip = { navigator.requestPip(viewModel.pipAspectRatioPair()) },
            onSaveBookmark = { editing, positionMs, endPositionMs, label, groupName ->
                if (editing == null) {
                    viewModel.addTimeBookmark(label, groupName, positionMs, endPositionMs)
                } else {
                    viewModel.updateTimeBookmark(bookmark = editing, label = label, groupName = groupName)
                }
            },
            onOpenTagFeed = { tag ->
                uiState.siteId?.let { siteId -> navigator.openTagFeed(siteId, tag) }
            },
            onToggleTagFavorite = { tag -> viewModel.toggleTagFavorite(tag) },
            onToggleTagBlocked = { tag -> viewModel.toggleTagBlocked(tag) },
            onSaveTagTranslation = { tag, chineseName ->
                viewModel.saveCustomTagTranslation(tag, chineseName)
            },
            onEnqueueDownload = { stream, groupName -> viewModel.enqueueDownload(stream, groupName) },
            onOpenExternalUrl = { url -> navigator.openExternalUrl(url) },
            onUpdateDefaultSpeed = { speed -> viewModel.updateDefaultSpeedPreference(speed) },
            onUpdateLongPressSpeed = { speed -> viewModel.updateLongPressSpeedPreference(speed) },
            onUpdateSeekStepSeconds = { sec -> viewModel.updateSeekStepSecondsPreference(sec) },
            onUpdateGestureSensitivitySeconds = { sec -> viewModel.updateGestureSensitivitySecondsPreference(sec) },
            onUpdateAutoFullscreen = { enabled -> viewModel.updateAutoFullscreenPreference(enabled) },
            onResetSitePreferences = { viewModel.resetSitePlaybackPreferences() },
            resizeMode = resizeMode,
            mirrored = mirrored,
            onSelectResizeMode = { mode ->
                if (resizeMode != mode) {
                    zoomSnapJob?.cancel()
                    viewModel.updateDefaultResizeMode(mode)
                    zoomScale = 1f
                    panOffset = Offset.Zero
                }
            },
            onSetMirrored = { mirrored = it },
            onSelectAudioTrack = { g, t -> viewModel.selectAudioTrack(g, t) },
            onSelectSubtitleTrack = { g, t -> viewModel.selectSubtitleTrack(g, t) },
            onDisableSubtitles = { viewModel.disableSubtitles() },
            onPickSubtitle = {
                uiState.launchArgs?.let { args ->
                    subtitlePickerMediaKey = args.compositeKey
                    navigator.setDocumentPickerOpen(true)
                    try {
                        subtitlePicker.launch(arrayOf("*/*"))
                    } catch (_: ActivityNotFoundException) {
                        subtitlePickerMediaKey = null
                        navigator.setDocumentPickerOpen(false)
                        scope.launch { snackbarHostState.showSnackbar("系统文件选择器不可用") }
                    }
                }
            },
            onSelectExternalSubtitle = viewModel::selectExternalSubtitle,
            onRemoveExternalSubtitle = viewModel::removeExternalSubtitle,
            subtitleAppearance = subtitleAppearance,
            onSubtitleAppearanceChanged = { appearance ->
                viewModel.updateSubtitleAppearance(
                    sizePercent = appearance.sizePercent,
                    bottomPercent = appearance.bottomPercent,
                    strokeAlpha = appearance.strokeAlpha,
                )
            },
            subtitleOffsetMs = subtitleOffsetMs,
            onSubtitleOffsetChanged = viewModel::setSubtitleOffsetSeconds,
            onAdjustSubtitleOffsetMs = viewModel::adjustSubtitleOffsetMs,
            onToggleShelfMembership = { shelfId, add -> viewModel.setShelfMembership(shelfId, add) },
            onCreateShelfAndAdd = { name -> viewModel.createShelfAndAdd(name) },
            onDiscoverCast = { viewModel.discoverCastDevices() },
            onCastToDevice = { device -> viewModel.castCurrentVideo(device) },
            onStopCast = { viewModel.stopCast() },
            onLaunchSystemExternalPlayer = { viewModel.launchSystemExternalPlayer() },
            onTogglePlayPause = { viewModel.togglePlayPause() },
            onSeekBy = { deltaMs -> viewModel.seekBy(deltaMs) },
            onUpdateVolumeBoostPercent = { percent -> viewModel.setVolumeBoostPercent(percent) },
            onSaveSkipRule = { introStart, introEnd, outro, autoSkip ->
                viewModel.saveSkipRule(introStart, introEnd, outro, autoSkip)
            },
            onClearSkipRule = { viewModel.clearSkipRule() },
            currentPositionMsProvider = { viewModel.currentPlaybackPositionMs() },
        )
    }
}

private fun readSystemBrightnessFraction(context: Context): Float = runCatching {
    val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    (raw / 255f).coerceIn(0.05f, 1f)
}.getOrDefault(0.5f)

private fun readMediaVolumeRatio(audioManager: AudioManager?): Float {
    if (audioManager == null) return 0.5f
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
    return current.toFloat() / max.toFloat()
}

private fun applyMediaVolumeRatio(audioManager: AudioManager?, fraction: Float): Float {
    if (audioManager == null) return fraction.coerceIn(0f, 1f)
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val target = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
    runCatching {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }
    return target.toFloat() / max.toFloat()
}

private fun shareVideoText(context: Context, title: String, url: String) {
    val body = buildString {
        if (title.isNotBlank()) {
            append(title)
            if (url.isNotBlank()) append('\n')
        }
        append(url)
    }.trim()
    if (body.isEmpty()) return
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    runCatching {
        context.startActivity(Intent.createChooser(sendIntent, "分享视频"))
    }
}
