package com.raven.app.feature.browse

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenWindowClass
import com.raven.app.core.designsystem.theme.rememberRavenWindowClass
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SearchDestination(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    saved: SavedSearchActions,
    pagination: SearchPaginationActions,
    media: BrowseCardActions,
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    onResolveLinkText: (String) -> OpenLinkPreview?,
    onOpenResolvedLink: (OpenLinkPreview) -> Unit,
    modifier: Modifier,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    onCompleteSearchTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onNavigateBack: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    if (uiState.allSites.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize().background(colors.canvas).testTag("browse_search_screen"),
            contentAlignment = Alignment.Center,
        ) {
            if (onNavigateBack != null) SearchBackButton(onNavigateBack, Modifier.align(Alignment.TopStart).statusBarsPadding())
            RavenEmptyState(title = "暂无可见站点", message = "可在设置中查看站点的可见性。")
        }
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

    SearchPageLayout(
        queryActions, sites, saved, pagination, uiState, pluginResolver, navigator, modifier,
        actionMessage, onDismissActionMessage, safeCoverMode, onToggleSafeCoverMode, onNavigateBack, overlays,
        activeSite, siteShortNames, compactFilters,
        controlsVisible, resultsAtTop, autoHideScrollConnection, headerEnter, headerExit,
    )

    SearchSiteSwitcher(
        sites, uiState, safeCoverMode, onToggleSafeCoverMode, overlays, activeSite,
    )

    SearchLinkSheet(onResolveLinkText, onOpenResolvedLink, overlays)

    SearchFilterSheets(queryActions, sites, uiState, overlays, activeSite)

    SearchSaveSheet(saved, uiState, overlays, activeSite)

    SearchMediaSheet(queryActions, media, uiState, pluginResolver, navigator, overlays)

    SearchTutorial(uiState, onCompleteSearchTutorial, onSkipAllTutorials)
}

@Composable
internal fun SearchPageLayout(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    saved: SavedSearchActions,
    pagination: SearchPaginationActions,
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    modifier: Modifier,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onNavigateBack: (() -> Unit)?,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    siteShortNames: Map<SiteId, String>,
    compactFilters: Boolean,
    controlsVisible: MutableState<Boolean>,
    resultsAtTop: MutableState<Boolean>,
    autoHideScrollConnection: NestedScrollConnection,
    headerEnter: EnterTransition,
    headerExit: ExitTransition,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .testTag("browse_search_screen"),
    ) {
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }
        SearchModeHeader(
            uiState.mode, queryActions.onSetMode, activeSite, safeCoverMode, onToggleSafeCoverMode,
            onOpenSites = { overlays.open(SearchOverlay.Sites) },
            onOpenLink = { overlays.open(SearchOverlay.OpenLink) },
            onNavigateBack = onNavigateBack,
            onEditControls = if (controlsVisible.value) null else { { controlsVisible.value = true } },
            selectedCrossSiteCount = uiState.selectedCrossSiteIds.size,
            searchableCrossSiteCount = uiState.searchableSites.size,
            onOpenSources = { overlays.open(SearchOverlay.Sources) },
        )

        SearchCollapsibleControls(
            queryActions, sites, saved, uiState, overlays, activeSite, compactFilters,
            controlsVisible, headerEnter, headerExit,
        )

        // Body: Discovery panel (before search) or Live Search Results
        SearchStageContent(
            queryActions, sites, saved, pagination, uiState, pluginResolver, navigator, overlays,
            activeSite, siteShortNames, controlsVisible, resultsAtTop, autoHideScrollConnection,
            headerEnter, headerExit,
        )
    }
}
