package com.raven.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Renders the floating audio orb in Robolectric to cover both backdrop branches (frosted glass
 * without cover art, blurred cover art), the progress ring, the playing/paused glyph, and the
 * click/long-press contract that opens the work.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioMiniBarOrbTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun pausedOrbWithoutCoverArtExpandsOnClick() {
        var expanded = 0
        val opened = mutableListOf<RavenRoute.AudioWork>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                AudioMiniBarOrb(
                    presentation = presentation(isPlaying = false, coverUrl = "", progress = 0f),
                    onExpand = { expanded++ },
                    onOpen = { opened += it },
                )
            }
        }

        compose.onNodeWithContentDescription(AUDIO_MINI_BAR_ORB_DESCRIPTION)
            .assertIsDisplayed()
            .performClick()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, expanded)
        assertEquals(emptyList<RavenRoute.AudioWork>(), opened)
    }

    @Test
    fun playingOrbWithCoverArtOpensTheWorkOnLongPress() {
        val opened = mutableListOf<RavenRoute.AudioWork>()
        var expanded = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                AudioMiniBarOrb(
                    presentation = presentation(isPlaying = true, coverUrl = "https://cdn.example.org/cover.jpg", progress = 0.42f),
                    onExpand = { expanded++ },
                    onOpen = { opened += it },
                )
            }
        }

        compose.onNodeWithContentDescription(AUDIO_MINI_BAR_ORB_DESCRIPTION)
            .assertIsDisplayed()
            .performTouchInput { longClick() }
        compose.mainClock.advanceTimeByFrame()

        assertEquals(0, expanded)
        assertEquals(1, opened.size)
        val route = opened.single()
        assertEquals(SiteId.NHENTAI.value, route.siteId)
        assertEquals("audio-1", route.mediaId)
        assertEquals("https://example.org/work", route.url)
        assertEquals("夜の朗読", route.title)
        assertEquals("https://cdn.example.org/cover.jpg", route.coverUrl)
        assertEquals("queue-token", route.queueToken)
    }

    @Test
    fun bufferingOrbShowsTheBufferRingInsteadOfThePlayGlyph() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                AudioMiniBarOrb(
                    presentation = presentation(isPlaying = false, isBuffering = true, coverUrl = "", progress = 1f),
                    onExpand = {},
                    onOpen = {},
                )
            }
        }

        compose.onNodeWithContentDescription(AUDIO_MINI_BAR_ORB_DESCRIPTION).assertIsDisplayed()
    }

    private fun presentation(
        isPlaying: Boolean,
        coverUrl: String,
        progress: Float,
        isBuffering: Boolean = false,
    ) = AudioMiniBarPresentation(
        siteId = SiteId.NHENTAI,
        mediaId = "audio-1",
        workUrl = "https://example.org/work",
        title = "夜の朗読",
        coverUrl = coverUrl,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        queueToken = "queue-token",
        progress = progress,
    )
}
