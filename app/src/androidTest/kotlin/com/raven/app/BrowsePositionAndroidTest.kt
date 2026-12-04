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
    fun discoveryKeepsFailedPaginationFooterThroughBothBackActions() = withBrowseFixture(failLaterHomePage = true) { scenario ->
        await(compose.onNodeWithTag("nav_explore")).performClick()
        await(compose.onNodeWithText("国漫")).performClick()
        val grid = await(compose.onNodeWithTag("browse_gallery_grid"))
        assertFailedFooterRoundTrips("Discovery", grid, scenario)
    }

    @Test
    fun homeKeepsPositionAtTheFailedPaginationFooter() = withBrowseFixture(failLaterHomePage = true) { scenario ->
        val grid = await(compose.onNodeWithTag("gallery_masonry_grid"))
        await(compose.onNodeWithTag("lang_pill_all"))
        assertFailedFooterRoundTrips("Home", grid, scenario)
    }

    private fun assertFailedFooterRoundTrips(
        destination: String,
        grid: SemanticsNodeInteraction,
        scenario: ActivityScenario<MainActivity>,
    ) {
        scrollToLastItemOnSecondPage(grid, "Home")
        val retry = await(compose.onNodeWithText("重试"))
        val height = grid.fetchSemanticsNode().size.height.toFloat()
        grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, height) }

        val anchor = await(compose.onNodeWithTag("raven_gallery_card_Home-2-19"))
        val initialTop = anchor.topPx()
        val retryTop = retry.topPx()
        for (back in listOf("system", "toolbar")) {
            openDetailAndReturn(anchor, scenario, back)
            await(grid)
            retry.assertIsDisplayed()
            val returnedTop = anchor.topPx()
            val returnedRetryTop = retry.topPx()
            Log.i("BrowsePositionTest", "$destination $back card $initialTop -> $returnedTop px, retry $retryTop -> $returnedRetryTop px")
            assertEquals("$destination card after $back", initialTop, returnedTop, 1f)
            assertEquals("$destination retry after $back", retryTop, returnedRetryTop, 1f)
        }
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
            openDetailAndReturn(anchor, scenario, back)
            await(grid)
            val returnedTop = anchor.topPx()
            Log.i("BrowsePositionTest", "${BrowseFixture.SITE_ID}:$anchorId $back back $initialTop -> $returnedTop px")
            assertEquals("$anchorId screen offset", initialTop, returnedTop, 1f)
        }
    }

    private fun openDetailAndReturn(anchor: SemanticsNodeInteraction, scenario: ActivityScenario<MainActivity>, back: String) {
        anchor.performClick()
        await(compose.onNodeWithTag("gallery_detail_screen"))
        val toolbar = await(compose.onNodeWithContentDescription("返回"))
        if (back == "system") {
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        } else {
            toolbar.performClick()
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

}
