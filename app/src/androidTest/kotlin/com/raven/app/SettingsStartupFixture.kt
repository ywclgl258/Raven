package com.raven.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.koin.core.context.GlobalContext

internal fun ComposeTestRule.hasSettingsSidebar(): Boolean =
    onAllNodesWithTag("settings_category_list").fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.openSettingsCategory(category: String) {
    val list = if (hasSettingsSidebar()) "settings_category_list" else "settings_list"
    val tag = "settings_category_$category"
    onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
    onNodeWithTag(tag).performClick()
}

internal fun chooseStartupSiteInSettings(compose: ComposeTestRule) {
    val preferences = GlobalContext.get().get<PreferencesRepository>()
    val original = runBlocking { preferences.currentSettings().startupDefaultSiteId }
    compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_startup_default_site_row"))
    compose.onNodeWithTag("settings_startup_default_site_row").performClick()
    val sheet = compose.onAllNodesWithTag("settings_startup_default_site_sheet")
    compose.waitUntil(timeoutMillis = 15_000L) { sheet.fetchSemanticsNodes().isNotEmpty() }
    try {
        compose.onNodeWithTag("settings_startup_default_site_mangacopy").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000L) { sheet.fetchSemanticsNodes().isEmpty() }
        assertEquals(SiteId.MANGACOPY, runBlocking { preferences.currentSettings().startupDefaultSiteId })
    } finally {
        runBlocking { preferences.sites.setStartupDefaultSiteId(original) }
    }
}
