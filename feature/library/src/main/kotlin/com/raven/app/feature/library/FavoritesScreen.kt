package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun FavoritesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    siteId: SiteId? = null,
    embedded: Boolean = false,
    collectionLayout: LibraryCollectionLayout = defaultCollectionLayout(),
    viewModel: FavoritesViewModel = koinViewModel(
        key = "favorites_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(FavoritesParams(siteId)) },
    ),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val cachedState by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsStateWithLifecycle(initialValue = viewModel.currentVisibility())
    val currentVisibility = viewModel.currentVisibility()
    val uiState = resolveVisibleFavoritesState(cachedState, visibility, currentVisibility)
    val actions = remember(viewModel) { favoritesScreenActions(viewModel) }
    var shelfPickerTargets by remember { mutableStateOf<List<FavoriteItem>?>(null) }
    var organizeTargets by remember { mutableStateOf<List<FavoriteItem>?>(null) }
    var showFolderManager by rememberSaveable { mutableStateOf(false) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var showBulkRemoveConfirm by rememberSaveable { mutableStateOf(false) }
    var standaloneLayout by rememberSaveable(collectionLayout, saver = LibraryCollectionLayoutSaver) { mutableStateOf(collectionLayout) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val activeLayout = if (embedded) collectionLayout else standaloneLayout
    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFractionState = rememberRavenTopBarScrollFraction(listState)
    val gridScrollFractionState = rememberRavenTopBarScrollFraction(gridState)
    val latestOnScrollFractionChange by rememberUpdatedState(onScrollFractionChange)
    val hasScrollCallback = onScrollFractionChange != null
    LaunchedEffect(embedded, activeLayout, listScrollFractionState, gridScrollFractionState, hasScrollCallback) {
        if (!embedded || !hasScrollCallback) return@LaunchedEffect
        snapshotFlow {
            if (activeLayout == LibraryCollectionLayout.WATERFALL) {
                gridScrollFractionState.value
            } else {
                listScrollFractionState.value
            }
        }.distinctUntilChanged().collect { latestOnScrollFractionChange?.invoke(it) }
    }
    val isScrolled by remember(activeLayout, listScrollFractionState, gridScrollFractionState) {
        derivedStateOf {
            val fraction = if (activeLayout == LibraryCollectionLayout.WATERFALL) {
                gridScrollFractionState.value
            } else {
                listScrollFractionState.value
            }
            fraction > 0f
        }
    }
    LibraryReselectScrollEffect(listState, enabled = embedded && activeLayout == LibraryCollectionLayout.LIST)
    LibraryReselectScrollEffect(gridState, enabled = embedded && activeLayout == LibraryCollectionLayout.WATERFALL)
    BackHandler(enabled = uiState.selectionMode, onBack = actions.selection.clearSelection)

    val (contentTopPadding, topBarHeightPx) = rememberFavoritesTopMetrics(embedded)
    val onFavoriteClick: (FavoriteItem) -> Unit = { favorite ->
        if (uiState.selectionMode) viewModel.toggleSelectItem(favorite) else navigator.openFavorite(favorite, viewModel.pluginFor(favorite.siteId))
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (embedded) Modifier else Modifier.ravenSilkAmbientCanvas())
            .ravenDismissImeOnScroll()
            .testTag("favorites_screen"),
    ) {
        val onSearchExpandedChange: (Boolean) -> Unit = { searchExpanded = it }
        val onAddToShelf: (FavoriteItem) -> Unit = { shelfPickerTargets = listOf(it) }
        val onOrganize: (FavoriteItem) -> Unit = { organizeTargets = listOf(it) }
        val onOpenSearch: () -> Unit = { navigator.openSearch() }
        if (activeLayout == LibraryCollectionLayout.WATERFALL) {
            FavoritesWaterfallContent(uiState, actions, onFavoriteClick, gridState, contentTopPadding,
                embedded, effectiveSearchExpanded, onSearchExpandedChange, onAddToShelf, onOrganize, onOpenSearch)
        } else {
            FavoritesListContent(uiState, actions, onFavoriteClick, listState, contentTopPadding,
                embedded, effectiveSearchExpanded, onSearchExpandedChange, onAddToShelf, onOrganize, onOpenSearch)
        }
        if (!embedded) {
            val scrollFractionProvider: () -> Float = remember(activeLayout, listScrollFractionState, gridScrollFractionState) {
                {
                    if (activeLayout == LibraryCollectionLayout.WATERFALL) {
                        gridScrollFractionState.value
                    } else {
                        listScrollFractionState.value
                    }
                }
            }
            FavoritesTopBar(
                uiState = uiState,
                actions = actions,
                effectiveSearchExpanded = effectiveSearchExpanded,
                scrollFractionProvider = scrollFractionProvider,
                activeLayout = activeLayout,
                onSearchExpandedChange = onSearchExpandedChange,
                onBack = navigator::navigateBack,
                onToggleLayout = { standaloneLayout = activeLayout.toggled() },
                onClearSite = { showClearConfirm = true },
                onSizeChanged = { topBarHeightPx.intValue = it.height },
            )
        }
        if (uiState.selectionMode) {
            FavoritesSelectionToolbar(uiState, actions, onOrganize = { organizeTargets = it },
                onAddToShelf = { shelfPickerTargets = it }, onRemove = { showBulkRemoveConfirm = true })
        }
        key(uiState.visibility) {
            LibraryActionFeedbackEventHost(viewModel.feedbackEvents, uiState.selectionMode, isScrolled)
        }
    }
    FavoritesOverlays(uiState, actions, shelfPickerTargets, showBulkRemoveConfirm, showClearConfirm, organizeTargets, showFolderManager,
        onDismissBulkRemove = { showBulkRemoveConfirm = false }, onDismissShelfPicker = { shelfPickerTargets = null },
        onDismissClear = { showClearConfirm = false }, onDismissOrganize = { organizeTargets = null },
        onDismissFolderManager = { showFolderManager = false }, onOpenFolderManager = { showFolderManager = true })
}

