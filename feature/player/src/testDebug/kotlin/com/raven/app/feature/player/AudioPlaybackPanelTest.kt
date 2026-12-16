package com.raven.app.feature.player

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioPlaybackPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(active: Boolean): AudioWorkUiState = AudioWorkUiState(
        route = RavenRoute.AudioWork(siteId = "asmr100", mediaId = "RJ000000", url = "https://example.invalid/rj"),
        isLoading = false,
        playback = if (active) {
            AudioPlaybackState(
                siteId = SiteId.of("asmr100"),
                mediaId = "RJ000000",
                workUrl = "https://example.invalid/rj",
                title = "测试作品",
                coverUrl = "",
                trackLabels = listOf("01 本編.mp3", "02 特典.mp3"),
                currentTrackIndex = 0,
                isPlaying = true,
                isBuffering = false,
                positionMs = 30_000L,
                durationMs = 120_000L,
                speed = 1.25f,
            )
        } else {
            null
        },
        preferredSpeed = 1.25f,
        tracks = listOf(
            AudioTrackEntry(index = 0, title = "本編", folder = "本編", quality = ""),
            AudioTrackEntry(index = 1, title = "特典", folder = "特典", quality = ""),
        ),
        trackFolders = listOf("本編", "特典"),
    )

    @Test
    fun `collapsed panel expands into transport and footer controls`() {
        compose.setContent {
            CompositionLocalProvider(LocalReduceTransparency provides false) {
                RavenTheme {
                    AudioPlaybackPanel(
                        ui = state(active = false),
                        playbackProgress = MutableStateFlow(AudioProgressSnapshot()),
                        onPrimaryPlayPause = {},
                        onSeekTo = {},
                        onSeekBy = {},
                        onPrevTrack = {},
                        onNextTrack = {},
                        onCycleRepeatMode = {},
                        onToggleShuffle = {},
                        onOpenSpeedSheet = {},
                        onOpenSleepTimerSheet = {},
                        onOpenPlaylist = {},
                        onRetryPlayback = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("展开播放控制").performClick()

        compose.onNodeWithContentDescription("收起播放控制").assertExists()
        compose.onNodeWithText("随机").assertExists()
    }

    @Test
    fun `active panel renders status and caller footer`() {
        compose.setContent {
            CompositionLocalProvider(LocalReduceTransparency provides false) {
                RavenTheme {
                    AudioPlaybackPanel(
                        ui = state(active = true),
                        playbackProgress = MutableStateFlow(AudioProgressSnapshot(30_000L, 120_000L)),
                        onPrimaryPlayPause = {},
                        onSeekTo = {},
                        onSeekBy = {},
                        onPrevTrack = {},
                        onNextTrack = {},
                        onCycleRepeatMode = {},
                        onToggleShuffle = {},
                        onOpenSpeedSheet = {},
                        onOpenSleepTimerSheet = {},
                        onOpenPlaylist = {},
                        onRetryPlayback = {},
                        footer = { Text("secondary-actions") },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("展开播放控制").performClick()

        compose.onNodeWithText("本編", substring = true).assertExists()
        compose.onNodeWithText("secondary-actions").assertExists()
    }
}
