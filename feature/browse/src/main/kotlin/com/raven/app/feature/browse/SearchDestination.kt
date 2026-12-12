package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenWindowClass
import com.raven.app.core.designsystem.theme.rememberRavenWindowClass
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SearchDestination(
    actions: SearchScreenActions,
    uiState: SearchUiState,
    callbacks: SearchScreenCallbacks,
    chrome: SearchScreenChrome,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
) {
    if (uiState.allSites.isEmpty()) {
        SearchEmptySites(modifier, callbacks.onNavigateBack)
        return
    }
    val motionReduced = LocalMotionReduced.current
    val overlays = rememberSearchOverlays()
    val controlsVisible = rememberSaveable(
        uiState.mode, uiState.hasSearchedSingleSite, uiState.hasSearchedCrossSite, uiState.submittedQuery,
    ) { mutableStateOf(true) }

    val activeSite = uiState.activeSite
    val siteShortNames = remember(uiState.allSites) {
        uiState.allSites.associate { it.id to it.shortName }
    }
    val compactFilters = rememberRavenWindowClass() == RavenWindowClass.COMPACT || LocalDensity.current.fontScale >= 1.5f

    val hasActiveResults = when (uiState.mode) {
        SearchMode.SINGLE_SITE -> uiState.hasSearchedSingleSite
        SearchMode.CROSS_SITE -> uiState.hasSearchedCrossSite
    }
    val resultsAtTop = remember { mutableStateOf(true) }

    val autoHideScrollConnection = rememberSearchScrollConnection(hasActiveResults, controlsVisible)
    SearchControlsAtListTop(resultsAtTop.value, { controlsVisible.value = it })

    val (headerEnter, headerExit) = browseSectionTransitions(motionReduced)

    val layout = SearchLayoutState(
        overlays = overlays,
        activeSite = activeSite,
        siteShortNames = siteShortNames,
        compactFilters = compactFilters,
        controlsVisible = controlsVisible,
        resultsAtTop = resultsAtTop,
        autoHideScrollConnection = autoHideScrollConnection,
        headerEnter = headerEnter,
        headerExit = headerExit,
    )

    SearchPageLayout(
        actions = actions,
        uiState = uiState,
        callbacks = callbacks,
        chrome = chrome,
        layout = layout,
        pluginResolver = pluginResolver,
        navigator = navigator,
        modifier = modifier,
    )

    SearchSiteSwitcher(
        actions.sites, uiState, chrome.safeCoverMode, chrome.onToggleSafeCoverMode, overlays, activeSite,
    )

    SearchLinkSheet(callbacks.onResolveLinkText, callbacks.onOpenResolvedLink, overlays)

    SearchFilterSheets(actions.query, actions.sites, uiState, overlays, activeSite)

    SearchSaveSheet(actions.saved, uiState, overlays, activeSite)

    SearchMediaSheet(actions.query, actions.media, uiState, pluginResolver, navigator, overlays)
}

/** 无可见站点时的空态占位。 */
@Composable
private fun SearchEmptySites(modifier: Modifier, onNavigateBack: (() -> Unit)?) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier.fillMaxSize().background(colors.canvas).testTag("browse_search_screen"),
        contentAlignment = Alignment.Center,
    ) {
        if (onNavigateBack != null) {
            SearchBackButton(onNavigateBack, Modifier.align(Alignment.TopStart).statusBarsPadding())
        }
        RavenEmptyState(title = "暂无可见站点", message = "可在设置中查看站点的可见性。")
    }
}

@Composable
internal fun SearchPageLayout(
    actions: SearchScreenActions,
    uiState: SearchUiState,
    callbacks: SearchScreenCallbacks,
    chrome: SearchScreenChrome,
    layout: SearchLayoutState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .testTag("browse_search_screen"),
    ) {
        val actionMessage = chrome.actionMessage
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = chrome.onDismissActionMessage,
            )
        }
        SearchModeHeader(
            uiState.mode, actions.query.onSetMode, layout.activeSite, chrome.safeCoverMode, chrome.onToggleSafeCoverMode,
            onOpenSites = { layout.overlays.open(SearchOverlay.Sites) },
            onOpenLink = { layout.overlays.open(SearchOverlay.OpenLink) },
            onNavigateBack = callbacks.onNavigateBack,
            onEditControls = if (layout.controlsVisible.value) null else { { layout.controlsVisible.value = true } },
            selectedCrossSiteCount = uiState.selectedCrossSiteIds.size,
            searchableCrossSiteCount = uiState.searchableSites.size,
            onOpenSources = { layout.overlays.open(SearchOverlay.Sources) },
        )

        // 首次进入搜索页的非阻断内联引导：位于内容流内，与搜索控件同屏共存。
        SearchTutorial(uiState, callbacks.onCompleteSearchTutorial, callbacks.onSkipAllTutorials)

        SearchCollapsibleControls(
            actions.query, actions.sites, actions.saved, uiState, layout.overlays, layout.activeSite, layout.compactFilters,
            layout.controlsVisible, layout.headerEnter, layout.headerExit,
        )

        // Body: Discovery panel (before search) or Live Search Results
        SearchStageContent(
            actions = actions,
            uiState = uiState,
            layout = layout,
            pluginResolver = pluginResolver,
            navigator = navigator,
        )
    }
}
