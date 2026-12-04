package com.raven.app

import android.Manifest
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class BrowseDownloadControlsAndroidTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Test
    fun searchModeKeepsTheSameWidthWhenTheSitePickerAppears() {
        awaitTag("nav_search").performClick()
        val single = awaitTag("search_mode_single")
        val cross = awaitTag("search_mode_cross")
        single.performClick()
        awaitModeSelected("search_mode_single")
        awaitTag("site_switcher_pill")
        val singleWidth = single.getUnclippedBoundsInRoot().width.value
        val crossWidth = cross.getUnclippedBoundsInRoot().width.value
        assertEquals(singleWidth, crossWidth, 1f)
        single.assertHeightIsAtLeast(48.dp)

        cross.performClick()
        awaitModeSelected("search_mode_cross")
        compose.onNodeWithTag("site_switcher_pill").assertDoesNotExist()
        assertEquals(singleWidth, single.getUnclippedBoundsInRoot().width.value, 1f)
        assertEquals(crossWidth, cross.getUnclippedBoundsInRoot().width.value, 1f)
    }

    private fun awaitModeSelected(tag: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(tag) and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun libraryReselectScrollsOnlyTheVisibleDownloadsLayoutToTop() {
        val repository = GlobalContext.get().get<DownloadStateRepository>()
        val marker = UUID.randomUUID().toString()
        val downloads = (1..24).map { fixtureDownload(marker, it) }
        val cardTags = downloads.map { "download_card_${it.id}" }.toSet()
        val fixtureCard = SemanticsMatcher("a seeded download card") { it.config.getOrNull(SemanticsProperties.TestTag) in cardTags }
        try {
            runBlocking { repository.upsertAll(downloads) }
            awaitTag("nav_library").performClick()
            awaitTag("library_hub_tabs")
            compose.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("离线下载")).performClick()
            awaitTag("downloads_screen")
            for (layout in listOf("downloads_list", "downloads_waterfall_grid")) {
                if (!compose.onNodeWithTag(layout).isDisplayed()) {
                    awaitTag("library_collection_layout_toggle").performClick()
                }
                val collection = awaitTag(layout)
                val cards = compose.onAllNodes(fixtureCard and hasAnyAncestor(hasTestTag(layout)))
                compose.waitUntil(15_000) { cards.fetchSemanticsNodes().isNotEmpty() }
                collection.performScrollToIndex(15)
                fun scrollPosition() = collection.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                assertTrue(scrollPosition() > 0f)
                awaitTag("nav_library").performClick()
                compose.waitUntil(10_000) { scrollPosition() == 0f }
            }
        } finally {
            runBlocking { downloads.forEach { repository.delete(it.id) } }
        }
    }

    @Test
    fun compactDownloadCardsKeepMenuAndDragSelectionInBothLayouts() {
        val repository = GlobalContext.get().get<DownloadStateRepository>()
        val marker = UUID.randomUUID().toString()
        val downloads = (1..2).map { index -> fixtureDownload(marker, index) }
        try {
            runBlocking { repository.upsertAll(downloads) }
            awaitTag("nav_library").performClick()
            awaitTag("library_hub_tabs")
            compose.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("离线下载")).performClick()
            awaitTag("downloads_screen")

            val firstTag = "download_card_${downloads[0].id}"
            val secondTag = "download_card_${downloads[1].id}"
            for (layout in listOf("downloads_list", "downloads_waterfall_grid")) {
                if (!compose.onNodeWithTag(layout).isDisplayed()) {
                    awaitTag("library_collection_layout_toggle").performClick()
                }
                val collection = awaitTag(layout)
                val firstCard = awaitTag(firstTag).assertHasClickAction()
                val secondCard = awaitTag(secondTag)
                val more = compose.onNode(hasAnyAncestor(hasTestTag(firstTag)) and hasContentDescription("更多选项"))
                    .assertIsDisplayed()
                more.assertWidthIsAtLeast(48.dp)
                if (layout == "downloads_list") {
                    val height = firstCard.getUnclippedBoundsInRoot().height
                    assertTrue("Compact list card must be below 120 dp, measured $height", height < 120.dp)
                    Log.i("DownloadCardTest", "Compact list card height = $height")
                } else {
                    assertCoverActions(firstTag, downloads[0].title, more)
                }
                val viewport = collection.getUnclippedBoundsInRoot()
                val start = relativeCenter(firstCard.getUnclippedBoundsInRoot(), viewport)
                val end = relativeCenter(secondCard.getUnclippedBoundsInRoot(), viewport)
                collection.performTouchInput { down(start) }
                compose.mainClock.advanceTimeBy(700)
                compose.onNodeWithText("已选 1").assertIsDisplayed()
                collection.performTouchInput {
                    moveTo((start + end) / 2f)
                    moveTo(end)
                    up()
                }
                compose.onNodeWithText("已选 2").assertIsDisplayed()
                compose.onNodeWithContentDescription("取消选择").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("已选 ", substring = true).fetchSemanticsNodes().isEmpty()
                }
            }
            compose.onNode(hasAnyAncestor(hasTestTag(secondTag)) and hasContentDescription("更多选项"))
                .performTouchInput { click(Offset(right - 4.dp.toPx(), centerY)) }
            awaitTag("download_item_sheet")
            compose.onNode(hasAnyAncestor(hasTestTag("download_item_sheet")) and hasText(downloads[1].title))
                .assertIsDisplayed()
            assertEquals(DownloadStatus.PAUSED, runBlocking { repository.getById(downloads[1].id)?.status })
        } finally {
            runBlocking { downloads.forEach { repository.delete(it.id) } }
        }
    }

    private fun assertCoverActions(cardTag: String, title: String, more: SemanticsNodeInteraction) {
        val insideCard = hasAnyAncestor(hasTestTag(cardTag))
        val primary = compose.onNode(insideCard and hasContentDescription("继续下载"))
            .assertHasClickAction().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        more.assertHasClickAction().assertHeightIsAtLeast(48.dp)
        val primaryBounds = primary.getUnclippedBoundsInRoot()
        val moreBounds = more.getUnclippedBoundsInRoot()
        val titleBounds = compose.onNode(insideCard and hasText(title), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("The primary and overflow touch targets overlap", primaryBounds.right <= moreBounds.left)
        assertTrue("The action targets must sit above the title", maxOf(primaryBounds.bottom, moreBounds.bottom) <= titleBounds.top)
    }

    private fun awaitTag(tag: String) = compose.onNodeWithTag(tag).also { node ->
        compose.waitUntil(15_000) { node.isDisplayed() }
    }

    @Test
    fun downloadGroupSaveRemainsReachableWithManyGroups() {
        val repository = GlobalContext.get().get<DownloadStateRepository>()
        val marker = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val target = fixtureDownload(marker, 0).copy(updatedAt = now)
        val grouped = (1..18).map { index ->
            fixtureDownload(marker, index).copy(
                groupName = "长途离线测试分组 ${marker.take(4)} $index",
                updatedAt = now - index,
            )
        }
        val downloads = listOf(target) + grouped
        try {
            runBlocking { repository.upsertAll(downloads) }
            awaitTag("nav_library").performClick()
            awaitTag("library_hub_tabs")
            compose.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("离线下载")).performClick()
            val cardTag = "download_card_${target.id}"
            awaitTag(cardTag)
            compose.onNode(hasAnyAncestor(hasTestTag(cardTag)) and hasContentDescription("更多选项")).performClick()
            awaitTag("download_item_sheet")
            compose.onNodeWithText("设置分组").performScrollTo().performClick()
            awaitTag("download_group_sheet")

            val selectedGroup = grouped.last().groupName
            compose.onNode(hasAnyAncestor(hasTestTag("download_group_sheet")) and hasText(selectedGroup))
                .performScrollTo().performClick()
            compose.onNodeWithText("保存分组").performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { runBlocking { repository.getById(target.id)?.groupName == selectedGroup } }
        } finally {
            runBlocking { downloads.forEach { repository.delete(it.id) } }
        }
    }

    private fun fixtureDownload(marker: String, index: Int): DownloadItem {
        val mediaId = "$marker:$index"
        return DownloadItem(
            id = "iwara:$mediaId:720p",
            siteId = SiteId.IWARA,
            mediaId = mediaId,
            url = "https://example.test/video/$index",
            title = "下载样例 $index",
            kind = DownloadKind.VIDEO,
            status = DownloadStatus.PAUSED,
            quality = "720p",
        )
    }

    private fun relativeCenter(bounds: DpRect, viewport: DpRect): Offset = with(compose.density) {
        Offset(
            (bounds.left + bounds.width / 2f - viewport.left).toPx(),
            (bounds.top + bounds.height / 2f - viewport.top).toPx(),
        )
    }

    private val DpRect.width get() = right - left
    private val DpRect.height get() = bottom - top
}
