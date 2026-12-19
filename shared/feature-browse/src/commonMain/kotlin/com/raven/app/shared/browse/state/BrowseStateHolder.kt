package com.raven.app.shared.browse.state

import com.raven.app.shared.browse.data.BrowseGateway
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowsePageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Unidirectional MVI state holder for `:shared:feature-browse`.
 * Cancels superseded site/search loads and deduplicates paginated items by [BrowseCardItem.compositeKey].
 */
class BrowseStateHolder(
    private val gateway: BrowseGateway,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(BrowseUiState())
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null

    fun initialize() {
        activeLoadJob?.cancel()
        activeLoadJob = scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val sites = gateway.listActiveSites()
                val firstSiteId = _uiState.value.activeSiteId
                    ?.takeIf { id -> sites.any { it.id == id } }
                    ?: sites.firstOrNull()?.id
                _uiState.update { it.copy(sites = sites, activeSiteId = firstSiteId) }
                if (firstSiteId == null) {
                    _uiState.update { it.copy(isLoading = false, sections = emptyList(), items = emptyList()) }
                    return@launch
                }
                loadSitePage(siteId = firstSiteId, filter = _uiState.value.filter, page = 1, append = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = e.message ?: "加载站点失败",
                    )
                }
            }
        }
    }

    fun selectSite(siteId: String) {
        if (siteId == _uiState.value.activeSiteId && _uiState.value.errorMessage == null) return
        val resetFilter = BrowseFilterState()
        _uiState.update {
            it.copy(
                activeSiteId = siteId,
                filter = resetFilter,
                sections = emptyList(),
                items = emptyList(),
                page = 1,
                hasMore = false,
                errorMessage = null,
            )
        }
        startLoad(siteId = siteId, filter = resetFilter, page = 1, append = false, refreshing = false)
    }

    fun updateQuery(query: String) {
        _uiState.update { it.copy(filter = it.filter.copy(query = query)) }
    }

    fun submitSearch() {
        val siteId = _uiState.value.activeSiteId ?: return
        startLoad(siteId = siteId, filter = _uiState.value.filter, page = 1, append = false, refreshing = false)
    }

    fun applyFilter(filter: BrowseFilterState) {
        _uiState.update { it.copy(filter = filter, filterSheetOpen = false) }
        val siteId = _uiState.value.activeSiteId ?: return
        startLoad(siteId = siteId, filter = filter, page = 1, append = false, refreshing = false)
    }

    fun clearFilters() {
        val cleared = BrowseFilterState()
        applyFilter(cleared)
    }

    fun loadNextPage() {
        val current = _uiState.value
        val siteId = current.activeSiteId ?: return
        if (current.isLoading || current.isLoadingMore || !current.hasMore) return
        startLoad(
            siteId = siteId,
            filter = current.filter,
            page = current.page + 1,
            append = true,
            refreshing = false,
        )
    }

    fun refresh() {
        val current = _uiState.value
        val siteId = current.activeSiteId
        if (siteId == null) {
            initialize()
            return
        }
        startLoad(siteId = siteId, filter = current.filter, page = 1, append = false, refreshing = true)
    }

    fun retry() = refresh()

    fun setFilterSheetOpen(open: Boolean) {
        _uiState.update { it.copy(filterSheetOpen = open) }
    }

    fun toggleFavorite(item: BrowseCardItem) {
        val nextFavorited = !item.isFavorited
        updateFavoriteFlag(item.compositeKey, nextFavorited)
        scope.launch {
            try {
                gateway.toggleFavorite(item, nextFavorited)
            } catch (e: CancellationException) {
                updateFavoriteFlag(item.compositeKey, item.isFavorited)
                throw e
            } catch (e: Exception) {
                updateFavoriteFlag(item.compositeKey, item.isFavorited)
                _uiState.update { it.copy(errorMessage = e.message ?: "收藏操作失败") }
            }
        }
    }

    private fun startLoad(
        siteId: String,
        filter: BrowseFilterState,
        page: Int,
        append: Boolean,
        refreshing: Boolean,
    ) {
        activeLoadJob?.cancel()
        activeLoadJob = scope.launch {
            _uiState.update {
                it.copy(
                    isLoading = !append && !refreshing,
                    isRefreshing = refreshing,
                    isLoadingMore = append,
                    errorMessage = null,
                )
            }
            try {
                loadSitePage(siteId = siteId, filter = filter, page = page, append = append)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = e.message ?: "内容加载失败",
                    )
                }
            }
        }
    }

    private suspend fun loadSitePage(
        siteId: String,
        filter: BrowseFilterState,
        page: Int,
        append: Boolean,
    ) {
        val incognito = gateway.isIncognito(siteId)
        val result = if (filter.hasActiveFilters) {
            gateway.search(siteId = siteId, filter = filter, page = page)
        } else {
            gateway.loadHome(siteId = siteId, page = page)
        }
        _uiState.update { current ->
            val mergedItems = mergeUniqueItems(current.items, result, append)
            current.copy(
                sections = if (append) current.sections else result.sections,
                items = mergedItems,
                page = result.page,
                hasMore = result.hasMore,
                isIncognito = incognito,
                isLoading = false,
                isRefreshing = false,
                isLoadingMore = false,
                errorMessage = null,
                availableSorts = result.availableSorts.ifEmpty { current.availableSorts },
                availableTags = result.availableTags.ifEmpty { current.availableTags },
            )
        }
    }

    private fun mergeUniqueItems(
        existing: List<BrowseCardItem>,
        result: BrowsePageResult,
        append: Boolean,
    ): List<BrowseCardItem> {
        val combined = if (append) existing + result.items else result.items
        return combined.distinctBy { it.compositeKey }
    }

    private fun updateFavoriteFlag(compositeKey: String, favorited: Boolean) {
        _uiState.update { current ->
            current.copy(
                items = current.items.map { item ->
                    if (item.compositeKey == compositeKey) item.copy(isFavorited = favorited) else item
                },
                sections = current.sections.map { section ->
                    section.copy(
                        items = section.items.map { item ->
                            if (item.compositeKey == compositeKey) item.copy(isFavorited = favorited) else item
                        },
                    )
                },
            )
        }
    }
}
