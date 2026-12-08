package com.raven.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.SiteId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AudioMiniBarLayoutAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun wideWindowLimitsCapsuleWidth() {
        val title = "Test audio"
        val playback = mutableStateOf<AudioPlaybackState?>(null)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(DpSize(800.dp, 360.dp))) {
                RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                    AudioMiniBarCapsule(
                        presentation = AudioMiniBarPresentation(
                            siteId = SiteId.of("test"),
                            mediaId = "work",
                            workUrl = "",
                            title = title,
                            coverUrl = "",
                            trackLabel = title,
                            siteName = "测试站",
                            isPlaying = false,
                            isBuffering = false,
                            queueToken = null,
                        ),
                        playback = playback,
                        applyNavigationBarsPadding = false,
                        onExpand = {},
                        onOpen = {},
                        onTogglePlayPause = {},
                        onStop = {},
                    )
                }
            }
        }
        compose.onNode(hasClickAction() and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            .assertWidthIsEqualTo(560.dp)
    }
}
