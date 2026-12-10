package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartRecommendationCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class ExploreRecommendationFeedbackTest {
    private val site = SiteId("feedback-test")
    private val card = SmartRecommendationCard(
        item = MediaItem(siteId = site, id = "work-1", url = "", kind = MediaKind.VIDEO, title = "Work One"),
        siteLabel = "Archive",
        reason = "Liked tag",
        matchedTags = emptyList(),
        score = 1.0,
    )

    @get:Rule val compose = createComposeRule()

    @Test
    fun longPressOpensTheSheetAndReportsSkipAndBlock() {
        var skipped: MediaItem? = null
        var blocked: MediaItem? = null
        var restored = 0
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                ExploreRecommendationSection(
                    uiState = ExploreRecommendationsUiState(
                        likedWorksCount = 1,
                        recommendations = listOf(card),
                        blockedCount = 2,
                    ),
                    onOpenMedia = {},
                    onRefresh = {},
                    onAdjustTag = { _, _ -> },
                    onExposed = {},
                    onSkipped = { skipped = it },
                    onBlocked = { blocked = it },
                    onRestoreBlocked = { restored++ },
                )
            }
        }

        compose.onNodeWithTag("explore_rec_card_work-1").performTouchInput { longClick() }
        compose.onNodeWithTag("explore_rec_skip").performClick()
        compose.runOnIdle { assertEquals(card.item, skipped) }

        compose.onNodeWithTag("explore_rec_card_work-1").performTouchInput { longClick() }
        compose.onNodeWithTag("explore_rec_block").performClick()
        compose.runOnIdle { assertEquals(card.item, blocked) }

        compose.onNodeWithTag("explore_rec_card_work-1").performTouchInput { longClick() }
        compose.onNodeWithTag("explore_rec_restore").performClick()
        compose.runOnIdle { assertEquals(1, restored) }
    }

    @Test
    fun theRestoreActionShowsHowManyWorksAreBlocked() {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                ExploreRecommendationSection(
                    uiState = ExploreRecommendationsUiState(
                        recommendations = listOf(card),
                        blockedCount = 3,
                    ),
                    onOpenMedia = {},
                    onRefresh = {},
                    onAdjustTag = { _, _ -> },
                )
            }
        }

        compose.onNodeWithTag("explore_rec_card_work-1").performTouchInput { longClick() }

        compose.onNodeWithTag("explore_rec_restore").assertTextContains("恢复已屏蔽的 3 个作品")
    }

    @Test
    fun theRestoreActionIsHiddenWithoutBlockedWorks() {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                ExploreRecommendationSection(
                    uiState = ExploreRecommendationsUiState(recommendations = listOf(card)),
                    onOpenMedia = {},
                    onRefresh = {},
                    onAdjustTag = { _, _ -> },
                )
            }
        }

        compose.onNodeWithTag("explore_rec_card_work-1").performTouchInput { longClick() }

        compose.onNodeWithTag("explore_rec_skip").assertExists()
        assertTrue(compose.onAllNodesWithTag("explore_rec_restore").fetchSemanticsNodes().isEmpty())
    }
}