package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.VideoStream
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport
import org.junit.Assert.assertTrue

class PlayerControlsScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        val streams = listOf("1080p", "720p").map { quality ->
            VideoStream(quality, quality, "https://screenshot.invalid/media/$quality.mp4")
        }
        val state = PlayerUiState(
            title = "Night Train — a short film",
            isInitialized = true,
            isVideoFrameReady = true,
            isPlaying = true,
            playWhenReady = true,
            durationMs = 218_000,
            positionMs = 83_000,
            bufferedPositionMs = 142_000,
            currentStream = streams.first(),
            availableStreams = streams,
            effectivePlaybackSpeed = 1.25f,
        )

        capture("player-controls", viewport, PlayerTestTags.PLAYER_SCRUBBER, {
            compose.onNodeWithTag(PlayerTestTags.PLAYER_SEEK_BACK).assertIsDisplayed()
            compose.onNodeWithTag(PlayerTestTags.PLAYER_SEEK_FORWARD).assertIsDisplayed()
            compose.onNodeWithTag(PlayerTestTags.PLAYER_PLAY_PAUSE).assertIsDisplayed()
            val fullscreen = compose.onNodeWithTag(PlayerTestTags.PLAYER_FULLSCREEN_BUTTON).getUnclippedBoundsInRoot()
            val track = compose.onNodeWithTag(PlayerTestTags.PLAYER_SCRUBBER).getUnclippedBoundsInRoot()
            assertTrue("Fullscreen touch bounds: $fullscreen", (fullscreen.right - fullscreen.left) >= 48.dp && (fullscreen.bottom - fullscreen.top) >= 48.dp)
            assertTrue("Fullscreen misses the row end: $fullscreen, $track", fullscreen.right == track.right + 6.dp)
            compose.onNodeWithTag(PlayerTestTags.PLAYER_TIME_LABEL, useUnmergedTree = true).assertIsDisplayed()
        }) {
            CompositionLocalProvider(LocalReduceTransparency provides false) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(RavenTheme.colors.surface3, RavenTheme.colors.canvas)),
                    ),
                ) {
                    PlayerControlsOverlay(
                        state = PlayerControlsOverlayState(
                            uiState = state,
                            controlsVisible = true,
                            unlockPillVisible = false,
                            scrubbingPreviewFrame = null,
                        ),
                        transport = PlayerControlsOverlayTransportActions(
                            onOpenSeekTime = {},
                            onAddBookmark = {},
                            onSeekByStep = {},
                            onTogglePlayPause = {},
                            onScrubStart = {},
                            onScrubPositionChange = {},
                            onScrubCommit = {},
                            onOpenSpeedSheet = {},
                            onOpenQualitySheet = {},
                            onToggleFullscreen = {},
                        ),
                        chrome = PlayerControlsOverlayChromeActions(
                            onBackClick = {},
                            onToggleLock = {},
                            onRequestPip = {},
                            onOpenSettingsSheet = {},
                        ),
                        errors = PlayerControlsOverlayErrorActions(
                            onRetry = {},
                            onOpenLocalLibrary = {},
                            onOpenSiteAccount = {},
                            onOpenExternalPlayers = {},
                        ),
                        queue = PlayerControlsOverlayQueueActions(
                            onConfirmQueueNext = {},
                            onEndQueue = {},
                            onOpenQueue = {},
                            onCancelAutoContinue = {},
                        ),
                        prompts = PlayerControlsOverlayPromptActions(
                            onDismissNotice = {},
                        ),
                    )
                }
            }
        }
    }
}
