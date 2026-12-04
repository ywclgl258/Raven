package com.raven.app

import android.Manifest
import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.HomeViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.koin.core.context.GlobalContext
import org.koin.dsl.module

class BrowsePositionAndroidTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Test
    fun homeKeepsItsAppendedPageThroughBothBackActions() = withBrowseFixture { scenario ->
        val grid = await(compose.onNodeWithTag("gallery_masonry_grid"))
        assertPageTwoRoundTrips(grid, "Home", scenario)
        await(compose.onNodeWithContentDescription("回到顶部")).performClick()
        await(compose.onNodeWithText("Home 1:1"))
    }

    @Test
    fun searchKeepsItsAppendedPageThroughBothBackActionsAndResetsForANewQuery() = withBrowseFixture { scenario ->
        await(compose.onNodeWithTag("nav_search")).performClick()
        submitQuery("First", scenario)
        val grid = await(compose.onNodeWithTag("browse_gallery_grid"))
        assertPageTwoRoundTrips(grid, "First", scenario)
        await(compose.onNodeWithContentDescription("回到顶部")).performClick()
        await(compose.onNodeWithText("First 1:1"))
        submitQuery("Second", scenario)
    }

    @Test
    fun homeKeepsPositionAtTheFailedPaginationFooter() = withBrowseFixture(failLaterHomePage = true) {
        val grid = await(compose.onNodeWithTag("gallery_masonry_grid"))
        await(compose.onNodeWithTag("lang_pill_all"))
        scrollToLastItemOnSecondPage(grid, "Home")
        val retry = await(compose.onNodeWithText("重试"))
        val viewportHeight = grid.fetchSemanticsNode().size.height.toFloat()
        grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, viewportHeight) }

        val anchor = await(compose.onNodeWithTag("raven_gallery_card_Home-2-19"))
        val initialTop = anchor.topPx()
        val initialRetryTop = retry.topPx()
        anchor.performClick()
        await(compose.onNodeWithTag("gallery_detail_screen"))
        await(compose.onNodeWithContentDescription("返回")).performClick()
        await(grid)
        assertEquals("Home-2-19 screen offset", initialTop, anchor.topPx(), 1f)
        assertEquals("Retry footer screen offset", initialRetryTop, retry.topPx(), 1f)
    }

    private fun scrollToLastItemOnSecondPage(grid: SemanticsNodeInteraction, prefix: String) {
        grid.performScrollToIndex(grid.indexOf("$prefix-1-20"))
        compose.waitUntil(15_000) { grid.indexOf("$prefix-2-20") >= 0 }
        grid.performScrollToIndex(grid.indexOf("$prefix-2-20"))
        compose.onNodeWithText("$prefix 2:20").assertIsDisplayed()
    }

    private fun assertPageTwoRoundTrips(
        grid: SemanticsNodeInteraction,
        prefix: String,
        scenario: ActivityScenario<MainActivity>,
    ) {
        scrollToLastItemOnSecondPage(grid, prefix)
        val anchorId = "$prefix-2-19"
        val anchor = compose.onNodeWithText("$prefix 2:19")
        anchor.assertIsDisplayed()
        val initialTop = anchor.topPx()
        for (back in listOf("system", "toolbar")) {
            anchor.performClick()
            await(compose.onNodeWithTag("gallery_detail_screen"))
            val toolbarBack = await(compose.onNodeWithContentDescription("返回"))
            if (back == "system") {
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            } else {
                toolbarBack.performClick()
            }
            await(grid)
            val returnedTop = anchor.topPx()
            Log.i("BrowsePositionTest", "${BrowseFixture.SITE_ID}:$anchorId $back back $initialTop -> $returnedTop px")
            assertEquals("$anchorId screen offset", initialTop, returnedTop, 1f)
        }
    }

    private fun SemanticsNodeInteraction.topPx(): Float = with(compose.density) {
        getUnclippedBoundsInRoot().top.toPx()
    }

    private fun SemanticsNodeInteraction.indexOf(mediaId: String): Int =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.IndexForKey)
            ?.invoke("${BrowseFixture.SITE_ID.value}:$mediaId") ?: -1

    private fun submitQuery(query: String, scenario: ActivityScenario<MainActivity>) {
        val field = await(compose.onNode(hasSetTextAction()))
        field.performTextReplacement(query)
        compose.waitUntil(15_000) {
            field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text == query
        }
        field.performImeAction()
        await(compose.onNodeWithText("$query 1:1"))
        scenario.onActivity { activity ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
    }

    private fun await(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
        compose.waitUntil(15_000) { node.isDisplayed() }
        return node
    }

    private fun withBrowseFixture(
        failLaterHomePage: Boolean = false,
        test: (ActivityScenario<MainActivity>) -> Unit,
    ) {
        val koin = GlobalContext.get()
        val original = koin.get<SiteRegistry>()
        val preferences = koin.get<PreferencesRepository>()
        val positions = koin.get<BrowsePositionRepository>()
        val searchHistory = koin.get<SearchHistoryRepository>()
        val originalSettings = runBlocking { preferences.currentSettings() }
        val fixture = BrowseFixture(failLaterHomePage)
        val fixtureRegistry = SiteRegistry(listOf(fixture))
        koin.loadModules(listOf(module { single { fixtureRegistry } }))
        try {
            runBlocking {
                preferences.setActiveSiteId(fixture.id)
                preferences.markTutorialsSeen(FeatureTutorialIds.ALL)
                preferences.consumeSiteSwitchTutorial()
                // Keep the independent resume banner present throughout the home round trips.
                val key = HomeViewModel.homePositionKey(fixture.id, ComicLanguage.ALL)
                positions.save(BrowsePosition(key, fixture.id, "Home-2-19", 2, "", 0L))
            }
            ActivityScenario.launch(MainActivity::class.java).use(test)
        } finally {
            koin.loadModules(listOf(module { single { original } }))
            runBlocking {
                positions.clearBySite(fixture.id)
                searchHistory.clearSite(fixture.id)
                preferences.setActiveSiteId(originalSettings.activeSiteId)
                preferences.resetAllTutorials()
                preferences.markTutorialsSeen(originalSettings.seenTutorials)
                if (originalSettings.siteSwitchTutorialSeen) preferences.consumeSiteSwitchTutorial()
            }
        }
    }

    private class BrowseFixture(private val failLaterHomePage: Boolean) : SitePlugin, FeedSource, SearchSource, GallerySource {
        override val descriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "Browse position fixture",
            primaryKind = MediaKind.COMIC,
            defaultHost = "example.test",
            capabilities = buildSet {
                add(SiteCapability.SEARCH)
                if (failLaterHomePage) add(SiteCapability.LANGUAGE_FILTER)
            },
        )
        override val feedSource = this
        override val searchSource = this
        override val gallerySource = this

        override suspend fun loadHome(language: ComicLanguage) = HomeFeed(id, primaryFeedPage = page("Home", 1))
        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            check(request.page <= 2) { "Fixture pagination failed" }
            return page("Home", request.page)
        }
        override suspend fun search(request: FeedRequest) = page(request.query ?: "First", request.page)

        override suspend fun loadGalleryDetail(url: String): GalleryDetail {
            val (prefix, page, index) = url.substringAfterLast('/').split('-')
            return GalleryDetail(item(prefix, page.toInt(), index.toInt()), pageCount = 1)
        }

        override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
            error("The test opens the detail without opening a reader page")

        override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
            error("The test opens the detail without opening a reader page")

        private fun page(prefix: String, number: Int): FeedPage {
            val hasMore = number == 1 || (failLaterHomePage && prefix == "Home")
            return FeedPage(
                items = (1..20).map { item(prefix, number, it) },
                nextPage = (number + 1).takeIf { hasMore },
                hasMore = hasMore,
            )
        }

        private fun item(prefix: String, page: Int, index: Int): MediaItem {
            val key = "$prefix-$page-$index"
            return MediaItem(id, key, "https://example.test/$key", MediaKind.COMIC, "$prefix $page:$index")
        }

        companion object {
            val SITE_ID = SiteId.of("browse-position-test")
        }
    }
}
