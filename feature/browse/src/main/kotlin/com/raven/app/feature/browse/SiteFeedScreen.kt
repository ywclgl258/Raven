package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.CachePolicy
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SitePlugin
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SiteFeedScreen(
    route: RavenRoute.SiteFeed,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteFeedViewModel = koinViewModel(
        key = "site_feed_${route.siteId}_${route.section}_${route.category}_${route.query}_${route.scope}_${route.sort}_${route.page}_${route.mediaKind}_${route.includeTags.joinToString(",")}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    val actions = remember(viewModel) {
        SiteFeedActions(
            onSelectSection = viewModel::selectSection,
            onSelectSort = viewModel::selectSort,
            onSelectLanguage = viewModel::selectLanguage,
            onToggleSubscribe = viewModel::toggleSubscription,
            onRefresh = viewModel::refresh,
            onLoadNextPage = viewModel::loadNextPage,
            onSaveBrowsePosition = viewModel::saveBrowsePosition,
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

    SiteFeedScreenContent(
        uiState = uiState,
        plugin = viewModel.plugin,
        navigator = navigator,
        actions = actions,
        cards = cards,
        actionMessage = actionMessage,
        onDismissActionMessage = viewModel::clearActionMessage,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteFeedScreenContent(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    actions: SiteFeedActions,
    cards: BrowseCardBundle,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    modifier: Modifier = Modifier,
) = SiteFeedSessionScope(uiState.privateFeedEpoch) {
    val colors = LocalRavenColors.current
    val actionTargetItem = remember(uiState.site?.id) { mutableStateOf<MediaItem?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_site_feed_screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val showFilter = remember(uiState.site?.id, uiState.isIncognito) { mutableStateOf(false) }
            SiteFeedTopBar(uiState, navigator, actions.onToggleSubscribe) { showFilter.value = true }

            SiteFeedFilters(uiState, actions.onSelectSort, actions.onSelectLanguage, actions.onSelectSection)

            val saveRegistry = LocalSaveableStateRegistry.current.takeUnless { uiState.isIncognito || uiState.privateFeedEpoch != null }
            CompositionLocalProvider(LocalSaveableStateRegistry provides saveRegistry) {
                SiteFeedSection(uiState, plugin, navigator, actions, actionTargetItem, showFilter)
            }
        }
        if (actionMessage != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .zIndex(2f),
            ) {
                BrowseActionMessageBanner(
                    message = actionMessage,
                    onDismiss = onDismissActionMessage,
                )
            }
        }
    }
    SiteFeedCardActions(uiState, plugin, navigator, cards, actionTargetItem)
}

@Composable
private fun ColumnScope.SiteFeedSection(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    actions: SiteFeedActions,
    actionTargetItem: MutableState<MediaItem?>,
    showFilter: MutableState<Boolean>,
) {
    key(uiState.isIncognito, uiState.site?.id) {
        val sections = rememberSaveableStateHolder()
        val sectionKey = if (uiState.tabs) uiState.selectedSection.orEmpty() else "current"
        sections.SaveableStateProvider(sectionKey) {
            key(uiState.selectedSection, uiState.selectedSort, uiState.comicLanguage) {
                val visible = LoadedMediaFilter(uiState, showFilter.value, { showFilter.value = false }, actions.onLoadNextPage)
                SiteFeedResults(visible, visible.items !== uiState.items, plugin, navigator, actions, actionTargetItem)
            }
        }
    }
}

@Composable
private fun ColumnScope.SiteFeedResults(
    visible: SiteFeedUiState,
    filtered: Boolean,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    actions: SiteFeedActions,
    actionTargetItem: MutableState<MediaItem?>,
) {
    val original = rememberSaveableStateHolder()
    val stream: @Composable () -> Unit = {
        SiteFeedStream(
            visible, plugin, navigator, actions.onRefresh, actions.onLoadNextPage,
            if (filtered) { _, _ -> } else actions.onSaveBrowsePosition, actionTargetItem,
        )
    }
    when {
        !filtered -> original.SaveableStateProvider("unfiltered", stream)
        visible.items.isEmpty() -> FilterEmptyState()
        else -> stream()
    }
}

// Drop remembered actions and painters on account changes. Coil's normal keys only partition by site and URL.
@Composable
internal fun SiteFeedSessionScope(privateEpoch: Long?, content: @Composable () -> Unit) {
    if (privateEpoch == null) {
        content()
        return
    }
    val decorate = LocalRavenImageRequestDecorator.current
    key(privateEpoch) {
        CompositionLocalProvider(
            LocalRavenImageRequestDecorator provides { builder, site ->
                decorate(builder, site).memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
            },
            content = content,
        )
    }
}
