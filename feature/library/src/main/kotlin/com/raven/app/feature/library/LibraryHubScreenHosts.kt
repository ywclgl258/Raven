package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

/** Non-ViewModel shell around [LibraryHubScreenContent]; owns the embedded search/local slots. */
@Composable
internal fun HubContentHost(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    downloadsTopBar: HubDownloadsTopBarState?,
    favoritesTopBar: HubFavoritesTopBarState?,
    topBarConfig: LibraryHubTopBarConfig,
    librarySearchAction: (@Composable () -> Unit)? = null,
    onSelectTab: (LibraryHubTab) -> Unit,
    onCreateShelf: (name: String, note: String, isPinned: Boolean) -> Unit,
    onUpdateShelf: (shelfId: String, name: String, note: String, isPinned: Boolean) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (String) -> Unit,
    onSaveSmartShelf: (
        id: String,
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDeleteSmartShelf: (String) -> Unit,
    onDismissMessage: () -> Unit,
    tutorialActions: HubTutorialActions,
    downloadsContent: @Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit,
    favoritesContent: @Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit,
    modifier: Modifier,
) {
    LibraryHubScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = onSelectTab,
        siteId = siteId,
        onCreateShelf = onCreateShelf,
        onUpdateShelf = onUpdateShelf,
        onToggleShelfPinned = onToggleShelfPinned,
        onDeleteShelf = onDeleteShelf,
        onSaveSmartShelf = onSaveSmartShelf,
        onDeleteSmartShelf = onDeleteSmartShelf,
        onDismissMessage = onDismissMessage,
        onCompleteTutorial = tutorialActions.onComplete,
        onSkipAllTutorials = tutorialActions.onSkipAll,
        librarySearch = null,
        topBarSearchAction = librarySearchAction,
        localLibrary = { LocalLibraryScreen(navigator, embedded = true) },
        downloadsContent = downloadsContent,
        favoritesContent = favoritesContent,
        downloadsTopBar = downloadsTopBar,
        favoritesTopBar = favoritesTopBar,
        topBarConfig = topBarConfig,
        modifier = modifier,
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
