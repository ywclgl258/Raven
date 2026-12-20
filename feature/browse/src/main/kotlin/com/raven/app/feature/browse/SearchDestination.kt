package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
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
        SearchEmptySites(modifier, callbacks.onNavigateBack, uiState.resolvingSites, navigator::openSettings)
        return
    }
    val motionReduced = LocalMotionReduced.current
    val overlays = rememberSearchOverlays()
    val controlsVisible = rememberSaveable(
        uiState.mode, uiState.activeSite?.id, uiState.submittedQuery, uiState.crossSiteFilterSiteId,
        uiState.mediaKind, uiState.hasSearchedSingleSite, uiState.hasSearchedCrossSite,
    ) { mutableStateOf(true) }

    val activeSite = uiState.activeSite
    val hasActiveResults = when (uiState.mode) {
        SearchMode.SINGLE_SITE -> uiState.hasSearchedSingleSite
        SearchMode.CROSS_SITE -> uiState.hasSearchedCrossSite
    }

    val autoHideScrollConnection = rememberSearchScrollConnection(hasActiveResults, controlsVisible)

    val (headerEnter, headerExit) = browseSectionTransitions(motionReduced)

    val layout = SearchLayoutState(
        overlays = overlays,
        activeSite = activeSite,
        controlsVisible = controlsVisible,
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

    SearchMediaSheet(actions.query, actions.tags, actions.media, uiState, pluginResolver, navigator, overlays)
}

/** 无可见站点时的空态占位。 */
@Composable
private fun SearchEmptySites(
    modifier: Modifier,
    onNavigateBack: (() -> Unit)?,
    loading: Boolean,
    openSettings: () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize().ravenSilkAmbientCanvas().testTag("browse_search_screen"),
        contentAlignment = Alignment.Center,
    ) {
        BrowseSiteAvailability(loading, openSettings)
        if (onNavigateBack != null) {
            SearchBackButton(onNavigateBack, Modifier.align(Alignment.TopStart).statusBarsPadding())
        }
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
    Column(
        modifier = modifier
            .fillMaxSize()
            .ravenSilkAmbientCanvas()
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
            uiState.mode, actions.query.onSetMode, chrome.safeCoverMode, chrome.onToggleSafeCoverMode,
            onOpenLink = { layout.overlays.open(SearchOverlay.OpenLink) },
            onNavigateBack = callbacks.onNavigateBack,
            onEditControls = if (layout.controlsVisible.value || uiState.browseOnly) null else layout::editQuery,
            resultContext = uiState.resultContext(chrome.safeCoverMode),
        )
        if (uiState.browseOnly && uiState.activeSite != null) {
            SearchSiteChannels(uiState.activeSite, uiState, layout.overlays, navigator)
            return@Column
        }
        SearchCollapsibleControls(
            actions.query, actions.saved, uiState, layout.overlays,
            layout.controlsVisible, layout.headerEnter, layout.headerExit,
        )

        SearchStageContent(
            actions = actions,
            callbacks = callbacks,
            uiState = uiState,
            layout = layout,
            pluginResolver = pluginResolver,
            navigator = navigator,
        )
    }
}

internal fun SearchUiState.resultContext(safeCoverMode: Boolean): String {
    val source = if (mode == SearchMode.SINGLE_SITE) activeSite?.shortName else "${selectedCrossSiteIds.size} 站"
    val term = submittedQuery.trim().takeUnless { safeCoverMode || it.isBlank() }
    return listOfNotNull(source, term).joinToString(" · ")
}
