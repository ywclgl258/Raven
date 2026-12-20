package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
    fun largeTextCompactPosterRetainsBothActionsAndManualPagingWithoutAutoplay() {
        val albums = items.map { it.copy(kind = MediaKind.AUDIO, coverAspectRatio = 1f, durationSeconds = 120) }
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalMotionReduced provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                ) {
                    RavenHeroBanner(
                        items = albums,
                        onPlayClick = {},
                        onWatchLaterClick = {},
                        onItemClick = {},
                        primaryActionLabel = "立即收听",
                        bannerHeight = 236.dp,
                        modifier = Modifier.width(288.dp),
                    )
                }
            }
        }
        listOf("hero_play_cta", "hero_watch_later_cta").forEach {
            compose.onNodeWithTag(it).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        compose.onNodeWithContentDescription("暂停轮播").assertDoesNotExist()
        compose.onNodeWithContentDescription("第 2 张推荐").assertWidthIsAtLeast(48.dp).performClick().assertIsSelected()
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class RavenHeroBannerRealMotionTest {
    private val items = listOf("Night Train", "Quiet Harbor", "Crimson Dawn").mapIndexed { index, title ->
        MediaItem(siteId = SiteId("hero-test"), id = "video-$index", url = "", kind = MediaKind.VIDEO, title = title)
    }

    // Default MotionDurationScale (1f) reproduces real multi-frame animateScrollToPage behavior.
    @get:Rule val compose = createComposeRule()

    @Test
    fun tappingDuringAutoAdvanceWinsAndTheNextCountdownStillRuns() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalMotionReduced provides false) {
                    RavenHeroBanner(items, {}, {}, {}, autoAdvanceMillis = 1_000L)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_120)
        compose.onNodeWithContentDescription("第 2 张推荐").assertIsSelected()
        val third = compose.onNodeWithContentDescription("第 3 张推荐")
        third.performClick()
        compose.mainClock.advanceTimeBy(450)
        third.assertIsSelected()
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithContentDescription("第 1 张推荐").assertIsSelected()
    }

    @Test
    fun autoAdvanceCompletesRealDurationScrollAcrossAllPagesAndWrapsAround() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val pages = mutableListOf<Int>()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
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
        val third = compose.onNodeWithContentDescription("第 3 张推荐")

        first.assertIsSelected()

        // 1,000ms countdown + 300ms FluidEaseOut tween under real 1f MotionDurationScale -> Page 2
        compose.mainClock.advanceTimeBy(1_600)
        second.assertIsSelected()

        // Second cycle -> Page 3
        compose.mainClock.advanceTimeBy(1_600)
        third.assertIsSelected()

        // Third cycle wraps back around -> Page 1
        compose.mainClock.advanceTimeBy(1_600)
        first.assertIsSelected()

        // Manual indicator tap mid-countdown resets the 1,000ms countdown on the selected page
        compose.mainClock.advanceTimeBy(700)
        third.performClick()
        compose.mainClock.advanceTimeBy(550)
        third.assertIsSelected()
        compose.mainClock.advanceTimeBy(700)
        third.assertIsSelected()
        compose.mainClock.advanceTimeBy(900)
        first.assertIsSelected()

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.runOnIdle {
            assertEquals(listOf(0, 1, 2, 1, 0, 1, 2, 1, 0), pages)
        }
    }
}
