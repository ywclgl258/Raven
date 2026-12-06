package com.raven.app.feature.player

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val uiState by viewModel.structuralUiState.collectAsStateWithLifecycle()
    val overlay = remember { PlayerOverlayState() }
    val mirror = rememberSaveable { mutableStateOf(false) }
    val zoom = remember { PlayerViewportState(mirror) }
    val externalSubtitle by viewModel.externalSubtitle.collectAsStateWithLifecycle()
    val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
    val subtitleAppearance = PlayerSubtitleAppearance(
        sizePercent = (uiState.subtitleFontScale * 100f).roundToInt().coerceIn(50, 200),
        bottomPercent = (uiState.subtitleBottomMarginFraction * 100f).roundToInt().coerceIn(0, 30),
        strokeAlpha = uiState.subtitleStrokeAlpha.coerceIn(0f, 1f),
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val isTabletopPosture = currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true).windowPosture.isTabletop
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val brightness = remember(context) {
        mutableFloatStateOf(readSystemBrightnessFraction(context))
    }
    val effectiveFullscreen = isFullscreen ?: uiState.isFullscreen
    val resizeMode = VideoResizeMode.fromName(uiState.defaultResizeMode)
    PlayerHostEffects(viewModel, navigator, isInPipMode, snackbarHostState)
    PlayerOverlayEffects(viewModel, uiState, overlay, zoom, isFullscreen, isInPipMode, onInteractiveOverlayChanged, isTabletopPosture)
    val navigation = playerNavigationActions(viewModel, navigator, uiState, isInPipMode, effectiveFullscreen, scope, overlay)
    PlayerKeyboardControls(
        viewModel, uiState, overlay, isInPipMode,
        registerKeyboardHandler, audioManager, navigation.toggleFullscreen,
    )
    val pickSubtitle = rememberSubtitlePicker(viewModel, navigator, uiState, snackbarHostState, scope)
    val movableMediaSurface = rememberPlayerMediaSurface(
        viewModel, uiState, zoom, isInPipMode, resizeMode,
        onVideoBoundsChanged, subtitleAppearance, subtitleOffsetMs, externalSubtitle,
    )
    if (isInPipMode) {
        PlayerPipViewport(modifier, movableMediaSurface)
        return
    }
    val playerViewportContent: @Composable (Modifier) -> Unit = { viewportModifier ->
        PlayerViewportLayout(
            viewModel, navigator, uiState, overlay, zoom,
            effectiveFullscreen, audioManager, brightness, scope,
            navigation, movableMediaSurface, viewportModifier,
        )
    }
    val detailPaneContent: @Composable (Boolean, Modifier) -> Unit = { compactRelated, paneModifier ->
        PlayerDetailBindings(viewModel, navigator, uiState, overlay, compactRelated, paneModifier)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LocalRavenColors.current.canvas)
            .testTag(PlayerTestTags.PLAYER_SCREEN),
    ) {
        PlayerAdaptiveLayout(
            viewModel, uiState, overlay, effectiveFullscreen,
            isTabletopPosture, playerViewportContent, detailPaneContent,
        )

        PlayerSnackbar(snackbarHostState)
        PlayerModalHost(
            viewModel, navigator, uiState, overlay, zoom,
            resizeMode, subtitleAppearance, subtitleOffsetMs, pickSubtitle,
        )
    }
}
