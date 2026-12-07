package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.raven.app.core.designsystem.component.RavenHeroBanner
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class RavenHeroBannerInteractionTest {
    private val items = listOf("Night Train", "Quiet Harbor").mapIndexed { index, title ->
        MediaItem(siteId = SiteId("hero-test"), id = "video-$index", url = "", kind = MediaKind.VIDEO, title = title)
    }

    // Keep the countdown on the test clock and complete pager motion on its first frame.
    @get:Rule val compose = createComposeRule(
        ComposeUiTestConfig(
            effectContext = object : MotionDurationScale {
                override val scaleFactor = 0f
            },
        ),
    )

    @Test
    fun autoAdvanceWaitsForResumeAndRestartsItsCountdownAfterPause() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val pages = mutableListOf<Int>()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalMotionReduced provides false) {
                    RavenHeroBanner(
                        items = items,
                        onPlayClick = {},
                        onWatchLaterClick = {},
                        onItemClick = {},
                        autoAdvanceMillis = 1_000L,
                        onCurrentPageChanged = { pages += it },
                    )
                }
            }
        }
        val first = compose.onNodeWithContentDescription("第 1 张推荐")
        val second = compose.onNodeWithContentDescription("第 2 张推荐")
        compose.mainClock.advanceTimeBy(1_200)
        first.assertIsSelected()

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.mainClock.advanceTimeBy(640)
        compose.onNodeWithContentDescription("暂停轮播").performClick()
        compose.mainClock.advanceTimeBy(1_200)
        first.assertIsSelected()

        compose.onNodeWithContentDescription("恢复轮播").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(640)
        first.assertIsSelected()
        compose.mainClock.advanceTimeBy(560)
        second.assertIsSelected()

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.mainClock.advanceTimeBy(1_200)
        second.assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(0, 1), pages) }
    }

    @Test
    fun playAndWatchLaterActOnTheManuallySelectedPage() {
        val saved = mutableStateOf<MediaItem?>(null)
        var played: MediaItem? = null
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalMotionReduced provides true) {
                    RavenHeroBanner(
                        items = items,
                        onPlayClick = { played = it },
                        onWatchLaterClick = { saved.value = it },
                        onItemClick = {},
                        isInWatchLater = { it == saved.value },
                    )
                }
            }
        }
        val second = compose.onNodeWithContentDescription("第 2 张推荐")
        second.performClick().assertIsSelected()
        // Adjacent pages can keep their own CTA nodes in the semantics tree.
        val onSelectedPage = hasAnyAncestor(hasText(items[1].title))
        compose.onNode(hasTestTag("hero_play_cta") and onSelectedPage).assertIsDisplayed().performClick()
        val watchLater = compose.onNode(hasTestTag("hero_watch_later_cta") and onSelectedPage)
        watchLater.assertIsDisplayed().assertTextContains("稍后看").performClick()
        watchLater.assertTextContains("已加入")
        compose.runOnIdle {
            assertEquals(items[1], played)
            assertEquals(items[1], saved.value)
        }
    }
}
