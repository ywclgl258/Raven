package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.model.SiteId

/** Non-ViewModel shell around [LibraryHubScreenContent]; owns the embedded search/local slots. */
@Composable
internal fun HubContentHost(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    topBarStates: LibraryHubTopBarStates,
    librarySearchAction: (@Composable () -> Unit)? = null,
    onSelectTab: (LibraryHubTab) -> Unit,
    shelfActions: LibraryHubShelfActions,
    tutorialActions: HubTutorialActions,
    downloadsContent: @Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit,
    favoritesContent: @Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit,
    modifier: Modifier,
) {
    LibraryHubScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = onSelectTab,
        modifier = modifier,
        shelfActions = shelfActions,
        contentSlots = LibraryHubContentSlots(
            librarySearch = null,
            topBarSearchAction = librarySearchAction,
            localLibrary = { LocalLibraryScreen(navigator, embedded = true) },
            downloadsContent = downloadsContent,
            favoritesContent = favoritesContent,
        ),
        topBarStates = topBarStates,
        onCompleteTutorial = tutorialActions.onComplete,
        onSkipAllTutorials = tutorialActions.onSkipAll,
        siteId = siteId,
    )
}

/** Applies the route's initial tab once per (tab, site) request; callbacks stay VM-free. */
@Composable
internal fun HubInitialTabEffect(
    initialTab: String?,
    initialRequestKey: String?,
    onSelectTab: (LibraryHubTab) -> Unit,
) {
    var consumedInitialRequest by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(initialRequestKey) {
        val resolved = resolveInitialLibraryHubTab(initialTab)
        if (initialRequestKey != null && resolved != null && consumedInitialRequest != initialRequestKey) {
            consumedInitialRequest = initialRequestKey
            onSelectTab(resolved)
        }
    }
}
