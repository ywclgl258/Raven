package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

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
    val message: String? = null,
)

/**
 * Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues.
 */
data class FavoritesParams(
    val initialSiteId: SiteId? = null,
)

private data class FavoritesControls(
    val searchQuery: String = "",
    val kindFilter: FavoriteKindFilter = FavoriteKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val message: String? = null,
)

class FavoritesViewModel(
    private val favoriteRepository: FavoriteRepository,
    private val shelfRepository: ShelfRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    initialSiteId: SiteId? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(FavoritesControls(siteFilter = initialSiteId))

    val uiState: StateFlow<FavoritesUiState> = combine(
        favoriteRepository.observeMediaFavorites(),
        shelfRepository.observeShelvesWithSummary(),
        controls,
    ) { allFavorites, shelves, ctrl ->
        val query = ctrl.searchQuery.trim().lowercase()
        val filtered = allFavorites.filter { fav ->
            val siteLabel = siteRegistry.displayNameFor(fav.siteId)
            val matchesQuery = query.isEmpty() ||
                fav.title.lowercase().contains(query) ||
                fav.targetId.lowercase().contains(query) ||
                siteLabel.lowercase().contains(query) ||
                fav.siteId.value.lowercase().contains(query)
            val matchesKind = ctrl.kindFilter.kind == null || fav.kind == ctrl.kindFilter.kind
            val matchesSite = ctrl.siteFilter == null || fav.siteId == ctrl.siteFilter
            matchesQuery && matchesKind && matchesSite
        }
        val validKeys = filtered.mapTo(mutableSetOf()) { it.compositeKey }
        FavoritesUiState(
            searchQuery = ctrl.searchQuery,
            kindFilter = ctrl.kindFilter,
            siteFilter = ctrl.siteFilter,
            totalCount = allFavorites.size,
            items = filtered,
            siteOptions = siteRegistry.buildSiteFilterOptions(allFavorites.map { it.siteId }),
            siteLabels = allFavorites.associate { it.siteId to siteRegistry.displayNameFor(it.siteId) },
            shelves = shelves,
            selectionMode = ctrl.selectionMode,
            selectedKeys = ctrl.selectedKeys.intersect(validKeys),
            message = ctrl.message,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FavoritesUiState(),
    )

    fun pluginFor(siteId: SiteId): SitePlugin? = siteRegistry.get(siteId)

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectKindFilter(filter: FavoriteKindFilter) {
        controls.update { it.copy(kindFilter = filter) }
    }

    fun selectSiteFilter(siteId: SiteId?) {
        controls.update { it.copy(siteFilter = siteId) }
    }

    fun toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
        controls.update {
            it.copy(
                selectionMode = enabled,
                selectedKeys = if (enabled) it.selectedKeys else emptySet(),
            )
        }
    }

    fun toggleSelectItem(item: FavoriteItem) {
        controls.update { current ->
            val next = if (item.compositeKey in current.selectedKeys) {
                current.selectedKeys - item.compositeKey
            } else {
                current.selectedKeys + item.compositeKey
            }
            current.copy(selectionMode = true, selectedKeys = next)
        }
    }

    fun selectRange(keys: Collection<String>) {
        if (keys.isEmpty()) return
        controls.update { current ->
            current.copy(selectionMode = true, selectedKeys = current.selectedKeys + keys)
        }
    }

    fun selectAllVisible() {
        val visibleKeys = uiState.value.items.mapTo(linkedSetOf()) { it.compositeKey }
        controls.update { it.copy(selectionMode = true, selectedKeys = visibleKeys) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedKeys = emptySet()) }
    }

    fun removeFavorite(item: FavoriteItem) {
        viewModelScope.launch(dispatchers.io) {
            favoriteRepository.remove(item.siteId, item.kind, item.targetId)
            controls.update { it.copy(message = "已取消收藏") }
        }
    }

    fun removeSelected() {
        val snapshot = uiState.value
        val targets = snapshot.items.filter { it.compositeKey in snapshot.selectedKeys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            for (fav in targets) {
                favoriteRepository.remove(fav.siteId, fav.kind, fav.targetId)
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = "已移除 ${targets.size} 项收藏",
                )
            }
        }
    }

    fun clearSiteFavorites(siteId: SiteId) {
        viewModelScope.launch(dispatchers.io) {
            favoriteRepository.clearBySite(siteId)
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = "已清空 ${siteRegistry.displayNameFor(siteId)} 的收藏",
                )
            }
        }
    }

    fun addFavoritesToShelf(
        shelfId: String,
        items: List<FavoriteItem>,
    ) {
        val shelfItems = items.mapNotNull { it.toShelfItemOrNull(shelfId) }
        if (shelfItems.isEmpty()) {
            controls.update { it.copy(message = "仅支持将视频、漫画、写真作品加入片单") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            val added = shelfRepository.addItems(shelfId, shelfItems)
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = if (added > 0) "已将 $added 项作品加入片单" else "所选作品已在目标片单中",
                )
            }
        }
    }

    fun createShelfAndAddFavorites(
        shelfName: String,
        items: List<FavoriteItem>,
    ) {
        val shelfItems = items.mapNotNull { it.toShelfItemOrNull() }
        if (shelfItems.isEmpty()) {
            controls.update { it.copy(message = "仅支持将视频、漫画、写真作品加入片单") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val created = shelfRepository.createShelf(name = shelfName)
                val added = shelfRepository.addItems(created.id, shelfItems)
                created.name to added
            }.onSuccess { (name, added) ->
                controls.update {
                    it.copy(
                        selectionMode = false,
                        selectedKeys = emptySet(),
                        message = "已创建「$name」并加入 $added 项作品",
                    )
                }
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "创建片单失败") }
            }
        }
    }

    fun clearMessage() {
        controls.update { it.copy(message = null) }
    }
}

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
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var shelfPickerTargets by remember { mutableStateOf<List<FavoriteItem>?>(null) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var showBulkRemoveConfirm by rememberSaveable { mutableStateOf(false) }
    var standaloneLayout by rememberSaveable(collectionLayout) { mutableStateOf(collectionLayout) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val activeLayout = if (embedded) collectionLayout else standaloneLayout

    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFraction by rememberRavenTopBarScrollFraction(listState)
    val gridScrollFraction by rememberRavenTopBarScrollFraction(gridState)
    val scrollFraction = if (activeLayout == LibraryCollectionLayout.WATERFALL) {
        gridScrollFraction
    } else {
        listScrollFraction
    }
    LaunchedEffect(embedded, scrollFraction, onScrollFractionChange) {
        if (embedded) {
            onScrollFractionChange?.invoke(scrollFraction)
        }
    }

    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = if (embedded) {
        4.dp
    } else if (topBarHeightPx > 0) {
        with(density) { topBarHeightPx.toDp() } + 8.dp
    } else {
        fallbackTopPadding
    }
    val topBarFrostedFraction = if (effectiveSearchExpanded) maxOf(scrollFraction, 1f) else scrollFraction

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("favorites_screen"),
    ) {
        if (activeLayout == LibraryCollectionLayout.WATERFALL) {
            FavoritesWaterfallContent(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                gridState = gridState,
                contentTopPadding = contentTopPadding,
                showInlineSearch = embedded,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onAddToShelf = { shelfPickerTargets = listOf(it) },
            )
        } else {
            FavoritesListContent(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                listState = listState,
                contentTopPadding = contentTopPadding,
                showInlineSearch = embedded,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onAddToShelf = { shelfPickerTargets = listOf(it) },
            )
        }

        if (!embedded) {
            RavenExpandableSearchTopBar(
                title = "我的收藏",
                subtitle = "共 ${uiState.items.size} / ${uiState.totalCount} 项",
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = viewModel::updateSearchQuery,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                searchPlaceholder = "搜索收藏的作品或站点…",
                frostedFraction = topBarFrostedFraction,
                showBottomHairline = topBarFrostedFraction > 0.05f,
                collapseFraction = scrollFraction,
                ambientTint = colors.crimson,
                ambientGlowAlpha = 0.08f,
                navigationIcon = {
                    IconButton(onClick = navigator::navigateBack) {
                        Icon(
                            imageVector = RavenIcons.AutoMirrored.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.inkPrimary,
                        )
                    }
                },
                actions = {
                    LibraryCollectionLayoutButton(
                        layout = activeLayout,
                        onToggle = { standaloneLayout = activeLayout.toggled() },
                    )
                    IconButton(
                        onClick = { viewModel.toggleSelectionMode() },
                        modifier = Modifier.testTag("favorites_multiselect_button"),
                    ) {
                        Icon(
                            imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                            contentDescription = "批量管理",
                            tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                        )
                    }
                    if (uiState.siteFilter != null && uiState.items.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearConfirm = true },
                            modifier = Modifier.testTag("favorites_clear_site_button"),
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.DeleteOutline,
                                contentDescription = "清空当前站点收藏",
                                tint = colors.inkSecondary,
                            )
                        }
                    }
                },
                searchButtonTestTag = "favorites_search_button",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            )
        }

        if (uiState.selectionMode) {
            val selectedItems = uiState.items.filter { it.compositeKey in uiState.selectedKeys }
            RavenFloatingToolbar(
                selectedCount = selectedItems.size,
                onClearSelection = viewModel::clearSelection,
                actions = listOf(
                    RavenToolbarAction(
                        id = "select_all",
                        label = "全选",
                        icon = RavenIcons.Outlined.SelectAll,
                        enabled = uiState.items.isNotEmpty(),
                        onClick = viewModel::selectAllVisible,
                    ),
                    RavenToolbarAction(
                        id = "add_shelf",
                        label = "加入片单",
                        icon = RavenIcons.Outlined.BookmarkBorder,
                        enabled = selectedItems.isNotEmpty(),
                        onClick = {
                            if (selectedItems.isNotEmpty()) shelfPickerTargets = selectedItems
                        },
                    ),
                    RavenToolbarAction(
                        id = "remove",
                        label = "移除",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        enabled = selectedItems.isNotEmpty(),
                        onClick = {
                            if (selectedItems.isNotEmpty()) showBulkRemoveConfirm = true
                        },
                    ),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .testTag("favorites_floating_toolbar"),
            )
        }
    }

    if (showBulkRemoveConfirm) {
        val count = uiState.selectedKeys.size
        RavenConfirmDialog(
            onDismissRequest = { showBulkRemoveConfirm = false },
            title = "批量移除 $count 项收藏？",
            message = "将从收藏列表中移除所选作品，历史记录、片单与本地下载不受影响。",
            confirmLabel = "确认移除",
            destructive = true,
            onConfirm = {
                showBulkRemoveConfirm = false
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
            onDismiss = { shelfPickerTargets = null },
        )
    }

    if (showClearConfirm && uiState.siteFilter != null) {
        val siteId = uiState.siteFilter!!
        val label = uiState.siteLabels[siteId] ?: siteId.value
        RavenConfirmDialog(
            onDismissRequest = { showClearConfirm = false },
            title = "清空「$label」的全部收藏？",
            message = "该站点的所有收藏条目将被移除，此操作不可撤销。",
            confirmLabel = "确认清空",
            destructive = true,
            onConfirm = {
                showClearConfirm = false
                viewModel.clearSiteFavorites(siteId)
            },
        )
    }
}

