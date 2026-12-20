package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PixiBB（G12）NavHost 返回栈的搜索位置恢复：在真实 NavHost 里渲染生产用 [SearchStageContent]，
 * 滚动混合结果 → 通过 openVideo 回调导航到测试注册的 VideoDetail 目的地 → 断言搜索目的地组合已离开
 * → popBackStack 返回，断言混合网格滚动位置由 NavBackStackEntry 保存的 saveable 状态恢复。
 * 该测试证明的是 NavHost 目的地（如 GalleryDetail 等）返回时的 saveable 恢复机制，
 * 不覆盖生产 openVideo 启动独立 PlayerActivity 的 Activity 往返。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class SearchNavigationRestoreTest {
    @get:Rule val compose = createComposeRule()

    private var controller: NavHostController? = null
    private val navigated = mutableListOf<RavenRoute>()

    private val site = SiteDescriptor(
        SiteId.PIXIBB, "PixiBB", primaryKind = MediaKind.PHOTO,
        supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO), defaultHost = "hub.pixibb.com",
    )

    @Test
    fun accessGateInAShortSearchWindowKeepsBothActionsReachable() {
        val restricted = site.copy(capabilities = setOf(SiteCapability.AGE_CONFIRMATION))
        val actions = mutableListOf<String>()
        compose.setContent {
            RavenTheme {
                BrowseAuthGateCard(
                    site = restricted,
                    modifier = Modifier.height(156.dp),
                    onOpenAccount = { actions += "manage" },
                    onRefreshStatus = { actions += "retry" },
                )
            }
        }
        compose.onNodeWithTag("auth_gate_refresh_button").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("auth_gate_age_confirmation_button").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("retry", "manage"), actions) }
    }

    private fun items() = (1..40).map { index ->
        if (index % 2 == 0) {
            MediaItem(
                site.id, "photo-$index", "https://cosplay.pixibb.com/p$index/", MediaKind.PHOTO,
                "Work $index", pageCount = 12,
            )
        } else {
            MediaItem(
                site.id, "video-$index", "https://cosplay.pixibb.com/v$index/videos/", MediaKind.VIDEO,
                "Work $index", durationSeconds = 120,
            )
        }
    }

    private fun uiState() = SearchUiState(
        activeSite = site,
        query = "red tree",
        submittedQuery = "red tree",
        hasSearchedSingleSite = true,
        singleSiteItems = items(),
    )

    @Test
    fun collapsedResultsShowTheSubmittedQueryAndHideItWithSafeCovers() {
        val state = uiState().copy(query = "unsent change")
        assertEquals("${site.shortName} · ${state.submittedQuery}", state.resultContext(false))
        assertEquals(site.shortName, state.resultContext(true))
        val cross = state.copy(mode = SearchMode.CROSS_SITE, selectedCrossSiteIds = listOf(site.id))
        assertEquals("1 站", cross.resultContext(true))
        var edits = 0
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SearchModeHeader(state.mode, {}, false, null, {}, null, { edits++ }, state.resultContext(false))
            }
        }
        compose.onNodeWithText(state.resultContext(false)).assertIsDisplayed().performClick()
        assertEquals(1, edits)
    }

    @Test
    fun editingFromEmptyResultsKeepsTheQueryAndFocusesTheSearchField() {
        val empty = uiState().copy(allSites = listOf(site), searchableSites = listOf(site), singleSiteItems = emptyList())
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SearchDestination(
                    SearchTestActions, empty, SearchScreenCallbacks(), SearchScreenChrome(false),
                    pluginResolver = { null }, navigator = ScreenshotBrowseNavigator,
                )
            }
        }
        compose.onNodeWithText("修改关键词").performClick()
        compose.onNode(hasSetTextAction() and hasText(empty.query)).assertIsFocused()
    }

    @Test
    fun siteWithoutKeywordSearchOpensPublicChannelsInsteadOfRetrying() {
        val channels = listOf(SiteSectionSpec("latest", "最近更新"), SiteSectionSpec("account", "个人", requiresAuth = true))
        val source = site.copy(sections = channels)
        val state = uiState().copy(activeSite = source, allSites = listOf(source), browseOnly = true)
        val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
            override fun openSiteFeed(route: RavenRoute.SiteFeed) { navigated += route }
        }
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SearchDestination(
                    SearchTestActions, state, SearchScreenCallbacks(), SearchScreenChrome(false),
                    pluginResolver = { null }, navigator = navigator,
                )
            }
        }
        compose.onNodeWithTag("site_switcher_pill").assertIsDisplayed()
        compose.onNodeWithTag("search_query_field").assertDoesNotExist()
        compose.onNodeWithTag("search_channel_feed:account").assertDoesNotExist()
        compose.onNodeWithTag("search_channel_feed:latest").performClick()
        val route = navigated.single() as RavenRoute.SiteFeed
        assertEquals(source.id.value, route.siteId)
        assertEquals("latest", route.section)
    }

    @Test
    fun tabletDirectoryUsesSeparateColumnsAndOpensTheSelectedEntry() {
        val entries = items().take(4)
        var selected: MediaItem? = null
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                DirectoryResultsGrid(
                    entries, site.displayName, BrowseGridPaging(), "directory",
                    onOpen = { selected = it }, onLoadMore = {},
                )
            }
        }
        val cards = compose.onAllNodesWithTag("directory_jump_card", useUnmergedTree = true)
        val left = cards[0].fetchSemanticsNode().boundsInRoot
        val right = cards[1].fetchSemanticsNode().boundsInRoot
        assertEquals(left.top, right.top)
        org.junit.Assert.assertTrue(left.right < right.left)
        compose.onNodeWithText(entries[1].title).performClick()
        assertEquals(entries[1], selected)
    }

    @Test
    fun slowSearchOffersSwitchOnlyAfterWaiting() {
        var opened = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SearchActiveLoadingState("正在搜索", onChangeSite = { opened++ }) {}
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("search_slow_switch").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithTag("search_slow_switch").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    private fun navigator(): BrowseNavigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
        // 委托实现里的默认方法会在被委托对象上执行，显式转调才能命中本对象的 openVideo。
        override fun openMedia(item: MediaItem) = super<BrowseNavigator>.openMedia(item)

        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
            navigated += RavenRoute.VideoDetail(siteId.value, mediaId, url)
            controller?.navigate(RavenRoute.VideoDetail(siteId.value, mediaId, url))
        }
    }

    @Test
    fun searchResultsScrollPositionRestoresAfterNavHostDestinationRoundTrip() {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val navController = rememberNavController()
                SideEffect { controller = navController }
                NavHost(navController = navController, startDestination = RavenRoute.Search(initialQuery = "red tree")) {
                    composable<RavenRoute.Search> {
                        SearchTestStage(uiState = uiState(), navigator = navigator())
                    }
                    composable<RavenRoute.VideoDetail> { Text("video detail") }
                }
            }
        }

        compose.onNodeWithTag("browse_mixed_grid").performScrollToNode(hasText("Work 29"))
        compose.onNodeWithTag("raven_video_card_video-29").assertIsDisplayed()
        compose.onNodeWithTag("raven_video_card_video-29").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(RavenRoute.VideoDetail(site.id.value, "video-29", "https://cosplay.pixibb.com/v29/videos/")),
            navigated,
        )
        compose.onNodeWithText("video detail").assertExists()
        // 搜索目的地组合已离开 NavHost 当前画面（状态交给 back stack entry 保存）。
        compose.onNodeWithTag("browse_mixed_grid").assertDoesNotExist()

        compose.runOnIdle { requireNotNull(controller).popBackStack() }
        compose.waitForIdle()
        compose.onNodeWithTag("browse_mixed_grid").assertIsDisplayed()
        compose.onNodeWithText("Work 29").assertIsDisplayed()
    }

    /** 只构造生产 [SearchStageContent] 的输入（无操作回调），被测的保存/恢复链路是真实代码。 */
    @Composable
    private fun SearchTestStage(uiState: SearchUiState, navigator: BrowseNavigator) {
        val overlays = rememberSearchOverlays()
        val controlsVisible = remember { mutableStateOf(true) }
        val connection = rememberSearchScrollConnection(hasActiveResults = true, controlsVisible = controlsVisible)
        val (headerEnter, headerExit) = browseSectionTransitions(motionReduced = false)
        Column(Modifier.fillMaxSize()) {
            SearchStageContent(
                actions = SearchTestActions,
                callbacks = SearchScreenCallbacks(),
                uiState = uiState,
                layout = SearchLayoutState(
                    overlays = overlays,
                    activeSite = uiState.activeSite,
                    controlsVisible = controlsVisible,
                    autoHideScrollConnection = connection,
                    headerEnter = headerEnter,
                    headerExit = headerExit,
                ),
                pluginResolver = { null },
                navigator = navigator,
            )
        }
    }

    private companion object {
        val SearchTestActions = SearchScreenActions(
            tags = SearchTagActions(onSelectTagScope = {}),
            query = SearchQueryActions(
                onSetMode = {}, onQueryChange = {}, onClearQuery = {}, onSubmitSearch = {},
                onApplySuggestion = {}, onSelectScope = {}, onSelectMediaKind = {}, onSelectSort = {},
                onApplyAdvancedFilters = { _, _ -> }, onApplyDateRange = { _, _ -> }, onResetAdvancedFilters = {},
            ),
            sites = SearchSiteActions(
                onSelectActiveSite = {}, onTogglePinSite = {}, onSelectStartupDefaultSite = {},
                onReorderPinnedSites = {}, onSetDynamicSiteSorting = {}, onSelectAllCrossSites = {},
                onToggleCrossSitesByKind = {}, onApplyCrossSites = {}, onToggleCrossSiteFilter = {},
            ),
            saved = SavedSearchActions(
                onSelectHistory = {}, onRemoveHistory = {}, onClearHistory = {}, onSaveSearch = {},
                onApplySavedSearch = {}, onDeleteSavedSearch = {}, onDismissSavedNotice = {},
            ),
            pagination = SearchPaginationActions(
                onRetryCrossSite = {}, onLoadMoreCrossSite = {}, onLoadMoreSingleSite = {},
            ),
            media = BrowseCardActions(
                onToggleWatchLater = {}, favoriteKeys = emptySet(), downloadStates = emptyMap(),
                onToggleFavorite = null, onDownloadMedia = null, shelves = emptyList(),
                selectedShelfIds = emptySet(), onInspectShelfTarget = {},
                onToggleShelfMembership = { _, _, _ -> }, onCreateShelfAndAdd = { _, _ -> },
            ),
        )
    }
}
