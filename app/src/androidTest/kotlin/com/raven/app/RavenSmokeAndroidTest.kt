package com.raven.app

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * End-to-end offline smoke tests running directly against the real [MainActivity] on an emulator
 * or device with zero external internet dependency.
 */
@RunWith(AndroidJUnit4::class)
class RavenSmokeAndroidTest {

    private val notificationPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(notificationPermissionRule)
        .around(composeRule)

    private fun waitForTag(tag: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun siteSwitcherPill() = composeRule.onNodeWithTag("raven_site_switcher_pill").also { pill ->
        composeRule.waitUntil(timeoutMillis = 15_000L) { pill.isDisplayed() }
    }

    @Test
    fun launchRendersHomeAndSwitchesAllFiveTopDestinations() {
        waitForTag("raven_adaptive_scaffold")
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("browse_home_screen").assertIsDisplayed()
        siteSwitcherPill().assertIsDisplayed()

        // Switch through Explore -> Search -> Library -> Profile -> Home
        composeRule.onNodeWithTag("nav_explore").performClick()
        waitForTag("browse_explore_screen")
        composeRule.onNodeWithTag("browse_explore_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_search").performClick()
        waitForTag("browse_search_screen")
        composeRule.onNodeWithTag("browse_search_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_library").performClick()
        waitForTag("library_hub_screen")
        composeRule.onNodeWithTag("library_hub_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_screen")
        composeRule.onNodeWithTag("profile_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_home").performClick()
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("browse_home_screen").assertIsDisplayed()
    }

    @Test
    fun siteSwitcherDisplaysGroupedSitesAndSwitchesCleanly() {
        waitForTag("browse_home_screen")
        siteSwitcherPill().performClick()

        waitForTag("site_switcher_sheet")
        composeRule.onNodeWithTag("site_switcher_content").assertIsDisplayed()

        val categoryBar = composeRule.onNodeWithTag("site_switcher_categories")
        fun selectCategory(label: String) {
            categoryBar.performScrollToNode(hasText(label))
            composeRule.onNode(hasText(label) and hasAnyAncestor(hasTestTag("site_switcher_categories")))
                .performClick()
        }

        selectCategory("AV")
        composeRule.onNodeWithTag("site_tile_hohoj").assertIsDisplayed()
        composeRule.onNodeWithTag("site_tile_javmenu").assertIsDisplayed()
        val filter = composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("site_switcher_filter")))
        selectCategory("视频")
        filter.performTextInput("LEAKGALLERY.COM")
        composeRule.onNodeWithTag("site_tile_leakgallery").assertIsDisplayed()
        filter.performTextReplacement("COSPIE.XYZ")
        composeRule.onNodeWithTag("site_tile_cospie").assertIsDisplayed()
        filter.performTextClearance()
        selectCategory("ASMR")
        composeRule.onNodeWithTag("site_tile_asmr100").assertIsDisplayed()
        composeRule.onNodeWithTag("site_tile_asmrpleasure").assertIsDisplayed()
        selectCategory("写真")
        composeRule.onNodeWithTag("site_tile_4khd").assertIsDisplayed()
        filter.performTextInput("FOAMGIRL.NET")
        composeRule.onNodeWithTag("site_tile_foamgirl").assertIsDisplayed()
        filter.performTextReplacement("NUDEBIRD.BIZ")
        composeRule.onNodeWithTag("site_tile_nudebird").assertIsDisplayed()
        filter.performTextReplacement("no-such-site")
        composeRule.onNodeWithTag("site_switcher_no_results").assertIsDisplayed()
        filter.performTextClearance()

        selectCategory("漫画")
        composeRule.onNodeWithTag("site_tile_nhentai").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("site_switcher_sheet").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("browse_home_screen").assertIsDisplayed()

