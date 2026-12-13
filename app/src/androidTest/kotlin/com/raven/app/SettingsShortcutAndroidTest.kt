package com.raven.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Rule
import org.junit.Test

class SettingsShortcutAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun accountShortcutExpandsSiteAccounts() {
        open(RavenRoute.Settings(section = "accounts")).use {
            compose.waitUntil(15_000) { compose.onNodeWithTag("settings_account_site_r34v").isDisplayed() }
            compose.onNodeWithTag("settings_manage_accounts_toggle").assertIsDisplayed()
        }
    }

    @Test
    fun diagnosticsShortcutReturnsToSitesAndStaysDismissedAfterRecreation() {
        open(RavenRoute.Settings(diagnosticsSiteId = SiteId.R34V.value)).use { scenario ->
            val sheet = compose.onNodeWithTag("settings_diagnostics_sheet")
            val row = compose.onNodeWithTag("settings_network_diagnostics_row")
            compose.waitUntil(15_000) { sheet.isDisplayed() }
            pressSystemBackOnDialog()
            compose.waitUntil(10_000) { !sheet.isDisplayed() && row.isDisplayed() }
            scenario.recreate()
            compose.waitUntil(15_000) { row.isDisplayed() }
            sheet.assertDoesNotExist()
        }
    }

    private fun open(route: RavenRoute.Settings): ActivityScenario<MainActivity> = ActivityScenario.launch(
        MainActivityIntentContract.createNavigateIntent(ApplicationProvider.getApplicationContext(), route),
    )
}