@Composable
private fun FavoritesListContent(
    uiState: FavoritesUiState,
    viewModel: FavoritesViewModel,
    navigator: LibraryNavigator,
    listState: LazyListState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    val orderedKeys = remember(uiState.items) { uiState.items.map { it.compositeKey } }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .libraryListDragSelect(
                    listState = listState,
                    orderedKeys = orderedKeys,
                    onSelectKeys = viewModel::selectRange,
                ),
            contentPadding = PaddingValues(top = contentTopPadding, bottom = if (uiState.selectionMode) 96.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        if (!uiState.message.isNullOrBlank()) {
            item(key = "fav_msg") {
                LibraryFeedbackBanner(
                    message = uiState.message.orEmpty(),
                    tone = RavenStatusTone.ACCENT,
                    onDismiss = viewModel::clearMessage,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        item(key = "fav_kind_chips") {
            if (showInlineSearch) {
                LibraryExpandableInlineSearchRow(
                    query = uiState.searchQuery,
                    onQueryChange = viewModel::updateSearchQuery,
                    expanded = searchExpanded,
                    onExpandedChange = onSearchExpandedChange,
                    placeholder = "搜索收藏的作品或站点…",
                    searchButtonTestTag = "favorites_search_button",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    leadingContent = {
                        RavenFilterChipRow(
                            items = FavoriteKindFilter.entries,
                            selectedItem = uiState.kindFilter,
                            labelProvider = { it.label },
                            onItemSelected = viewModel::selectKindFilter,
                            keyProvider = { it.name },
                            contentPadding = PaddingValues(horizontal = 0.dp),
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
            } else {
                RavenFilterChipRow(
                    items = FavoriteKindFilter.entries,
                    selectedItem = uiState.kindFilter,
                    labelProvider = { it.label },
                    onItemSelected = viewModel::selectKindFilter,
                    keyProvider = { it.name },
                )
            }
        }

        if (uiState.siteOptions.isNotEmpty()) {
            item(key = "fav_site_chips") {
                LibrarySiteFilterChips(
                    options = uiState.siteOptions,
                    selectedSiteId = uiState.siteFilter,
                    onSelectSite = viewModel::selectSiteFilter,
                )
            }
        }

        if (uiState.items.isEmpty()) {
            item(key = "fav_empty") {
                FavoritesEmptyState(uiState)
            }
        } else {
            items(
                items = uiState.items,
                key = { it.compositeKey },
            ) { fav ->
                val selected = fav.compositeKey in uiState.selectedKeys
                val siteLabel = uiState.siteLabels[fav.siteId] ?: fav.siteId.value
                val mediaItem = fav.toMediaItemOrNull()

                if (mediaItem != null) {
                    RavenCompactMediaRow(
                        item = mediaItem,
                        onClick = {
                            if (uiState.selectionMode) {
                                viewModel.toggleSelectItem(fav)
                            } else {
                                navigator.openFavorite(fav, viewModel.pluginFor(fav.siteId))
                            }
                        },
                        onLongClick = { viewModel.toggleSelectItem(fav) },
                        subtitle = "$siteLabel · ${fav.kind.displayLabel()} · ${formatRelativeTime(fav.addedAt)}",
                        trailingContent = {
                            if (uiState.selectionMode) {
                                SelectCheckBadge(selected = selected)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onAddToShelf(fav) },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            imageVector = RavenIcons.Outlined.BookmarkAdd,
                                            contentDescription = "加入片单",
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.removeFavorite(fav) },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            imageVector = RavenIcons.Outlined.DeleteOutline,
                                            contentDescription = "取消收藏",
                                            tint = colors.inkTertiary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .animateItem()
                            .padding(horizontal = 16.dp),
                    )
                } else {
                    // Tag / Author / Character favorite row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RavenShapes.CardShape)
                            .background(colors.surface1)
                            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                            .ravenSpringPress()
                            .clickable(role = Role.Button) {
                                if (uiState.selectionMode) {
                                    viewModel.toggleSelectItem(fav)
                                } else {
                                    navigator.openFavorite(fav, viewModel.pluginFor(fav.siteId))
                                }
                            }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RavenShapes.ControlShape)
                                .background(colors.surface2),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (fav.kind == FavoriteKind.AUTHOR) {
                                    RavenIcons.Outlined.Person
                                } else {
                                    RavenIcons.Outlined.Tag
                                },
                                contentDescription = null,
                                tint = colors.crimson,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = fav.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RavenStatusPill(text = fav.kind.displayLabel())
                                Text(
                                    text = "$siteLabel · ${formatRelativeTime(fav.addedAt)}",
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (uiState.selectionMode) {
                            SelectCheckBadge(selected = selected)
                        } else {
                            IconButton(
                                onClick = { viewModel.removeFavorite(fav) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = RavenIcons.Outlined.DeleteOutline,
                                    contentDescription = "取消收藏",
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}

@Composable
private fun FavoritesWaterfallContent(
    uiState: FavoritesUiState,
    viewModel: FavoritesViewModel,
    navigator: LibraryNavigator,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
) {
    val orderedKeys = remember(uiState.items) { uiState.items.map { it.compositeKey } }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val columns = computeCollectionWaterfallColumns(maxWidth.value.toInt())
        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .libraryStaggeredDragSelect(
                    staggeredGridState = gridState,
                    orderedKeys = orderedKeys,
                    onSelectKeys = viewModel::selectRange,
                )
                .testTag("favorites_waterfall_grid"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentTopPadding,
                bottom = if (uiState.selectionMode) 96.dp else 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp,
        ) {
            if (!uiState.message.isNullOrBlank()) {
                item(key = "fav_msg", span = StaggeredGridItemSpan.FullLine) {
                    LibraryFeedbackBanner(
                        message = uiState.message.orEmpty(),
                        tone = RavenStatusTone.ACCENT,
                        onDismiss = viewModel::clearMessage,
                    )
                }
            }

            item(key = "fav_kind_chips", span = StaggeredGridItemSpan.FullLine) {
                if (showInlineSearch) {
                    LibraryExpandableInlineSearchRow(
                        query = uiState.searchQuery,
                        onQueryChange = viewModel::updateSearchQuery,
                        expanded = searchExpanded,
                        onExpandedChange = onSearchExpandedChange,
                        placeholder = "搜索收藏的作品或站点…",
                        searchButtonTestTag = "favorites_search_button",
                        leadingContent = {
                            RavenFilterChipRow(
                                items = FavoriteKindFilter.entries,
                                selectedItem = uiState.kindFilter,
                                labelProvider = { it.label },
                                onItemSelected = viewModel::selectKindFilter,
                                keyProvider = { it.name },
                                contentPadding = PaddingValues(horizontal = 0.dp),
                                modifier = Modifier.weight(1f),
                            )
                        },
                    )
                } else {
                    RavenFilterChipRow(
                        items = FavoriteKindFilter.entries,
                        selectedItem = uiState.kindFilter,
                        labelProvider = { it.label },
                        onItemSelected = viewModel::selectKindFilter,
                        keyProvider = { it.name },
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    )
                }
            }

            if (uiState.siteOptions.isNotEmpty()) {
                item(key = "fav_site_chips", span = StaggeredGridItemSpan.FullLine) {
                    LibrarySiteFilterChips(
                        options = uiState.siteOptions,
                        selectedSiteId = uiState.siteFilter,
                        onSelectSite = viewModel::selectSiteFilter,
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    )
                }
            }

            if (uiState.items.isEmpty()) {
                item(key = "fav_empty", span = StaggeredGridItemSpan.FullLine) {
                    FavoritesEmptyState(uiState)
                }
            } else {
                staggeredItems(
                    items = uiState.items,
                    key = { it.compositeKey },
                ) { fav ->
                    val selected = fav.compositeKey in uiState.selectedKeys
                    val siteLabel = uiState.siteLabels[fav.siteId] ?: fav.siteId.value
                    val mediaItem = fav.toMediaItemOrNull()

                    if (mediaItem != null) {
                        FavoriteMediaWaterfallCard(
                            fav = fav,
                            mediaItem = mediaItem,
                            siteLabel = siteLabel,
                            selectionMode = uiState.selectionMode,
                            selected = selected,
                            onClick = {
                                if (uiState.selectionMode) {
                                    viewModel.toggleSelectItem(fav)
                                } else {
                                    navigator.openFavorite(fav, viewModel.pluginFor(fav.siteId))
                                }
                            },
                            onLongClick = { viewModel.toggleSelectItem(fav) },
                            onAddToShelf = { onAddToShelf(fav) },
                            onRemove = { viewModel.removeFavorite(fav) },
                        )
                    } else {
                        FavoriteShortWaterfallCard(
                            fav = fav,
                            siteLabel = siteLabel,
                            selectionMode = uiState.selectionMode,
                            selected = selected,
                            onClick = {
                                if (uiState.selectionMode) {
                                    viewModel.toggleSelectItem(fav)
                                } else {
                                    navigator.openFavorite(fav, viewModel.pluginFor(fav.siteId))
                                }
                            },
                            onRemove = { viewModel.removeFavorite(fav) },
                        )
                    }
                }
            }
        }
        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}

@Composable
private fun FavoritesEmptyState(uiState: FavoritesUiState) {
    RavenEmptyState(
        title = if (uiState.totalCount == 0) "暂无收藏内容" else "没有匹配的收藏",
        message = if (uiState.totalCount == 0) {
            "收藏喜欢的作品、标签或作者后，可在这里跨站统一检索并批量整理进片单。"
        } else {
            "尝试清除关键词或切换类型与站点筛选。"
        },
        icon = RavenIcons.Outlined.FavoriteBorder,
    )
}

@Composable
private fun FavoriteMediaWaterfallCard(
    fav: FavoriteItem,
    mediaItem: MediaItem,
    siteLabel: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("favorites_waterfall_card_${fav.compositeKey}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (fav.kind == FavoriteKind.VIDEO) {
                RavenVideoCard(
                    item = mediaItem,
                    onClick = onClick,
                    modifier = Modifier.fillMaxWidth(),
                    onLongClick = onLongClick,
                    subtitleOverride = "$siteLabel · ${fav.kind.displayLabel()} · ${formatRelativeTime(fav.addedAt)}",
                )
            } else {
                RavenGalleryCard(
                    item = mediaItem,
                    onClick = onClick,
                    modifier = Modifier.fillMaxWidth(),
                    onLongClick = onLongClick,
                )
            }
            if (selectionMode) {
                SelectCheckBadge(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp),
                )
            }
        }
        if (!selectionMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onAddToShelf,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("favorites_waterfall_shelf_${fav.compositeKey}"),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.BookmarkAdd,
                        contentDescription = "加入片单",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("favorites_waterfall_delete_${fav.compositeKey}"),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteOutline,
                        contentDescription = "取消收藏",
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteShortWaterfallCard(
    fav: FavoriteItem,
    siteLabel: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("favorites_waterfall_card_${fav.compositeKey}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (fav.kind == FavoriteKind.AUTHOR) {
                    RavenIcons.Outlined.Person
                } else {
                    RavenIcons.Outlined.Tag
                },
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = fav.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenStatusPill(text = fav.kind.displayLabel())
                Text(
                    text = "$siteLabel · ${formatRelativeTime(fav.addedAt)}",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selectionMode) {
            SelectCheckBadge(selected = selected)
        } else {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.DeleteOutline,
                    contentDescription = "取消收藏",
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