        // Switch back to default video site (r34v) to keep state clean
        siteSwitcherPill().performClick()
        waitForTag("site_switcher_sheet")
        selectCategory("视频")
        composeRule.onNodeWithTag("site_tile_r34v").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("site_switcher_sheet").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("browse_home_screen").assertIsDisplayed()
    }

    @Test
    fun serialHistoryShowsOneWorkAndTheMostRecentChapter() {
        waitForTag("browse_home_screen")
        val repository = GlobalContext.get().get<HistoryRepository>()
        val work = UUID.randomUUID().toString()
        val workTitle = "连载历史测试 $work"
        val now = System.currentTimeMillis()
        try {
            runBlocking {
                for (chapter in 1..2) {
                    repository.saveReadingProgress(
                        ReadingProgress(
                            siteId = SiteId.MANGACOPY, mediaId = "$work:$chapter",
                            url = "https://example.org/comic/$work/chapter/$chapter", title = "${work.take(8)} 第${chapter}话",
                            kind = MediaKind.SERIAL_COMIC, currentPage = chapter + 1, totalPages = 20,
                            updatedAt = now + chapter, seriesId = work, seriesTitle = workTitle,
                            seriesUrl = "https://example.org/comic/$work",
                        ),
                    )
                }
            }
            composeRule.onNodeWithTag("nav_profile").performClick()
            waitForTag("profile_list")
            composeRule.onNodeWithTag("profile_list").performScrollToNode(hasTestTag("profile_history_row"))
            composeRule.onNodeWithTag("profile_history_row").performClick()
            waitForTag("history_screen")
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText(workTitle).fetchSemanticsNodes().size == 1
            }
            composeRule.onNodeWithText(workTitle).assertIsDisplayed()
            composeRule.onNodeWithText("${work.take(8)} 第2话", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("${work.take(8)} 第1话", substring = true).assertDoesNotExist()
        } finally {
            runBlocking { repository.removeReadingHistory(SiteId.MANGACOPY, work) }
        }
    }

    @Test
    fun libraryTabsKeepDownloadAndFavoriteActionsAccessible() {
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("nav_library").performClick()
        waitForTag("library_hub_screen")

        composeRule.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("离线下载")).performClick()
        waitForTag("downloads_screen")
        composeRule.onNodeWithTag("downloads_sync_disk_button").assertIsDisplayed()

        composeRule.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("收藏与片单")).performClick()
        composeRule.onNode(hasAnyAncestor(hasTestTag("library_shelves_pane_tabs")) and hasText("全部收藏")).performClick()
        waitForTag("favorites_screen")
        composeRule.onNodeWithTag("favorites_multiselect_button").assertIsDisplayed()

        composeRule.onNode(hasAnyAncestor(hasTestTag("library_shelves_pane_tabs")) and hasText("片单")).performClick()
        waitForTag("hub_watch_later_shelf")
        composeRule.onNode(hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("本地导入")).performClick()
        waitForTag("local_library_screen")
        composeRule.onNodeWithTag("local_import_cbz_button").assertIsDisplayed()
    }

    @Test
    fun navigateToSettingsDisplaysAppleHigGroupedSectionsAndHidesBottomNav() {
        waitForTag("browse_home_screen")

        composeRule.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_screen")

        composeRule.onNodeWithTag("profile_settings_button").performClick()
        waitForTag("settings_screen")
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()

        // Sub-routes hide the primary bottom/rail navigation chrome
        composeRule.onNodeWithTag("nav_home").assertDoesNotExist()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_startup_default_site_row"))
        composeRule.onNodeWithTag("settings_startup_default_site_row").performClick()
        waitForTag("settings_startup_default_site_sheet")
        composeRule.onNodeWithTag("settings_startup_default_site_mangacopy")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("settings_startup_default_site_sheet").fetchSemanticsNodes().isEmpty()
        }

        // Restore the non-overriding default so this test does not affect later cold launches.
        composeRule.onNodeWithTag("settings_startup_default_site_row").performClick()
        waitForTag("settings_startup_default_site_sheet")
        composeRule.onNodeWithTag("settings_startup_default_site_remember").performClick()

        // Verify Apple HIG grouped sections render across Settings list
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("通用与外观"))
        composeRule.onNodeWithTag("settings_reduce_transparency").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("视频播放"))
        composeRule.onNodeWithText("视频播放").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("下载、存储与缓存"))
        composeRule.onNodeWithText("下载、存储与缓存").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("数据与关于"))
        composeRule.onNodeWithTag("settings_backup_restore_row").assertIsDisplayed()

        // Navigate back to Profile and confirm top-level navigation reappears
        composeRule.onNodeWithTag("settings_back_button").performClick()
        waitForTag("profile_screen")
        composeRule.onNodeWithTag("nav_home").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_home").performClick()
        waitForTag("home_site_functions_button")
        composeRule.onNodeWithTag("home_site_functions_button").performClick()
        waitForTag("site_quick_prefs_sheet")
        composeRule.onNodeWithTag("site_quick_prefs_sheet").assertIsDisplayed()
    }
}
