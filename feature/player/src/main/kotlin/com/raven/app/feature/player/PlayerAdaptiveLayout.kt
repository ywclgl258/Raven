package com.raven.app.feature.player

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun PlayerWindowLayout(
    playerViewportContent: @Composable (Modifier) -> Unit,
    detailPaneContent: @Composable (Boolean, Modifier) -> Unit,
) {
    val colors = LocalRavenColors.current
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

@Composable
internal fun PlayerTabletopLayout(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    playerViewportContent: @Composable (Modifier) -> Unit,
) {
    val colors = LocalRavenColors.current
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
            onScrubStart = { overlay.isScrubbing = true },
            onScrubPositionChange = { posMs -> viewModel.requestSeekPreviewFrame(posMs) },
            onScrubCommit = { posMs ->
                overlay.isScrubbing = false
                viewModel.clearSeekPreviewFrame()
                viewModel.seekTo(posMs)
            },
            onScrubCancel = {
                overlay.isScrubbing = false
                viewModel.clearSeekPreviewFrame()
            },
            onOpenSpeedSheet = { overlay.activeSheet = PlayerSheet.Speed },
            onOpenQualitySheet = { if (uiState.canChooseQuality) overlay.activeSheet = PlayerSheet.Quality },
            onOpenSettingsSheet = { overlay.activeSheet = PlayerSheet.Settings },
            onOpenQueueSheet = { overlay.activeSheet = PlayerSheet.Queue },
            onOpenAddBookmark = {
                overlay.activeSheet = PlayerSheet.BookmarkEditor(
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
}

@Composable
internal fun PlayerAdaptiveLayout(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    effectiveFullscreen: Boolean,
    isTabletopPosture: Boolean,
    playerViewportContent: @Composable (Modifier) -> Unit,
    detailPaneContent: @Composable (Boolean, Modifier) -> Unit,
) {
    if (isTabletopPosture) {
        // Phase 4: Foldable Tabletop Posture — upper half video, lower half interactive deck.
        PlayerTabletopLayout(viewModel, uiState, overlay, playerViewportContent)
    } else if (effectiveFullscreen) {
        playerViewportContent(Modifier.fillMaxSize())
    } else {
        PlayerWindowLayout(playerViewportContent, detailPaneContent)
    }
}

@Composable
internal fun BoxScope.PlayerSnackbar(snackbarHostState: SnackbarHostState) {
    val colors = LocalRavenColors.current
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
}

@Composable
internal fun PlayerPipViewport(modifier: Modifier, movableMediaSurface: @Composable () -> Unit) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(colors.canvas)
            .testTag(PlayerTestTags.PLAYER_SCREEN),
    ) {
        movableMediaSurface()
    }
}
