package com.raven.app

import android.Manifest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteHttpErrorMapper
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class BrowseRecoveryAndroidTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)).around(compose)

    @Test
    fun tabsRemainBrowsableDuringLibraryMaintenance() = withBrowseFixture {
        await(compose.onNodeWithText("Home 1:1"))
        val runner = GlobalContext.get().get<DatabaseTransactionRunner>() as RustConnectionTransactionRunner
        runBlocking {
            runner.maintenanceWindow {
                awaitTag("nav_explore").performClick()
                awaitTag("explore_browse_all")
                awaitTag("nav_search").performClick()
                awaitTag("search_query_field")
                // Let Home's five-second subscription expire before returning to the cached feed.
                delay(6_000)
                awaitTag("nav_home").performClick()
                await(compose.onNodeWithText("Home 1:1"))
            }
        }
    }

    @Test
    fun detailKeepsItsTitleThroughFailureAndReopensWithoutRefetching() {
        val calls = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        // A unique fixture site guarantees a cold open without clearing any user cache.
        val fixture = BrowseFixture(
            siteId = SiteId.of("detail-retry-${System.nanoTime()}"),
            beforeDetail = {
                if (calls.incrementAndGet() == 1) {
                    release.await()
                    throw UnknownHostException("fixture.invalid")
                }
            },
        )
        withBrowseFixture(fixture = fixture) { scenario ->
            val title = "Home 1:1"
            await(compose.onNodeWithText(title)).performClick()
            awaitTag("gallery_detail_screen")
            compose.waitUntil(15_000) { calls.get() == 1 }
            val bodyTitle = compose.onNode(hasText(title) and hasAnyAncestor(hasScrollAction()))
            bodyTitle.performScrollTo().assertIsDisplayed()
            release.complete(Unit)
            awaitTag("raven_error_state")
            compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("raven_error_retry").performScrollTo().performClick()
            awaitTag("gallery_action_more")
            assertEquals(2, calls.get())
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitTag("gallery_masonry_grid")
            await(compose.onNodeWithText(title)).performClick()
            awaitTag("gallery_action_more")
            assertEquals(2, calls.get())
        }
    }

    @Test
    fun homeConnectionActionsOpenDownloadsAndRetryWithoutDiscardingLoadedWorks() {
        val fail = AtomicBoolean(true)
        val error = SiteHttpErrorMapper.fromThrowable(UnknownHostException("Unable to resolve host fixture.invalid"))
        val fixture = BrowseFixture(homeFailure = { error.takeIf { fail.get() } })
        withBrowseFixture(fixture = fixture) { scenario ->
            awaitTag("raven_error_state")
            compose.onNodeWithText("fixture.invalid", substring = true).assertDoesNotExist()
            awaitTag("raven_site_switcher_pill")
            await(compose.onNodeWithText("查看离线下载")).performClick()
            awaitTag("downloads_screen")
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitTag("raven_error_retry")
            await(compose.onNodeWithText("网络诊断")).performClick()
            val diagnostics = await(compose.onNodeWithText("网络与代理诊断"))
            pressBack()
            compose.waitUntil(15_000) { !diagnostics.isDisplayed() }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitTag("raven_error_retry")
            fail.set(false)
            awaitTag("raven_error_retry").performClick()
            val work = await(compose.onNodeWithText("Home 1:1"))

            fail.set(true)
            awaitTag("gallery_masonry_grid").performTouchInput { swipeDown(startY = centerY / 2f) }
            await(compose.onNodeWithText("刷新失败，已保留当前内容。", substring = true))
            work.assertIsDisplayed()
            compose.onNodeWithTag("raven_error_state").assertDoesNotExist()
        }
    }

    @Test
    fun searchRetainsDateAndUsesTheCurrentSiteOrSelectedCrossSiteSources() {
        val requests = ConcurrentLinkedQueue<FeedRequest>()
        val fixture = BrowseFixture(onSearch = { requests.add(it) })
        val secondSite = BrowseFixture(siteId = SiteId.of("browse-search-second"), onSearch = { requests.add(it) })
        val singleQuery = "BrowseScopeSingle"
        val crossQuery = "BrowseScopeCross"
        val history = GlobalContext.get().get<SearchHistoryRepository>()
        try {
            withBrowseFixture(fixture = fixture, additionalSites = listOf(secondSite)) { scenario ->
                awaitTag("home_search_button").performClick()
                awaitTag("search_mode_single").assertIsSelected()
                awaitTag("site_switcher_pill")
                val filters = awaitTag("search_filters_button")
                filters.performClick()
                awaitTag("search_advanced_filter_button").performClick()
                awaitTag("advanced_search_filter_sheet")
                compose.onNodeWithText("取消").performScrollTo().performClick()
                filters.performClick()
                awaitTag("search_date_chip").performClick()
                awaitTag("date_range_from_input").performTextReplacement("20260101")
                compose.onNodeWithTag("date_range_apply_button").performScrollTo().performClick()
                filters.assertTextContains("筛选 1").assertIsSelected()
                filters.performClick()
                awaitTag("search_date_chip").assertTextContains("自 2026-01-01 起")
                awaitTag("search_scope_tag").performClick()
                filters.assertTextContains("筛选 2").performClick()
                awaitTag("search_sort_chip").performClick()
                awaitTag("search_sort_newest").performClick()
                filters.assertTextContains("筛选 3")
                submit(singleQuery, scenario)
                await(compose.onNodeWithText("$singleQuery 1:1"))
                assertEquals(setOf(fixture.id), requests.filter { it.query == singleQuery }.map { it.siteId }.toSet())
                val singleRequest = requests.first { it.query == singleQuery }
                assertEquals(SearchScope.TAG, singleRequest.scope)
                assertEquals(FeedSort.NEWEST, singleRequest.sort)

                awaitTag("search_mode_cross").performClick()
                val sources = awaitTag("cross_site_source_chip")
                sources.assertTextContains("来源 2 站").performClick()
                compose.onNodeWithTag("source_site_${fixture.id.value}").performScrollTo().performClick()
                await(compose.onNodeWithText("应用 · 1 个站点")).performClick()
                await(compose.onNodeWithText("来源 1 站"))
                filters.assertTextContains("筛选 2")
                submit(crossQuery, scenario)
                await(compose.onNodeWithText("$crossQuery 1:1"))
                assertEquals(setOf(secondSite.id), requests.filter { it.query == crossQuery }.map { it.siteId }.toSet())
                awaitTag("cross_site_progress_pill").performClick()
                awaitTag("cross_status_${secondSite.id.value}").performClick()
                awaitTag("cross_status_clear_filter").performClick()
                awaitTag("cross_site_results_grid")
                await(compose.onNodeWithContentDescription("返回")).performClick()
                await(compose.onNodeWithText("Home 1:1"))
            }
        } finally {
            runBlocking {
                history.removeEntry(SiteId.GLOBAL, singleQuery, SearchScope.TAG)
                history.removeEntry(SiteId.GLOBAL, crossQuery, SearchScope.TAG)
            }
        }
    }

    @Test
    fun switchingSitesReusesTheConfirmedQueryAndKeepsTheSearchControls() {
        val requests = ConcurrentLinkedQueue<FeedRequest>()
        val first = BrowseFixture(displayName = "First", onSearch = requests::add)
        val second = BrowseFixture(siteId = SiteId.of("switch-second"), displayName = "Second", onSearch = requests::add)
        val query = "SwitchQuery"
        withBrowseFixture(fixture = first, additionalSites = listOf(second)) { scenario ->
            awaitTag("home_search_button").performClick()
            submit(query, scenario)
            await(compose.onNodeWithText("$query 1:1"))
            listOf(second, first).forEach { site ->
                awaitTag("site_switcher_pill").performClick()
                awaitTag("site_tile_${site.id.value}").performClick()
                compose.waitUntil(15_000) { requests.lastOrNull()?.siteId == site.id }
                await(compose.onNodeWithText("$query 1:1"))
                awaitTag("search_query_field")
                compose.onNodeWithTag("search_discovery_panel").assertDoesNotExist()
            }
            assertEquals(listOf(first.id, second.id, first.id), requests.filter { it.query == query }.map { it.siteId })
        }
    }

    private fun submit(query: String, scenario: ActivityScenario<MainActivity>) {
        val field = await(compose.onNode(hasSetTextAction()))
        field.performTextReplacement(query)
        field.performImeAction()
        scenario.onActivity { activity ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
    }

    private fun awaitTag(tag: String) = await(compose.onNodeWithTag(tag))

    private fun await(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
        compose.waitUntil(15_000) { node.isDisplayed() }
        return node
    }
}
