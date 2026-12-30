package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.directorySections
import com.raven.app.core.sitespi.feedSections
import com.raven.app.feature.browse.BrowseCardBundle
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.browse.ChannelAccess
import com.raven.app.feature.browse.HomeFeedActions
import com.raven.app.feature.browse.HomeScreenContent
import com.raven.app.feature.browse.HomeUiState
import com.raven.app.feature.browse.SiteFeedActions
import com.raven.app.feature.browse.SiteFeedScreenContent
import com.raven.app.feature.browse.SiteFeedUiState
import com.raven.app.feature.browse.SiteFunctionsScreen
import com.raven.app.feature.browse.SiteSwitcherActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class SiteChannelsAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun everyRegisteredSiteOpensItsOwnFeedsDirectoriesAndSearch() {
        val plugins = GlobalContext.get().get<SiteRegistry>().allPlugins()
        assertEquals(SiteId.ALL_LIVE, plugins.map { it.id })
        var selected by mutableStateOf(plugins.first().id)
        val navigator = ChannelNavigator()
        compose.setContent {
            RavenTheme {
                key(selected) { SiteFunctionsScreen(RavenRoute.SiteFunctions(selected.value), navigator) }
            }
        }
        for (plugin in plugins) {
            compose.runOnIdle { selected = plugin.id }
            val list = compose.onNodeWithTag("site_channel_list").assertIsDisplayed()
            val offline = compose.onNodeWithTag("site_offline_downloads")
            val capabilities = plugin.descriptor.capabilities
            if (plugin.descriptor.supportedKinds.any { it.isVideo || it.isGallery }) {
                offline.assertIsDisplayed().performClick()
                compose.runOnIdle { assertEquals(RavenRoute.Downloads(siteId = plugin.id.value), navigator.last) }
            } else {
                offline.assertDoesNotExist()
            }
            val nativeRows = listOf(
                Triple("site_native_video_downloads", SiteCapability.NATIVE_VIDEO_DOWNLOADS in capabilities, MediaKind::isVideo),
                Triple("site_native_gallery_downloads", capabilities.any {
                    it == SiteCapability.ORIGINAL_IMAGES || it == SiteCapability.NATIVE_GALLERY_ARCHIVES
                }, MediaKind::isGallery),
                Triple("site_native_audio_downloads", SiteCapability.NATIVE_AUDIO_DOWNLOADS in capabilities, MediaKind::isAudio),
            )
            for ((tag, supported, matches) in nativeRows) {
                val action = compose.onNodeWithTag(tag)
                if (supported) {
                    list.performScrollToNode(hasTestTag(tag))
                    action.assertIsDisplayed().performClick()
                    compose.runOnIdle {
                        val route = navigator.last as RavenRoute.SiteFeed
                        assertEquals(plugin.id.value, route.siteId)
                        val target = plugin.feedSections().single { it.id == route.section }
                        assertTrue(matches(target.mediaKind ?: plugin.descriptor.primaryKind))
                    }
                } else {
                    action.assertDoesNotExist()
                }
            }
            val feed = plugin.feedSections().first()
            val tag = "site_channel_feed:${feed.id}"
            list.performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performClick()
            compose.runOnIdle {
                val route = navigator.last as RavenRoute.SiteFeed
                assertEquals(plugin.id.value, route.siteId)
                assertEquals(feed.id, route.section)
                assertEquals(feed.category.ifBlank { null }, route.category)
                assertEquals(feed.mediaKind?.name, route.mediaKind)
            }
            plugin.directorySections().firstOrNull()?.let { directory ->
                val directoryTag = "site_channel_directory:${directory.id}"
                list.performScrollToNode(hasTestTag(directoryTag))
                compose.onNodeWithTag(directoryTag).performClick()
                compose.runOnIdle { assertEquals(RavenRoute.SiteDirectory(plugin.id.value, directory.id), navigator.last) }
            }
            val search = compose.onNodeWithContentDescription("搜索本站")
            if (plugin.searchSource != null) {
                search.performClick()
                compose.runOnIdle { assertEquals(RavenRoute.Search(sourceSiteId = plugin.id.value), navigator.last) }
            } else {
                search.assertDoesNotExist()
            }
        }
    }

    @Test
    fun localFilterSurvivesDetailAndClearingRestoresTheOriginalPage() {
        val plugin = BrowseFixture()
        val items = (1..2).flatMap { page -> (1..20).map { BrowseFixture.item("Home", page, it) } }
        val state = SiteFeedUiState(
            site = plugin.descriptor, effectiveMediaKind = MediaKind.COMIC, currentPage = 2,
            items = items, isLoading = false,
        )
        val navigator = ChannelNavigator()
        compose.setContent {
            RavenTheme {
                val screens = rememberSaveableStateHolder()
                if (navigator.last == null) screens.SaveableStateProvider("feed") {
                    SiteFeedScreenContent(state, plugin, navigator, SiteFeedActions(), BrowseCardBundle(), null, {})
                }
            }
        }
        compose.onNodeWithTag("browse_gallery_grid").performScrollToIndex(39)
        val anchor = compose.onNodeWithText("Home 2:19").assertIsDisplayed()
        val initial = anchor.fetchSemanticsNode().positionInRoot.y
        compose.onNodeWithContentDescription("筛选已加载内容").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Home-1-13")
        compose.onNodeWithText("查看 1 项").performScrollTo().performClick()
        val result = compose.onNodeWithText("Home 1:13").assertIsDisplayed()
        result.performClick()
        compose.runOnIdle {
            assertEquals("Home-1-13", (navigator.last as RavenRoute.GalleryDetail).mediaId)
            navigator.last = null
        }
        result.assertIsDisplayed()
        compose.onNodeWithText("清除").performClick()
        assertEquals(initial, anchor.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    fun audioCardSaveActionOpensTheOwningWorksTrackPicker() {
        val site = GlobalContext.get().get<SiteRegistry>().require(SiteId.ASMR100).descriptor
        val work = MediaItem(site.id, "RJ1234", "https://www.asmr-100.com/work/RJ1234", MediaKind.AUDIO, "Sample audio")
        val navigator = ChannelNavigator()
        compose.setContent {
            RavenTheme {
                homeContent(
                    uiState = HomeUiState(activeSite = site, allSites = listOf(site), primaryItems = listOf(work), isLoading = false),
                    navigator = navigator,
                )
            }
        }
        compose.onNodeWithText(work.title).performTouchInput { longClick() }
        compose.onNodeWithText("保存原站音轨").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(RavenRoute.AudioWork(site.id.value, work.id, work.url, work.title, showDownloadOptions = true), navigator.last)
        }
    }

    @Test
    fun accountShortcutsFollowTheMediaSelectorWhileLoadingAndInBothHomeLayouts() {
        val site = GlobalContext.get().get<SiteRegistry>().require(SiteId.IWARA).descriptor
        val navigator = ChannelNavigator()
        var state by mutableStateOf(
            HomeUiState(
                activeSite = site,
                allSites = listOf(site),
                mediaKind = MediaKind.VIDEO,
                mediaKinds = listOf(MediaKind.VIDEO, MediaKind.PHOTO),
            ),
        )
        compose.setContent { RavenTheme { homeContent(state, navigator) } }

        fun checkFirstRow() {
            val selector = compose.onNodeWithText("图库").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val account = compose.onNodeWithTag("home_site_account").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("selector=$selector, account=$account", account.top in selector.bottom..(selector.bottom + selector.height))
        }

        compose.onNodeWithTag("cinema_home_skeleton").assertIsDisplayed()
        checkFirstRow()
        val work = MediaItem(site.id, "work", "https://example.test/work", MediaKind.VIDEO, "Sample work")
        for (kind in listOf(MediaKind.VIDEO, MediaKind.PHOTO)) {
            compose.runOnIdle { state = state.copy(isLoading = false, mediaKind = kind, primaryItems = listOf(work.copy(kind = kind))) }
            compose.onNodeWithTag(if (kind == MediaKind.VIDEO) "cinema_home_list" else "gallery_masonry_grid").assertIsDisplayed()
            checkFirstRow()
        }
    }

    @Test
    fun audioHomeKeepsAccountListsReachableDuringFeedFailure() {
        val plugin = GlobalContext.get().get<SiteRegistry>().require(SiteId.ASMR100)
        val site = plugin.descriptor
        val navigator = ChannelNavigator()
        var state by mutableStateOf(
            HomeUiState(
                activeSite = site, allSites = listOf(site), isLoading = true,
                accountSections = site.sections.filter { it.requiresAuth && !it.isDirectory },
                accountFolder = plugin.accountFolders?.section,
                channelAccess = ChannelAccess(isAuthenticated = true),
            ),
        )
        compose.setContent { RavenTheme { homeContent(state, navigator) } }
        compose.onNodeWithTag("home_channel_favourites").assertIsDisplayed().performClick()
        compose.runOnIdle {
            val route = navigator.last as RavenRoute.SiteFeed
            assertEquals(site.id.value, route.siteId)
            assertEquals("favourites", route.section)
            state = state.copy(isLoading = false, errorMessage = "网络连接失败")
        }
        compose.onNodeWithTag("home_account_folders").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(RavenRoute.SiteAccount(site.id.value, openFolders = true), navigator.last)
        }
        compose.onNodeWithTag("home_channel_progress-listened").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("progress-listened", (navigator.last as RavenRoute.SiteFeed).section) }
    }

    @Test
    fun homeErrorStillRoutesLoginAgeConfirmationAndSiteChallenge() {
        val site = SiteDescriptor(SiteId.of("browse-access-test"), "Access test", primaryKind = MediaKind.COMIC, defaultHost = "example.test")
        var state by mutableStateOf(HomeUiState(activeSite = site, allSites = listOf(site), isLoading = false, authGateRequired = true))
        val navigator = ChannelNavigator()
        compose.setContent {
            RavenTheme {
                homeContent(
                    uiState = state,
                    navigator = navigator,
                )
            }
        }
        compose.onNodeWithTag("auth_gate_login_button").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(RavenRoute.SiteAccount(site.id.value), navigator.last)
            navigator.last = null
            state = state.copy(activeSite = site.copy(capabilities = setOf(SiteCapability.AGE_CONFIRMATION)))
        }
        compose.onNodeWithTag("auth_gate_age_confirmation_button").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(RavenRoute.SiteAccount(site.id.value), navigator.last)
            state = state.copy(
                activeSite = site.copy(capabilities = setOf(SiteCapability.CHALLENGE_VERIFICATION)),
                authGateRequired = false,
                errorMessage = "站点要求完成人机验证。",
            )
        }
        compose.onNodeWithText("打开安全验证").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(site.id, navigator.challengeSite) }
    }

    @Test
    fun largeTextHomeRetriesFromEmptyAndErrorThenOpensTheVisibleFirstCard() {
        val site = SiteDescriptor(SiteId("home-retry"), "首页", primaryKind = MediaKind.VIDEO, defaultHost = "example.test")
        val first = MediaItem(site.id, "first", "https://example.test/first", MediaKind.VIDEO, "第一部作品")
        var state by mutableStateOf(HomeUiState(activeSite = site, allSites = listOf(site), isLoading = false))
        val navigator = ChannelNavigator()
        compose.setContent {
            RavenTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)) {
                    homeContent(state, navigator) {
                        state = if (state.errorMessage == null) state.copy(errorMessage = "网络连接失败")
                        else state.copy(primaryItems = listOf(first), errorMessage = null)
                    }
                }
            }
        }
        compose.onNodeWithText("暂无推荐视频").assertIsDisplayed()
        compose.onNodeWithText("重新加载").performScrollTo().performClick()
        compose.onNodeWithTag("raven_error_retry").performScrollTo().performClick()
        val toolbar = compose.onNodeWithTag("home_site_functions_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val card = compose.onNodeWithTag("raven_video_card_${first.id}").assertIsDisplayed().assertHasClickAction()
        val bounds = card.fetchSemanticsNode().boundsInRoot
        assertTrue("toolbar=$toolbar, card=$bounds", bounds.top >= toolbar.bottom && bounds.height > 0)
        compose.onNodeWithText(first.title).assertIsDisplayed()
        card.performClick()
        compose.runOnIdle {
            assertEquals(RavenRoute.VideoDetail(site.id.value, first.id, first.url, first.title, first.coverUrl), navigator.last)
        }
    }

    @Composable
    private fun homeContent(
        uiState: HomeUiState,
        navigator: BrowseNavigator,
        onRefresh: () -> Unit = {},
    ) {
        val actionTarget = remember { mutableStateOf<MediaItem?>(null) }
        HomeScreenContent(
            uiState = uiState,
            navigator = navigator,
            switcher = SiteSwitcherActions(),
            cards = BrowseCardBundle(),
            feed = HomeFeedActions(
                onOpenSiteSwitcher = {},
                onRefresh = onRefresh,
                onLoadNextPage = {},
                onDismissTutorial = {},
                onDismissRestoredPosition = {},
                onItemLongClick = { actionTarget.value = it },
                onSaveBrowsePosition = { _, _, _ -> },
                onSelectLanguage = {},
            ),
            showSiteSwitcher = rememberSaveable { mutableStateOf(false) },
            actionTargetItem = actionTarget,
        )
    }

    private class ChannelNavigator : BrowseNavigator {
        var last by mutableStateOf<RavenRoute?>(null)
        var challengeSite: SiteId? = null
        override fun openSiteFeed(route: RavenRoute.SiteFeed) { last = route }
        override fun openSiteDirectory(siteId: SiteId, section: String) { last = RavenRoute.SiteDirectory(siteId.value, section) }
        override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) {
            last = RavenRoute.Search(initialQuery, crossSite, sourceSiteId?.value)
        }
        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            last = RavenRoute.VideoDetail(siteId.value, mediaId, url, title, coverUrl)
        }
        override fun openAudioWork(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, showDownloadOptions: Boolean) {
            last = RavenRoute.AudioWork(siteId.value, mediaId, url, title, coverUrl, showDownloadOptions = showDownloadOptions)
        }
        override fun openGallery(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            last = RavenRoute.GalleryDetail(siteId.value, mediaId, url)
        }
        override fun openNovel(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, notice: String) = unexpected()
        override fun openNovelReader(
            siteId: SiteId,
            mediaId: String,
            novelUrl: String,
            chapterId: String,
            chapterUrl: String,
            novelTitle: String,
            coverUrl: String,
        ) = unexpected()
        override fun openReader(siteId: SiteId, mediaId: String, url: String, startPage: Int, offlineOnly: Boolean) = unexpected()
        override fun openSiteFunctions(siteId: SiteId) = unexpected()
        override fun openSiteAccount(siteId: SiteId) { last = RavenRoute.SiteAccount(siteId.value) }
        override fun openSiteAccountFolders(siteId: SiteId) { last = RavenRoute.SiteAccount(siteId.value, openFolders = true) }
        override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) { challengeSite = siteId }
        override fun openFavorites(siteId: SiteId?) = unexpected()
        override fun openHistory() = unexpected()
        override fun openDownloads(siteId: SiteId?) { last = RavenRoute.Downloads(siteId = siteId?.value) }
        override fun openSubscriptions(siteId: SiteId?) = unexpected()
        override fun openSettings() = unexpected()
        override fun navigateBack() = unexpected()
        private fun unexpected(): Nothing = error("Unexpected destination for channel action")
    }
}