@Composable
private fun rememberFavoritesTopMetrics(embedded: Boolean): Pair<Dp, MutableIntState> {
    val density = LocalDensity.current
    val topBarHeightPx = remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = when {
        embedded -> 4.dp
        topBarHeightPx.intValue > 0 -> with(density) { topBarHeightPx.intValue.toDp() } + 8.dp
        else -> fallbackTopPadding
    }
    return contentTopPadding to topBarHeightPx
}

@Composable
internal fun FavoriteConfirmationDialogs(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    showBulkRemoveConfirm: Boolean,
    shelfPickerTargets: List<FavoriteItem>?,
    showClearConfirm: Boolean,
    onDismissRemove: () -> Unit,
    onDismissShelves: () -> Unit,
    onDismissClear: () -> Unit,
) {
    if (showBulkRemoveConfirm) {
        val count = uiState.selectedKeys.size
        RavenConfirmDialog(
            onDismissRequest = { onDismissRemove() },
            title = "批量移除 $count 项收藏？",
            message = "将从收藏列表中移除所选作品，历史记录、片单与本地下载不受影响。",
            confirmLabel = "确认移除",
            destructive = true,
            onConfirm = {
                onDismissRemove()
                actions.item.removeSelected()
            },
        )
    }

    shelfPickerTargets?.let { targets ->
        val mediaTargets = targets.filter { it.toShelfItemOrNull() != null }
        ShelfPickerBottomSheet(
            shelves = uiState.shelves,
            itemCount = mediaTargets.size,
            onSelectShelf = { shelfId -> actions.item.addFavoritesToShelf(shelfId, mediaTargets) },
            onCreateAndAdd = { name -> actions.item.createShelfAndAddFavorites(name, mediaTargets) },
            onDismiss = { onDismissShelves() },
        )
    }

    val siteId = uiState.siteFilter
    if (showClearConfirm && siteId != null) {
        val label = uiState.siteLabels[siteId] ?: siteId.value
        RavenConfirmDialog(
            onDismissRequest = { onDismissClear() },
            title = "清空「$label」的可见收藏？",
            message = "该站点当前可见的收藏条目将被永久移除。",
            confirmLabel = "确认清空",
            destructive = true,
            onConfirm = {
                onDismissClear()
                actions.item.clearSiteFavorites(siteId)
            },
        )
    }
}

/**
 * Guards against briefly rendering favorites of a prior private-library visibility state while the
 * new visibility policy is still settling.
 */
internal fun resolveVisibleFavoritesState(
    cached: FavoritesUiState,
    visibility: PrivateLibraryVisibility?,
    currentVisibility: PrivateLibraryVisibility?,
): FavoritesUiState =
    if (cached.visibility == visibility && visibility == currentVisibility) cached else FavoritesUiState()
