package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class RecommendationScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        val site = SiteId("fixture")
        val media = listOf(MediaKind.VIDEO, MediaKind.COMIC, MediaKind.AUDIO, MediaKind.PHOTO)
        val cards = List(8) { index ->
            val kind = media[index % media.size]
            val item = MediaItem(
                site, "item-$index", "", kind, "Work $index",
                coverAspectRatio = 0.6f.takeIf { kind == MediaKind.COMIC },
            )
            SmartRecommendationCard(item, "Archive", "Liked tag", emptyList(), 1.0)
        }
        val uiState = ExploreRecommendationsUiState(likedWorksCount = 5, recommendations = cards)
        val columns = mapOf(360 to 2, 600 to 3, 840 to 4, 1200 to 6).getValue(viewport.widthDp)
        var opened: MediaItem? = null
        fun card(index: Int) = compose.onNode(hasText(cards[index].item.title) and hasClickAction())
        capture("recommendations", viewport, "explore_recommendation_section", {
            val firstRow = (0 until columns).map { card(it).getUnclippedBoundsInRoot() }
            assertEquals(1, firstRow.map { it.top }.distinct().size)
            assertEquals(columns, firstRow.map { it.left }.distinct().size)
            assertTrue(firstRow[1].bottom > firstRow[0].bottom)
            assertTrue(card(columns).getUnclippedBoundsInRoot().top > firstRow.first().top)
            card(1).performClick()
            assertEquals(cards[1].item, opened)
        }) {
            ExploreRecommendationSection(
                uiState, onOpenMedia = { opened = it }, onRefresh = {}, onAdjustTag = { _, _ -> },
                modifier = Modifier.background(LocalRavenColors.current.canvas),
            )
        }
    }
}
