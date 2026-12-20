package com.raven.app.feature.browse

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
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
    val showSiteSwitcher = rememberSaveable { mutableStateOf(false) }
    val actionTargetItem = remember(uiState.homeSession, uiState.mediaKind) { mutableStateOf<MediaItem?>(null) }

    val switcher = remember(viewModel, onToggleSafeCoverMode) {
        SiteSwitcherActions(
            onSelectSite = viewModel::selectSite,
            onTogglePinSite = viewModel::togglePinnedSite,
            onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
            onDynamicSiteSortingChange = viewModel::setDynamicSiteSorting,
            onReorderPinnedSites = viewModel::reorderPinnedSites,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
            onWarmCandidateSites = viewModel::warmCandidateSites,
        )
    }
    val cards = remember(viewModel, favoriteKeys, downloadStates, shelves, inspectedShelfIds) {
        BrowseCardBundle(
            favoriteKeys = favoriteKeys,
            downloadStates = downloadStates,
            shelves = shelves,
            selectedShelfIds = inspectedShelfIds,
            onToggleWatchLater = viewModel::toggleWatchLater,
            onToggleFavorite = viewModel::toggleFavorite,
            onDownloadMedia = viewModel::downloadMedia,
            onInspectShelfTarget = viewModel::inspectShelfTarget,
            onToggleShelfMembership = viewModel::setShelfMembership,
            onCreateShelfAndAdd = viewModel::createShelfAndAdd,
        )
    }
    val feed = remember(viewModel, showSiteSwitcher, actionTargetItem) {
        HomeFeedActions(
            onOpenSiteSwitcher = {
                viewModel.dismissSiteSwitchTutorial()
                showSiteSwitcher.value = true
            },
            onRefresh = viewModel::refresh,
            onLoadNextPage = viewModel::loadNextPage,
            onDismissTutorial = viewModel::dismissSiteSwitchTutorial,
            onDismissRestoredPosition = { viewModel.dismissRestoredPosition() },
            onItemLongClick = { actionTargetItem.value = it },
            onSaveBrowsePosition = { work, page, shelf -> viewModel.saveBrowsePosition(work, page, shelf) },
            onSelectLanguage = { language -> viewModel.selectComicLanguage(language) },
            onSelectMediaKind = viewModel::selectMediaKind,
            onToggleWatchLater = viewModel::toggleWatchLater,
            onCompleteHomeTutorial = viewModel::completeHomeTutorial,
            onSkipAllTutorials = viewModel::skipAllTutorials,
        )
    }

    CompositionLocalProvider(LocalSiteQuickPrefsProvider provides { siteQuickPrefsModel(navigator, siteId) }) {
        HomeScreenContent(
            uiState = uiState,
            navigator = navigator,
            switcher = switcher,
            cards = cards,
            feed = feed,
            showSiteSwitcher = showSiteSwitcher,
            actionTargetItem = actionTargetItem,
            actionMessage = actionMessage,
            onDismissActionMessage = viewModel::clearActionMessage,
            safeCoverMode = safeCoverMode,
            modifier = modifier,
        )
    }
}

@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    switcher: SiteSwitcherActions,
    cards: BrowseCardBundle,
    feed: HomeFeedActions,
    showSiteSwitcher: MutableState<Boolean>,
    actionTargetItem: MutableState<MediaItem?>,
    modifier: Modifier = Modifier,
    actionMessage: BrowseActionMessage? = null,
    onDismissActionMessage: (Long) -> Unit = {},
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val activeSite = uiState.activeSite

    HomeDestination(
        uiState, navigator, modifier, feed, activeSite, snackbarHostState, safeCoverMode,
        switcher.onToggleSafeCoverMode, actionMessage, onDismissActionMessage,
    )

    HomeSiteSwitcher(uiState, switcher, showSiteSwitcher, activeSite, safeCoverMode)

    HomeMediaSheet(uiState, navigator, cards.toCardActions(), actionTargetItem)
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
