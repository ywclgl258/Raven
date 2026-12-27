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
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.feature.settings.SiteAccessCheck
import com.raven.app.feature.settings.SiteAccountScreenContent
import com.raven.app.feature.settings.SiteAccountUiState
import com.raven.app.sites.audio.Asmr100SitePlugin
import com.raven.app.sites.comic.EhentaiSitePlugin
import com.raven.app.sites.comic.ExhentaiSitePlugin
import com.raven.app.sites.comic.MangacopySitePlugin
import com.raven.app.sites.comic.RelamanhuaSitePlugin
import com.raven.app.sites.novel.CopynovelSitePlugin
import com.raven.app.sites.video.HanimeSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import com.raven.app.sites.video.R34vSitePlugin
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
                    onFolders = {
                        val folders = AccountFolderPage(listOf(AccountFolder("opaque", "Private name")), it, false)
                        state.value = state.value.copy(folderPage = folders)
                    },
                    onLogin = {}, onCookieInputChange = {}, onImportCookies = {}, onLogout = {}, onConfirmAge = {},
                )
            }
        }
        val shelves = listOf("bookshelf", "reading-history")
        val galleries = listOf("watched", "favorites")
        val cases = listOf(
            hanime to listOf("my_likes", "my_saves", "my_subscriptions"),
            IwaraSitePlugin(http, sessions) to listOf("subscriptions", "subscriptions-images", "favorites", "favorites-images"),
            R34vSitePlugin(http, sessions) to listOf("favorites", "watch-later"),
            EhentaiSitePlugin(http, sessions) to galleries,
            ExhentaiSitePlugin(http, sessions) to galleries,
            MangacopySitePlugin(http, sessions) to shelves,
            RelamanhuaSitePlugin(http, sessions) to shelves,
            CopynovelSitePlugin(http, sessions) to shelves,
            Asmr100SitePlugin(http, sessions) to listOf(
                "favourites", "progress-marked", "progress-listening", "progress-listened", "progress-replay", "progress-postponed",
            ),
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
                clickTag(tag)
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
            signedIn.folderSection?.let { section ->
                clickTag("account_folders")
                clickTag("account_folder_0")
                compose.runOnIdle {
                    val route = requireNotNull(opened)
                    assertEquals(section.id, route.section)
                    assertEquals("opaque", route.category)
                    assertEquals(section.title, route.title)
                    opened = null
                }
            }
            compose.runOnIdle { state.value = signedIn.copy(authState = AuthState(false)) }
            compose.onNodeWithTag("account_folders").assertDoesNotExist()
            compose.onNodeWithText("原站账号").assertDoesNotExist()
        }
    }

    private fun clickTag(tag: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
    }

    private fun account(plugin: SitePlugin) = SiteAccountUiState(
        folderSection = plugin.accountFolders?.section,
        siteId = plugin.id, site = plugin.descriptor, authMode = plugin.authProvider.mode,
        requiresAuthGate = plugin.authProvider.requiresAuthGate, authState = AuthState(true, epoch = 1),
    )

    @Test
    fun folderPaginationRetriesPageInPlaceAndPreservesOpaqueId() {
        val iwara = IwaraSitePlugin(http, sessions)
        val state = mutableStateOf(account(iwara))
        var opened: RavenRoute.SiteFeed? = null
        var page2Attempts = 0
        val navigator = object : SettingsNavigator by TestSettingsNavigator {
            override fun openSiteFeed(route: RavenRoute.SiteFeed) { opened = route }
        }
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SiteAccountScreenContent(
                    uiState = state.value, navigator = navigator, onUsernameChange = {}, onPasswordChange = {},
                    onFolders = { page ->
                        when (page) {
                            0 -> state.value = state.value.copy(folderPage = null, folderErrorPage = null, folderErrorMessage = null)
                            1 -> state.value = state.value.copy(
                                folderPage = AccountFolderPage(listOf(AccountFolder("opaque-p1", "Page1 Folder")), 1, more = true),
                                folderErrorPage = null,
                                folderErrorMessage = null,
                            )
                            2 -> {
                                page2Attempts++
                                if (page2Attempts == 1) {
                                    state.value = state.value.copy(folderErrorPage = 2, folderErrorMessage = "网络暂不可用，请稍后重试")
                                } else {
                                    state.value = state.value.copy(
                                        folderPage = AccountFolderPage(listOf(AccountFolder("opaque-p2", "Page2 Folder")), 2, more = false),
                                        folderErrorPage = null,
                                        folderErrorMessage = null,
                                    )
                                }
                            }
                        }
                    },
                    onLogin = {}, onCookieInputChange = {}, onImportCookies = {}, onLogout = {}, onConfirmAge = {},
                )
            }
        }

        clickTag("account_folders")
        compose.onNodeWithText("Page1 Folder").assertIsDisplayed()
        clickTag("account_next")
        compose.onNodeWithText("Page1 Folder").assertIsDisplayed()
        clickTag("account_folder_retry")
        compose.onNodeWithText("Page2 Folder").assertIsDisplayed()
        clickTag("account_folder_0")
        compose.runOnIdle {
            val route = requireNotNull(opened)
            assertEquals("opaque-p2", route.category)
        }
    }
}
