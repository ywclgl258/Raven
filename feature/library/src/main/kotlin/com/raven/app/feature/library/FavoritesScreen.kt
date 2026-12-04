package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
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
    val uiState = visibleFavoritesState(viewModel)
    val colors = LocalRavenColors.current

    var shelfPickerTargets by remember { mutableStateOf<List<FavoriteItem>?>(null) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var showBulkRemoveConfirm by rememberSaveable { mutableStateOf(false) }
    var standaloneLayout by rememberSaveable(collectionLayout, saver = LibraryCollectionLayoutSaver) { mutableStateOf(collectionLayout) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val activeLayout = if (embedded) collectionLayout else standaloneLayout

    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFraction by rememberRavenTopBarScrollFraction(listState)
    val gridScrollFraction by rememberRavenTopBarScrollFraction(gridState)
    val scrollFraction = if (activeLayout == LibraryCollectionLayout.WATERFALL) gridScrollFraction else listScrollFraction
    LaunchedEffect(embedded, scrollFraction, onScrollFractionChange) {
        if (embedded) onScrollFractionChange?.invoke(scrollFraction)
    }
    LibraryReselectScrollEffect(listState, enabled = embedded && activeLayout == LibraryCollectionLayout.LIST)
    LibraryReselectScrollEffect(gridState, enabled = embedded && activeLayout == LibraryCollectionLayout.WATERFALL)
    BackHandler(enabled = uiState.selectionMode, onBack = viewModel::clearSelection)

    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = when {
        embedded -> 4.dp
        topBarHeightPx > 0 -> with(density) { topBarHeightPx.toDp() } + 8.dp
        else -> fallbackTopPadding
    }
    val onFavoriteClick: (FavoriteItem) -> Unit = { favorite ->
        if (uiState.selectionMode) viewModel.toggleSelectItem(favorite)
        else navigator.openFavorite(favorite, viewModel.pluginFor(favorite.siteId))
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("favorites_screen"),
    ) {
        val onSearchExpandedChange: (Boolean) -> Unit = { searchExpanded = it }
        val onAddToShelf: (FavoriteItem) -> Unit = { shelfPickerTargets = listOf(it) }
        if (activeLayout == LibraryCollectionLayout.WATERFALL) {
            FavoritesWaterfallContent(uiState, viewModel, onFavoriteClick, gridState, contentTopPadding,
                embedded, effectiveSearchExpanded, onSearchExpandedChange, onAddToShelf)
        } else {
            FavoritesListContent(uiState, viewModel, onFavoriteClick, listState, contentTopPadding,
                embedded, effectiveSearchExpanded, onSearchExpandedChange, onAddToShelf)
        }
        if (!embedded) {
            FavoritesTopBar(uiState, viewModel, effectiveSearchExpanded, scrollFraction, activeLayout,
                onSearchExpandedChange, navigator::navigateBack, { standaloneLayout = activeLayout.toggled() },
                { showClearConfirm = true }, { topBarHeightPx = it.height })
        }
        if (uiState.selectionMode) {
            FavoritesSelectionToolbar(uiState, viewModel, { shelfPickerTargets = it }, { showBulkRemoveConfirm = true })
        }
        key(uiState.visibility) {
            LibraryActionFeedbackHost(viewModel.actionFeedback, uiState.selectionMode, scrollFraction > 0f)
        }
    }
    val visibleTargets = shelfPickerTargets?.filter { favorite -> uiState.items.any { it.compositeKey == favorite.compositeKey } }
    FavoriteConfirmationDialogs(uiState, viewModel, showBulkRemoveConfirm, visibleTargets?.takeIf { it.isNotEmpty() }, showClearConfirm,
        { showBulkRemoveConfirm = false }, { shelfPickerTargets = null }, { showClearConfirm = false })
}

enum class FavoriteKindFilter(val label: String, val kind: FavoriteKind?) {
    ALL("全部", null),
    VIDEO("视频", FavoriteKind.VIDEO),
    COMIC("漫画", FavoriteKind.COMIC),
    PHOTO("写真", FavoriteKind.PHOTO),
    AUDIO("音声", FavoriteKind.AUDIO),
}

data class FavoritesUiState(
    val searchQuery: String = "",
    val kindFilter: FavoriteKindFilter = FavoriteKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val totalCount: Int = 0,
    val items: List<FavoriteItem> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    internal val visibility: PrivateLibraryVisibility? = null,
)

/**
 * Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues.
 */
data class FavoritesParams(
    val initialSiteId: SiteId? = null,
)

@Composable
internal fun FavoriteConfirmationDialogs(
    uiState: FavoritesUiState,
    viewModel: FavoritesViewModel,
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
                viewModel.removeSelected()
            },
        )
    }

    shelfPickerTargets?.let { targets ->
        val mediaTargets = targets.filter { it.toShelfItemOrNull() != null }
        ShelfPickerBottomSheet(
            shelves = uiState.shelves,
            itemCount = mediaTargets.size,
            onSelectShelf = { shelfId -> viewModel.addFavoritesToShelf(shelfId, mediaTargets) },
            onCreateAndAdd = { name -> viewModel.createShelfAndAddFavorites(name, mediaTargets) },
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
                viewModel.clearSiteFavorites(siteId)
            },
        )
    }
}

@Composable
internal fun visibleFavoritesState(viewModel: FavoritesViewModel): FavoritesUiState {
    val cached by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsState(initial = viewModel.currentVisibility())
    return if (cached.visibility == visibility && visibility == viewModel.currentVisibility()) cached else FavoritesUiState()
}
