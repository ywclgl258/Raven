package com.raven.app.feature.browse

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Primary Home destination adapting between Netflix Cinema Home (video sites) and
 * Frameless Native-Aspect-Ratio Masonry Home (comic, serial comic, photo & audio sites).
 */
@Composable
fun HomeScreen(
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = koinViewModel(),
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val siteId = uiState.activeSite?.id

    CompositionLocalProvider(LocalSiteQuickPrefsProvider provides { siteQuickPrefsModel(navigator, siteId) }) {
        HomeScreenContent(
            uiState = uiState,
            navigator = navigator,
            onSelectSite = viewModel::selectSite,
            onTogglePinSite = viewModel::togglePinnedSite,
            onReorderPinnedSites = viewModel::reorderPinnedSites,
            onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
            onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
            onSelectLanguage = { language -> viewModel.selectComicLanguage(language, siteId) },
            onRefresh = viewModel::refresh,
            onLoadNextPage = viewModel::loadNextPage,
            onToggleWatchLater = viewModel::toggleWatchLater,
            onDismissTutorial = viewModel::dismissSiteSwitchTutorial,
            onCompleteHomeTutorial = viewModel::completeHomeTutorial,
            onSkipAllTutorials = viewModel::skipAllTutorials,
            onSaveBrowsePosition = { work, page, shelf -> viewModel.saveBrowsePosition(work, page, shelf, uiState) },
            onDismissRestoredPosition = { viewModel.dismissRestoredPosition(uiState) },
            shelves = shelves,
            selectedShelfIds = inspectedShelfIds,
            onInspectShelfTarget = viewModel::inspectShelfTarget,
            onToggleShelfMembership = viewModel::setShelfMembership,
            onCreateShelfAndAdd = viewModel::createShelfAndAdd,
            favoriteKeys = favoriteKeys,
            downloadStates = downloadStates,
            onToggleFavorite = viewModel::toggleFavorite,
            onDownloadMedia = viewModel::downloadMedia,
            actionMessage = actionMessage,
            onDismissActionMessage = viewModel::clearActionMessage,
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
            modifier = modifier,
        )
    }
}

@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onDismissTutorial: () -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int, shelfId: String) -> Unit,
    onDismissRestoredPosition: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    onSetDynamicSiteSorting: (Boolean) -> Unit = {},
    favoriteKeys: Set<String> = emptySet(),
    downloadStates: Map<String, MediaCardDownloadState> = emptyMap(),
    onToggleFavorite: ((MediaItem) -> Unit)? = null,
    onDownloadMedia: ((MediaItem) -> Unit)? = null,
    actionMessage: BrowseActionMessage? = null,
    onDismissActionMessage: (Long) -> Unit = {},
    shelves: List<ShelfWithSummary> = emptyList(),
    selectedShelfIds: Set<String> = emptySet(),
    onInspectShelfTarget: (MediaItem?) -> Unit = {},
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit = { _, _, _ -> },
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit = { _, _ -> },
    onCompleteHomeTutorial: () -> Unit = {},
    onSkipAllTutorials: () -> Unit = {},
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val showSiteSwitcher = rememberSaveable { mutableStateOf(false) }
    val actionTargetItem = remember(uiState.activeSite?.id) { mutableStateOf<MediaItem?>(null) }
    val snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() }

    val activeSite = uiState.activeSite
    val sites = BrowseSiteActions(onSelectSite, onTogglePinSite, onSelectStartupDefaultSite, onReorderPinnedSites, onSetDynamicSiteSorting)
    val media = BrowseCardActions(
        onToggleWatchLater, favoriteKeys, downloadStates, onToggleFavorite, onDownloadMedia,
        shelves, selectedShelfIds, onInspectShelfTarget, onToggleShelfMembership, onCreateShelfAndAdd,
    )
    val feed = HomeFeedActions(
        onOpenSiteSwitcher = {
            onDismissTutorial()
            showSiteSwitcher.value = true
        },
        onRefresh = onRefresh,
        onLoadNextPage = onLoadNextPage,
        onDismissTutorial = onDismissTutorial,
        onDismissRestoredPosition = onDismissRestoredPosition,
        onItemLongClick = { actionTargetItem.value = it },
        onSaveBrowsePosition = onSaveBrowsePosition,
        onSelectLanguage = onSelectLanguage,
        onToggleWatchLater = onToggleWatchLater,
    )
    HomeDestination(
        uiState, navigator, modifier, feed, activeSite, snackbarHostState, safeCoverMode,
        onToggleSafeCoverMode, actionMessage, onDismissActionMessage,
    )

    HomeSiteSwitcher(
        uiState, sites, showSiteSwitcher, activeSite, safeCoverMode, onToggleSafeCoverMode,
    )

    HomeMediaSheet(uiState, navigator, media, actionTargetItem)

    HomeTutorial(uiState, feed, onCompleteHomeTutorial, onSkipAllTutorials)
}
/**
 * 站点快捷偏好模型：ViewModel 只在 Screen 层持有，向下只传状态与回调。
 * 仅在弹窗打开时被求值，保持 SiteFunctionsViewModel 的按需创建。
 */
@Composable
private fun siteQuickPrefsModel(
    navigator: BrowseNavigator,
    siteId: SiteId?,
): SiteQuickPrefsModel? {
    if (siteId == null) return null
    val viewModel: SiteFunctionsViewModel = koinViewModel(
        key = "site_functions_${siteId.value}",
        parameters = { parametersOf(RavenRoute.SiteFunctions(siteId.value)) },
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(siteId.value) { viewModel.refreshAuthState() }
    return SiteQuickPrefsModel(
        uiState = uiState,
        onActivateSite = viewModel::activateSite,
        onSelectLanguage = viewModel::setComicLanguage,
        onSelectReaderMode = viewModel::setReaderMode,
        onToggleTranslateTags = viewModel::setTranslateTags,
        onToggleSiteIncognito = viewModel::setSiteIncognito,
        onSetStartupDefaultSite = viewModel::setStartupDefaultSite,
        onOpenSiteAccount = { navigator.openSiteAccount(siteId) },
        onOpenDiagnostics = { navigator.openNetworkDiagnostics(siteId) },
        onOpenChannels = { navigator.openSiteFunctions(siteId) },
    )
}