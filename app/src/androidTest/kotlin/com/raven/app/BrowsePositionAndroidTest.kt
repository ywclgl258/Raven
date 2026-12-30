package com.raven.app

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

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
        scrollToLastItemOnSecondPage(grid, "Home")
        val anchor = compose.onNodeWithText("Home 2:19")
        val beforeSwitch = anchor.topPx()
        await(compose.onNodeWithTag("nav_library")).performClick()
        await(compose.onNodeWithTag("library_hub_screen"))
        await(compose.onNodeWithTag("nav_library")).performClick()
        await(compose.onNodeWithTag("nav_home")).performClick()
        assertEquals(beforeSwitch, await(anchor).topPx(), 1f)
        await(compose.onNodeWithTag("nav_home")).performClick()
        await(compose.onNodeWithText("Home 1:1"))
    }

    @Test
    fun recommendationOnlyHomeKeepsFirstWorkAfterRotationAndBack() = withBrowseFixture(
        fixture = BrowseFixture(recommendationsOnly = true), seedResumeBanner = false,
    ) { scenario ->
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val first = compose.onNodeWithTag("raven_gallery_card_Home-1-1")
        fun verifyReturn() {
            val before = await(first).assertHasClickAction().topPx()
            openDetailAndReturn(first, scenario, "system")
            assertEquals(before, await(first).topPx(), 1f)
        }
        verifyReturn()
        val landscape = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        var original = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        try {
            scenario.onActivity {
                original = it.requestedOrientation
                it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            compose.waitUntil(10_000) {
                (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) != landscape &&
                    first.isDisplayed()
            }
            verifyReturn()
        } finally {
            scenario.onActivity { it.requestedOrientation = original }
        }
    }

    @Test
    fun siteSearchReturnsToItsCallerWhileTopLevelSearchHasNoBackButton() = withBrowseFixture { scenario ->
        val grid = await(compose.onNodeWithTag("gallery_masonry_grid"))
        scrollToLastItemOnSecondPage(grid, "Home")
        val anchor = await(compose.onNodeWithText("Home 2:19"))
        val initialTop = anchor.topPx()
        val homeTab = compose.onNodeWithTag("nav_home")
        val searchTab = compose.onNodeWithTag("nav_search")
        val sideNavigation = homeTab.topPx() != searchTab.topPx()
        Log.i("BrowsePositionTest", "Search launch anchor $initialTop px, sideNavigation=$sideNavigation")
        for (systemBack in listOf(false, true)) {
            await(compose.onNodeWithTag("home_search_button")).performClick()
            await(compose.onNodeWithTag("browse_search_screen"))
            val back = await(compose.onNodeWithContentDescription("返回"))
            if (sideNavigation) homeTab.assertIsDisplayed() else searchTab.assertDoesNotExist()
            if (systemBack) scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            else back.performClick()
            assertEquals(initialTop, await(anchor).topPx(), 1f)
        }
        if (sideNavigation) {
            await(compose.onNodeWithTag("home_search_button")).performClick()
            await(compose.onNodeWithTag("browse_search_screen"))
            homeTab.performClick()
            assertEquals(initialTop, await(anchor).topPx(), 1f)
        }
        anchor.performClick()
        await(compose.onNodeWithTag("gallery_action_more")).performClick()
        await(compose.onNodeWithTag("gallery_action_find_same_work")).performScrollTo().performClick()
        await(compose.onNodeWithTag("browse_search_screen"))
        await(compose.onNodeWithContentDescription("返回")).performClick()
        await(compose.onNodeWithTag("gallery_detail_screen"))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        assertEquals(initialTop, await(anchor).topPx(), 1f)
        await(compose.onNodeWithTag("nav_search")).performClick()
        await(compose.onNodeWithTag("browse_search_screen"))
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
    }

    @Test
    fun searchKeepsItsAppendedPageThroughBothBackActionsAndResetsForANewQuery() = withBrowseFixture { scenario ->
        await(compose.onNodeWithTag("nav_search")).performClick()
        submitQuery("First", scenario)
        val grid = await(compose.onNodeWithTag("browse_gallery_grid"))
        assertPageTwoRoundTrips(grid, "First", scenario)
        await(compose.onNodeWithTag("nav_search")).performClick()
        await(compose.onNodeWithText("First 1:1"))
        submitQuery("Second", scenario)
    }

    @Test
    fun discoveryKeepsFailedPaginationFooterThroughBothBackActions() = withBrowseFixture(failLaterHomePage = true) { scenario ->
        await(compose.onNodeWithTag("nav_explore")).performClick()
        await(compose.onNodeWithText("国漫")).performClick()
        val grid = await(compose.onNodeWithTag("browse_gallery_grid"))
        assertFailedFooterRoundTrips("Discovery", grid, scenario)
        await(compose.onNodeWithTag("nav_explore")).performClick()
        await(compose.onNodeWithText("Home 1:1"))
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
        for (page in 1..2) {
            val key = BrowseFixture.item(prefix, page, 20).browseKey
            compose.waitUntil(15_000) { grid.indexOf(key) >= 0 }
            grid.performScrollToIndex(grid.indexOf(key))
        }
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

    private fun SemanticsNodeInteraction.indexOf(key: String): Int =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.IndexForKey)
            ?.invoke(key) ?: -1

    private fun submitQuery(query: String, scenario: ActivityScenario<MainActivity>) {
        val field = await(compose.onNode(hasSetTextAction()))
        field.performTextReplacement(query)
        compose.waitUntil(15_000) {
            field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text == query
        }
        field.performImeAction()
        scenario.onActivity { activity ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
        await(compose.onNodeWithText("$query 1:1"))
    }

    private fun await(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
        compose.waitUntil(15_000) { node.isDisplayed() }
        return node
    }
}
