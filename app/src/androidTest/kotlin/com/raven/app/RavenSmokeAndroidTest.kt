package com.raven.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso.pressBack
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

    val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)).around(composeRule)
    } else {
        RuleChain.outerRule(composeRule)
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForDisplayedTag(tag: String) = composeRule.onNodeWithTag(tag).also { node ->
        composeRule.waitUntil(timeoutMillis = 15_000L) { node.isDisplayed() }
    }

    @Test
    fun launchRendersHomeAndSwitchesAllFiveTopDestinations() {
        waitForTag("raven_adaptive_scaffold")
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("browse_home_screen").assertIsDisplayed()
        waitForDisplayedTag("raven_site_switcher_pill")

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
        waitForDisplayedTag("raven_site_switcher_pill").performClick()

        waitForTag("site_switcher_sheet")
        composeRule.onNodeWithTag("site_switcher_content").assertIsDisplayed()

        val inCategories = hasAnyAncestor(hasTestTag("site_switcher_categories"))
        val categoryBar = composeRule.onNode(hasScrollAction() and inCategories)
        fun selectCategory(label: String) {
            categoryBar.performScrollToNode(hasText(label))
            composeRule.onNode(hasText(label) and inCategories).assertIsDisplayed().performClick()
        }

        selectCategory("AV")
        composeRule.onNodeWithTag("site_tile_hohoj").assertIsDisplayed()
        composeRule.onNodeWithTag("site_tile_javmenu").assertIsDisplayed()
        val filter = composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("site_switcher_filter")))
        selectCategory("视频")
        filter.performTextInput("LEAKGALLERY.COM")
        composeRule.onNodeWithTag("site_tile_leakgallery").assertIsDisplayed()
        filter.performTextReplacement("COSPIE.XYZ")
        composeRule.onNodeWithTag("site_tile_cospie").assertDoesNotExist()
        filter.performTextReplacement("IWARA.TV")
        composeRule.onNodeWithTag("site_tile_iwara").assertIsDisplayed()
        filter.performTextClearance()
        selectCategory("ASMR")
        composeRule.onNodeWithTag("site_tile_asmr100").assertIsDisplayed()
        selectCategory("写真")
        composeRule.onNodeWithTag("site_tile_4khd").assertIsDisplayed()
        filter.performTextInput("FOAMGIRL.NET")
        composeRule.onNodeWithTag("site_tile_foamgirl").assertIsDisplayed()
        filter.performTextReplacement("4KUP.NET")
        composeRule.onNodeWithTag("site_tile_4kup").assertIsDisplayed()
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
        waitForDisplayedTag("raven_site_switcher_pill").performClick()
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
                            url = "https://www.mangacopy.com/comic/$work/chapter/$chapter", title = "${work.take(8)} 第${chapter}话",
                            kind = MediaKind.SERIAL_COMIC, currentPage = chapter + 1, totalPages = 20,
                            updatedAt = now + chapter, seriesId = work, seriesTitle = workTitle,
                            seriesUrl = "https://www.mangacopy.com/comic/$work",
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
    fun profileHistoryOpensDirectlyAndReturnsToProfile() {
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("nav_profile").performClick()
        waitForDisplayedTag("profile_history_row").performClick()
        waitForDisplayedTag("history_screen")
        pressBack()
        waitForDisplayedTag("profile_history_row")
    }

    @Test
    fun libraryTabsKeepDownloadAndFavoriteActionsAccessible() {
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("nav_library").performClick()
        waitForTag("library_hub_screen")

        composeRule.selectLibrarySection("离线下载")
        waitForTag("downloads_screen")
        waitForDisplayedTag("downloads_sync_disk_button")

        composeRule.selectLibrarySection("收藏")
        waitForTag("favorites_screen")
        waitForDisplayedTag("favorites_multiselect_button")

        composeRule.selectLibrarySection("片单")
        waitForTag("hub_watch_later_shelf")
        composeRule.selectLibrarySection("本地导入")
        waitForTag("local_library_screen")
        waitForDisplayedTag("local_import_cbz_button")
    }

    @Test
    fun navigateToSettingsDisplaysAppleHigGroupedSectionsAndHidesBottomNav() {
        waitForTag("browse_home_screen")

        val home = composeRule.onNodeWithTag("nav_home")
        val profile = composeRule.onNodeWithTag("nav_profile")
        val hasSideNavigation = home.getUnclippedBoundsInRoot().top != profile.getUnclippedBoundsInRoot().top
        composeRule.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_screen")

        composeRule.onNodeWithTag("profile_settings_button").performClick()
        waitForTag("settings_screen")
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()

        if (hasSideNavigation) home.assertIsDisplayed() else home.assertDoesNotExist()

        val split = composeRule.hasSettingsSidebar()
        if (!split) composeRule.onNodeWithTag("settings_startup_default_site_row").assertDoesNotExist()
        composeRule.openSettingsCategory("general")
        chooseStartupSiteInSettings(composeRule)
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_reduce_transparency"))
        composeRule.onNodeWithTag("settings_reduce_transparency").assertIsDisplayed()
        if (!split) pressBack()

        mapOf(
            "playback" to "settings_preferred_quality",
            "storage" to "settings_download_unmetered",
            "sync" to "settings_backup_restore_row",
        ).forEach { (category, row) ->
            composeRule.openSettingsCategory(category)
            composeRule.onNodeWithTag(row).assertIsDisplayed()
            if (!split) composeRule.onNodeWithTag("settings_back_button").performClick()
        }

        composeRule.onNodeWithTag("settings_back_button").performClick()
        waitForTag("profile_screen")
        home.assertIsDisplayed().performClick()
        waitForTag("home_site_functions_button")
        composeRule.onNodeWithTag("home_site_functions_button").performClick()
        waitForTag("site_quick_prefs_sheet")
        composeRule.onNodeWithTag("site_quick_prefs_sheet").assertIsDisplayed()
    }


    @Test
    fun settingsSearchNarrowsToRelevantControlsAndBackRestoresDirectory() {
        waitForTag("browse_home_screen")
        composeRule.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_settings_button")
        composeRule.onNodeWithTag("profile_settings_button").performClick()
        waitForTag("settings_search_field")
        val field = composeRule.onNode(hasSetTextAction() and hasTestTag("settings_search_field"))
        field.performTextReplacement("WebDAV")
        waitForTag("settings_lan_sync_row")
        composeRule.onNodeWithText("WebDAV 云同步").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_backup_restore_row").assertDoesNotExist()
        field.performTextReplacement("missing-setting-xyz")
        waitForTag("settings_search_empty")
        composeRule.onNodeWithTag("settings_back_button").performClick()
        waitForTag("settings_category_general")
        composeRule.onNodeWithTag("settings_search_empty").assertDoesNotExist()
    }
}
