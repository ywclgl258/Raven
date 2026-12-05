package com.raven.app

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.SiteId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.koin.core.context.GlobalContext

class LibraryActionFeedbackAndroidTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private var originalSettings: AppSettings? = null
    private val preferences get() = GlobalContext.get().get<PreferencesRepository>()

    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Before
    fun skipTutorials() = runBlocking {
        originalSettings = preferences.currentSettings()
        preferences.markTutorialsSeen(FeatureTutorialIds.ALL)
        preferences.consumeSiteSwitchTutorial()
        Unit
    }

    @After
    fun restoreTutorials() {
        val original = originalSettings ?: return
        runBlocking {
            preferences.resetAllTutorials()
            preferences.markTutorialsSeen(original.seenTutorials)
            if (original.siteSwitchTutorialSeen) preferences.consumeSiteSwitchTutorial()
        }
    }

    @Test
    fun deepDownloadListReportsKeepToggleWithoutCoveringSelection() = withDownloads { repository, downloads ->
        val target = downloads[32]
        val collection = compose.selectDownloadLayout("downloads_list")
        scrollToDownload(collection, downloads.first(), target)
        chooseDownloadAction(target, "保留此下载")
        compose.waitUntil(10_000) { runBlocking { repository.getById(target.id)?.pinnedKeep == true } }

        val feedback = awaitDisplayed(compose.onNodeWithText("已标记保留「${target.title}」", substring = true))
        assertTrue(scrollPosition(collection) > 0f)
        compose.onNodeWithTag(downloadTag(target)).assertIsDisplayed()
        awaitDisplayed(compose.onNodeWithTag("downloads_multi_select_button")).performClick()
        val selection = awaitDisplayed(compose.onNodeWithTag("raven_floating_toolbar_action_select_all"))
        assertTrue(feedback.getUnclippedBoundsInRoot().bottom < selection.getUnclippedBoundsInRoot().top)
        val feedbackBounds = feedback.getUnclippedBoundsInRoot()
        val navigation = awaitDisplayed(compose.onNodeWithTag("nav_library")).getUnclippedBoundsInRoot()
        assertTrue(feedbackBounds.bottom < navigation.top || feedbackBounds.left >= navigation.right)
        awaitDisplayed(compose.onNodeWithTag("downloads_multi_select_button")).performClick()
        chooseDownloadAction(target, "取消保留")
        compose.waitUntil(10_000) { runBlocking { repository.getById(target.id)?.pinnedKeep == false } }
        awaitDisplayed(compose.onNodeWithText("已取消保留「${target.title}」"))
        assertTrue(scrollPosition(collection) > 0f)
    }

    @Test
    fun deepDownloadWaterfallReportsRetryFailureFromLegacyRow() = withDownloads { repository, downloads ->
        val target = downloads[36]
        val grid = compose.selectDownloadLayout("downloads_waterfall_grid")
        val scroll = scrollToDownload(grid, downloads.first(), target)
        chooseDownloadAction(target, "立即重试")

        awaitDisplayed(compose.onNodeWithText("无法读取视频下载元数据"))
        assertEquals(DownloadStatus.FAILED, runBlocking { repository.getById(target.id)?.status })
        assertEquals(scroll, scrollPosition(grid), 0f)
    }

    @Test
    fun deepFavoriteWaterfallReportsRemovalAndDoesNotReplayAfterTabSwitch() {
        val repository = GlobalContext.get().get<FavoriteRepository>()
        val favorites = favoriteFixtures()
        val target = favorites.last()
        try {
            runBlocking { favorites.forEach { repository.add(it) } }
            openFavorites()
            if (!compose.onNodeWithTag("favorites_waterfall_grid").isDisplayed()) {
                awaitDisplayed(compose.onNodeWithTag("library_collection_layout_toggle")).performClick()
            }
            val grid = awaitDisplayed(compose.onNodeWithTag("favorites_waterfall_grid"))
            awaitDisplayed(compose.onNodeWithTag("favorites_waterfall_card_${favorites.first().compositeKey}"))
            assertFalse(compose.onNodeWithTag("favorites_waterfall_card_${target.compositeKey}").isDisplayed())
            grid.performScrollToKey(target.compositeKey)
            removeWaterfallFavorite(target)
            compose.waitUntil(10_000) { runBlocking { !repository.isFavorite(target.siteId, target.kind, target.targetId) } }

            val feedback = compose.onNodeWithText("已取消收藏")
            awaitDisplayed(feedback)
            assertTrue(scrollPosition(grid) > 0f)
            openLibraryTab("离线下载")
            awaitDisplayed(compose.onNodeWithTag("downloads_screen"))
            openFavorites()
            awaitDisplayed(compose.onNodeWithTag("favorites_waterfall_grid"))
            assertFalse(feedback.isDisplayed())
            assertFalse(runBlocking { repository.isFavorite(target.siteId, target.kind, target.targetId) })
        } finally {
            runBlocking { favorites.forEach { repository.remove(it.siteId, it.kind, it.targetId) } }
        }
    }

    private fun withDownloads(test: (DownloadStateRepository, List<DownloadItem>) -> Unit) {
        val repository = GlobalContext.get().get<DownloadStateRepository>()
        val savedView = runBlocking { preferences.currentSettings().downloadView }
        val downloads = downloadFixtures()
        try {
            runBlocking {
                preferences.setDownloadSort("RECENT")
                preferences.setDownloadGroupMode("NONE")
                repository.upsertAll(downloads)
            }
            openLibraryTab("离线下载")
            test(repository, downloads)
        } finally {
            runBlocking {
                downloads.forEach { repository.delete(it.id) }
                preferences.setDownloadSort(savedView.sort)
                preferences.setDownloadGroupMode(savedView.groupMode)
            }
        }
    }

    private fun scrollToDownload(collection: SemanticsNodeInteraction, first: DownloadItem, target: DownloadItem): Float {
        awaitDisplayed(compose.onNodeWithTag(downloadTag(first)))
        val card = hasTestTag(downloadTag(target))
        assertFalse(compose.onNode(card).isDisplayed())
        collection.performScrollToNode(card)
        return scrollPosition(collection).also { assertTrue(it > 0f) }
    }

    private fun scrollPosition(collection: SemanticsNodeInteraction): Float =
        collection.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun chooseDownloadAction(item: DownloadItem, label: String) {
        val card = hasTestTag(downloadTag(item))
        val overflow = awaitDisplayed(compose.onNode(hasAnyAncestor(card) and hasContentDescription("更多选项")))
        diag("$label overflow=" + overflow.getUnclippedBoundsInRoot())
        overflow.performClick()
        runCatching {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("download_item_sheet").fetchSemanticsNodes().isNotEmpty() }
        }.exceptionOrNull()?.let { diag("$label sheet missing: " + it.message + "\n" + compose.onRoot().printToString(maxDepth = 8)) }
        awaitDisplayed(compose.onNodeWithTag("download_item_sheet"))
        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun openFavorites() {
        openLibraryTab("收藏与片单")
        awaitDisplayed(compose.onNode(hasAnyAncestor(hasTestTag("library_shelves_pane_tabs")) and hasText("全部收藏")))
            .performClick()
        awaitDisplayed(compose.onNodeWithTag("favorites_screen"))
    }

    private fun openLibraryTab(label: String) {
        val sections = hasTestTag("library_hub_tabs") or hasTestTag("library_hub_section_list")
        if (!compose.onNode(sections).isDisplayed()) {
            awaitDisplayed(compose.onNodeWithTag("nav_library")).performClick()
        }
        awaitDisplayed(compose.onNode(hasAnyAncestor(sections) and hasText(label))).performClick()
    }

    private fun removeWaterfallFavorite(item: FavoriteItem) {
        awaitDisplayed(compose.onNodeWithTag("favorites_waterfall_more_${item.compositeKey}")).performClick()
        awaitDisplayed(compose.onNodeWithTag("favorites_waterfall_delete_${item.compositeKey}")).performClick()
    }

    private fun awaitDisplayed(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
        compose.waitUntil(10_000) { node.isDisplayed() }
        return node.assertIsDisplayed()
    }

    private fun downloadTag(item: DownloadItem) = "download_card_${item.id}"

    private fun downloadFixtures(): List<DownloadItem> {
        val prefix = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        return (1..48).map { index ->
            val id = "$prefix-$index"
            DownloadItem(
                // A legacy ID without metadata fails before any network request.
                id = if (index == 37) id else "iwara:$id:720p",
                siteId = SiteId.IWARA,
                mediaId = id,
                url = "https://example.invalid/video/$id",
                title = "下载夹具 ${prefix.take(8)} $index",
                kind = DownloadKind.VIDEO,
                status = if (index == 37) DownloadStatus.FAILED else DownloadStatus.PAUSED,
                quality = "720p",
                createdAt = now - index,
                updatedAt = now - index,
            )
        }
    }

    private fun favoriteFixtures(): List<FavoriteItem> {
        val prefix = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        return (1..48).map { index ->
            val id = "$prefix-$index"
            FavoriteItem(
                siteId = SiteId.IWARA,
                targetId = id,
                kind = FavoriteKind.VIDEO,
                title = "收藏夹具 ${prefix.take(8)} $index",
                url = "https://example.invalid/video/$id",
                addedAt = now - index,
            )
        }
    }
}
