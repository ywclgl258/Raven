package com.raven.app.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression: switching to a non-active folder inside the quick control list must keep row
 * selection wired to the absolute track index (not the position in the filtered list).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioQuickTrackListFolderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchingFolderThenTappingTrackReportsAbsoluteIndex() {
        val selected = mutableListOf<Int>()
        val state = stateWithTwoFolders()
        compose.setContent {
            RavenTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    AudioQuickTrackList(
                        state = state,
                        onSelectTrack = { selected += it },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Track 0 is the active track in 本編, so 本編 is the default folder; 特典 is non-active.
        compose.onNodeWithText("特典 (1)").performClick()
        compose.onNodeWithText("03 おまけ.mp3").performClick()

        compose.runOnIdle { assertEquals(listOf(2), selected) }
    }

    private fun stateWithTwoFolders(): AudioPlaybackState = AudioPlaybackState(
        siteId = SiteId.of("asmr100"),
        mediaId = "RJ000001",
        workUrl = "https://example.invalid/rj",
        title = "测试作品",
        coverUrl = "",
        trackLabels = listOf(
            "本編 · 01 導入.mp3",
            "本編 · 02 続き.mp3",
            "特典 · 03 おまけ.mp3",
        ),
        currentTrackIndex = 0,
        isPlaying = true,
        isBuffering = false,
        positionMs = 0L,
        durationMs = 0L,
        speed = 1f,
    )
}
