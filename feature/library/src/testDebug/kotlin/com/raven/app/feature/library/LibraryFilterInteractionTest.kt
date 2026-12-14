package com.raven.app.feature.library

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryFilterInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun inboxFiltersShareOneRowAndSurviveLayoutSwitch() {
        val vm = showInbox()
        val unread = compose.onNodeWithTag("inbox_unread_filter_chip")
        val source = compose.onNodeWithText("来源")
        val site = compose.onNodeWithText("站点")
        val toggle = compose.onNodeWithTag("library_collection_layout_toggle")
        val rows = listOf(unread, source, site, toggle).map {
            it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y
        }
        assertEquals(1, rows.distinct().size)
        unread.performClick().assertIsSelected()
        source.performClick()
        compose.onNodeWithText("标签订阅 · 1 条未读").assertIsDisplayed().performClick()
        site.performClick()
        compose.onNodeWithText("港湾").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(InboxSourceFilter.TAG_SUBSCRIPTION, vm.uiState.value.inboxSourceFilter)
            assertEquals(SiteId("site-1"), vm.uiState.value.inboxSiteFilter)
        }
        toggle.performClick()
        compose.onNodeWithTag("subscription_update_list").assertIsDisplayed()
        compose.onNodeWithTag("inbox_mark_all_read_button").assertDoesNotExist()
        compose.onNodeWithText("清除筛选").assertIsDisplayed().performClick()
        compose.onNodeWithTag("inbox_mark_all_read_button").assertIsDisplayed()
        compose.onNodeWithText("站点").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(vm.uiState.value.hasInboxFilters)
            assertEquals(2, vm.uiState.value.inboxItems.size)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h800dp-night-mdpi")
    fun narrowLargeTextKeepsSiteAndSourceReachable() {
        val vm = showInbox(fontScale = 2f)
        val tabs = compose.onNodeWithTag("subscriptions_updates_pane_tabs").fetchSemanticsNode().boundsInRoot
        val rightTab = compose.onNodeWithText("订阅与追更").fetchSemanticsNode().boundsInRoot
        assertEquals(tabs.right, rightTab.right, 1f)
        assertEquals(tabs.width / 2, rightTab.width, 1f)
        compose.runOnIdle { vm.selectInboxSiteFilter(SiteId("unavailable-site-with-a-long-name")) }
        compose.onNodeWithText("unavailable-site-with-a-long-name").assertIsDisplayed().performClick()
        compose.onNodeWithText("全部站点").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(null, vm.uiState.value.inboxSiteFilter) }
        compose.onNodeWithText("来源").assertIsDisplayed().performClick()
        compose.onNodeWithText("作品追更").assertIsDisplayed().performClick()
        compose.onNodeWithTag("library_collection_layout_toggle").assertIsDisplayed()
    }

    @Test
    fun localImportExpandsOnlyOnRequestInPopulatedLibrary() {
        showLocalLibrary(totalCount = 2)
        compose.onNodeWithTag("local_import_folder_button").assertDoesNotExist()
        compose.onNodeWithText("导入").performClick()
        compose.onNodeWithTag("local_import_folder_button").assertIsDisplayed()
        compose.onNodeWithText("导入").performClick()
        compose.onNodeWithTag("local_import_folder_button").assertDoesNotExist()
    }

    @Test
    fun emptyLocalLibraryOffersEveryImportDirectly() {
        showLocalLibrary(totalCount = 0)
        listOf("cbz", "folder", "video", "novel").forEach { key ->
            compose.onNodeWithTag("local_import_${key}_button").assertIsDisplayed()
        }
    }

    private fun showLocalLibrary(totalCount: Int) {
        compose.setContent {
            RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                LocalLibraryControlsRow(
                    LocalLibraryUiState(totalCount = totalCount),
                    LocalLibraryFilterActions({}, {}, {}),
                    LocalImportPickers({}, {}, {}, {}),
                )
            }
        }
    }

    private fun showInbox(fontScale: Float = 1f): SubscriptionsViewModel {
        val sites = listOf("山谷", "港湾").mapIndexed { index, name ->
            FakeLibrarySitePlugin(
                SiteDescriptor(
                    id = SiteId("site-$index"),
                    displayName = name,
                    shortName = name,
                    defaultHost = "site-$index.example",
                    primaryKind = MediaKind.COMIC,
                ),
            )
        }
        val harness = LibraryTestHarness(UnconfinedTestDispatcher(), folder.newFolder(), plugins = sites)
        val updates = sites.mapIndexed { index, site ->
            val kind = if (index == 0) InboxSourceKind.TAG_SUBSCRIPTION else InboxSourceKind.SAVED_SEARCH
            val title = if (index == 0) "山海之间" else "来自远方的信"
            UpdateInboxItem(
                "id-$index", kind, "source-$index", site.descriptor.displayName,
                sampleMedia(site.descriptor.id, "book-$index", MediaKind.COMIC, title).copy(coverUrl = ""),
                discoveredAt = 1_700_000_000_000L,
            )
        }
        runBlocking { harness.subscriptionRepository.upsertInboxItems(updates) }
        val vm = SubscriptionsViewModel(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        val navigator = RecordingLibraryNavigator()
        compose.setContent {
            RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    LocalMotionReduced provides true,
                ) {
                    SubscriptionsUpdatesScreen(navigator, sharedViewModel = vm)
                }
            }
        }
        compose.onNodeWithTag("inbox_search_field").assertIsDisplayed()
        return vm
    }
}
