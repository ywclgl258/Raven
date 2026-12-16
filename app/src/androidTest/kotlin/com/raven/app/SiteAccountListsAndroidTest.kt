package com.raven.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.feature.settings.SiteAccessCheck
import com.raven.app.feature.settings.SiteAccountScreenContent
import com.raven.app.feature.settings.SiteAccountUiState
import com.raven.app.sites.comic.EhentaiSitePlugin
import com.raven.app.sites.comic.ExhentaiSitePlugin
import com.raven.app.sites.video.HanimeSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SiteAccountListsAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val sessions = InMemorySiteSessionStore()
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest) = error("No private prefetch")
    }

    @Test
    fun accountRowsOpenTheDeclaredFeedAndDisappearAtLogout() {
        val hanime = HanimeSitePlugin(http, sessions)
        val state = mutableStateOf(account(hanime))
        var opened: RavenRoute.SiteFeed? = null
        val navigator = object : SettingsNavigator by TestSettingsNavigator {
            override fun openSiteFeed(route: RavenRoute.SiteFeed) { opened = route }
        }
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SiteAccountScreenContent(
                    uiState = state.value, navigator = navigator, onUsernameChange = {}, onPasswordChange = {},
                    onLogin = {}, onCookieInputChange = {}, onImportCookies = {}, onLogout = {}, onConfirmAge = {},
                )
            }
        }
        val cases = listOf(
            hanime to listOf("my_likes", "my_saves", "my_subscriptions"),
            IwaraSitePlugin(http, sessions) to listOf("subscriptions", "subscriptions-images"),
            EhentaiSitePlugin(http, sessions) to listOf("watched"),
            ExhentaiSitePlugin(http, sessions) to listOf("watched"),
        )
        for ((plugin, ids) in cases) {
            val signedIn = account(plugin)
            compose.runOnIdle { state.value = signedIn }
            if (signedIn.requiresAuthGate) {
                compose.onNodeWithText("原站账号").assertDoesNotExist()
                compose.runOnIdle { state.value = signedIn.copy(accessCheckResult = SiteAccessCheck.Granted(1)) }
            }
            for (id in ids) {
                val tag = "account_list_$id"
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
                val section = plugin.descriptor.sections.single { it.id == id }
                compose.runOnIdle {
                    val route = requireNotNull(opened)
                    assertEquals(plugin.id.value, route.siteId)
                    assertEquals(id, route.section)
                    assertEquals(section.mediaKind?.name, route.mediaKind)
                    assertEquals(section.title, route.title)
                    opened = null
                }
            }
            compose.runOnIdle { state.value = signedIn.copy(authState = AuthState(false)) }
            compose.onNodeWithText("原站账号").assertDoesNotExist()
        }
    }

    private fun account(plugin: SitePlugin) = SiteAccountUiState(
        siteId = plugin.id, site = plugin.descriptor, authMode = plugin.authProvider.mode,
        requiresAuthGate = plugin.authProvider.requiresAuthGate, authState = AuthState(true, epoch = 1),
    )
}
