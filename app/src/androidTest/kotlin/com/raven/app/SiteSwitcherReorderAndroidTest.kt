package com.raven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode
import com.raven.app.feature.browse.SiteSwitcherActions
import com.raven.app.feature.browse.SiteSwitcherDrawerContent
import com.raven.app.feature.browse.SiteSwitcherState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SiteSwitcherReorderAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun categoryShowsOnlyMatchingPinsAndReorderPreservesOtherSlots() {
        val video = SiteDescriptor(SiteId.R34V, "A", primaryKind = MediaKind.VIDEO, defaultHost = "a.test")
        val comic = SiteDescriptor(SiteId.EHENTAI, "B", primaryKind = MediaKind.COMIC, defaultHost = "b.test")
        val other = SiteDescriptor(SiteId.IWARA, "C", primaryKind = MediaKind.VIDEO, defaultHost = "c.test")
        val hidden = SiteId.HANIME1
        var pins by mutableStateOf(listOf(video.id, comic.id, hidden, other.id))
        var dynamic by mutableStateOf(false)
        compose.setContent {
            RavenTheme(themeMode = if (dynamic) ThemeMode.LIGHT else ThemeMode.DARK) {
                SiteSwitcherDrawerContent(
                    state = SiteSwitcherState(
                        sites = listOf(video, comic, other), activeSiteId = video.id,
                        pinnedSiteIds = pins, dynamicSiteSorting = dynamic,
                    ),
                    actions = SiteSwitcherActions(
                        onReorderPinnedSites = { pins = it },
                        onTogglePinSite = { id -> pins = if (id in pins) pins - id else pins + id },
                    ),
                )
            }
        }
        fun category(label: String) = compose.onNode(
            hasText(label) and hasAnyAncestor(hasTestTag("site_switcher_categories")),
        ).performClick()
        val reorderable = hasTestTag("site_tile_iwara") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        compose.onNodeWithText("漫画 · b.test").assertIsDisplayed()
        category("视频")
        compose.onNodeWithText("漫画 · b.test").assertDoesNotExist()
        compose.onNodeWithTag("site_switcher_pinned_header").assertIsDisplayed()
        val move = compose.onNode(reorderable).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == "上移 C" }
        compose.runOnIdle { assertTrue(move.action()) }
        category("全部")
        compose.onNodeWithText("漫画 · b.test").assertIsDisplayed()
        val reordered = compose.runOnIdle { pins }
        val reopened = persistAndReopen(reordered)
        compose.runOnIdle {
            assertEquals(listOf(other.id, comic.id, hidden, video.id), reordered)
            assertEquals(reordered, reopened)
            pins = reopened
            dynamic = true
        }
        compose.onNode(reorderable).assertDoesNotExist()
        category("漫画")
        compose.onNodeWithText("漫画 · b.test").assertIsDisplayed().performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf(other.id, hidden, video.id), pins) }
        compose.onNodeWithTag("site_switcher_pinned_header").assertDoesNotExist()
        compose.onNodeWithTag("site_tile_ehentai").assertIsDisplayed()
    }

    private fun persistAndReopen(order: List<SiteId>): List<SiteId> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("switcher-", ".preferences_pb", context.cacheDir)
        suspend fun <T> withSettings(action: suspend (SettingsDataStore) -> T): T {
            val job = SupervisorJob()
            try {
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
                return action(SettingsDataStore(store))
            } finally {
                job.cancelAndJoin()
            }
        }
        try {
            withSettings { it.sites.setPinnedSiteIds(order) }
            withSettings { it.readPersistedSettings().pinnedSiteIds }
        } finally {
            file.delete()
        }
    }

    @Test
    fun movingPinnedSitePreservesHiddenPinsAndUpdatesAvailableActions() {
        val first = SiteDescriptor(SiteId.R34V, "First", primaryKind = MediaKind.VIDEO, defaultHost = "first.test")
        val second = SiteDescriptor(SiteId.IWARA, "Second", primaryKind = MediaKind.VIDEO, defaultHost = "second.test")
        val hidden = SiteId.of("unavailable")
        var order by mutableStateOf(listOf(first.id, hidden, second.id))
        compose.setContent {
            RavenTheme {
                SiteSwitcherDrawerContent(
                    state = SiteSwitcherState(
                        sites = listOf(first, second),
                        activeSiteId = first.id,
                        pinnedSiteIds = order,
                        dynamicSiteSorting = false,
                    ),
                    actions = SiteSwitcherActions(
                        onSelectSite = {}, onTogglePinSite = {}, onReorderPinnedSites = { order = it },
                    ),
                )
            }
        }
        fun actions() = compose.onNode(
            hasTestTag("site_tile_${second.id.value}") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions),
        ).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val moveUp = actions().single { it.label == "上移 Second" }
        compose.runOnIdle { assertTrue(moveUp.action()) }
        compose.waitForIdle()
        assertEquals(listOf(second.id, hidden, first.id), order)
        assertEquals(listOf("下移 Second"), actions().map { it.label })
    }
}
