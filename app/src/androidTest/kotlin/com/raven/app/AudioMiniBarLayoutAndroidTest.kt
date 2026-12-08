package com.raven.app

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AudioMiniBarLayoutAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun orbExposesAudioControlSemanticsAndTapExpandsQuickControls() {
        var expanded = false
        compose.setContent {
            RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                Box {
                    AudioMiniBarOrb(
                        presentation = audioMiniBarPresentation(),
                        onExpand = { expanded = true },
                        onOpen = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription(AUDIO_MINI_BAR_ORB_DESCRIPTION)
            .assertWidthIsEqualTo(AUDIO_MINI_BAR_ORB_SIZE)
            .assertHeightIsEqualTo(AUDIO_MINI_BAR_ORB_SIZE)
            .performClick()
        assertTrue("Tap must open the audio quick control panel", expanded)
    }

    @Test
    fun orbLongPressOpensAudioWorkDetail() {
        var opened: RavenRoute.AudioWork? = null
        compose.setContent {
            RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                Box {
                    AudioMiniBarOrb(
                        presentation = audioMiniBarPresentation(),
                        onExpand = {},
                        onOpen = { route -> opened = route },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription(AUDIO_MINI_BAR_ORB_DESCRIPTION)
            .performTouchInput { longClick() }
        assertEquals("test", opened?.siteId)
        assertEquals("work", opened?.mediaId)
    }

    private fun audioMiniBarPresentation() = AudioMiniBarPresentation(
        siteId = SiteId.of("test"),
        mediaId = "work",
        workUrl = "",
        title = "Test audio",
        coverUrl = "",
        isPlaying = false,
        isBuffering = false,
        queueToken = null,
    )
}
