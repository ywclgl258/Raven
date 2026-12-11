package com.raven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.SiteSwitcherActions
import com.raven.app.feature.browse.SiteSwitcherDrawerContent
import com.raven.app.feature.browse.SiteSwitcherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SiteSwitcherReorderAndroidTest {
    @get:Rule val compose = createComposeRule()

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
