package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(FavoritesControls(siteFilter = initialSiteId))

    internal val visibility = privateLibrary?.observe() ?: flowOf(null)
    internal fun currentVisibility() = privateLibrary?.snapshot()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<FavoritesUiState> = visibility.flatMapLatest { policy ->
        observeFavorites(policy).onStart { emit(FavoritesUiState(visibility = policy)) }
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0),
        initialValue = FavoritesUiState(),
    )

    private fun observeFavorites(policy: PrivateLibraryVisibility?) = combine(
        favoriteRepository.observeMediaFavorites(),
        shelfRepository.observeShelvesWithSummary(),
        controls,
    ) { favorites, shelves, ctrl ->
        val allFavorites = favorites.filter { policy?.allowsMedia(it.siteId, it.targetId) != false }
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
            visibility = policy,
        )
    }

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
            libraryActionResult { favoriteRepository.clearBySite(siteId) }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "清空收藏失败，请重试") }
                return@launch
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = "已清空 ${siteRegistry.displayNameFor(siteId)} 当前可见的收藏",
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
            libraryActionResult {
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
