package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ExploreLoadKey(
    val siteId: SiteId,
    val kind: MediaKind?,
    val filter: ExploreFilterState,
    val authEpoch: Long,
    val isBrowsing: Boolean,
    val requiresAuth: Boolean,
    val pluginVersion: Long = 0,
)

internal data class ExploreLoadState(
    val loadedKey: ExploreLoadKey? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val connectionIssue: Boolean = false,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val pageTitle: String? = null,
)

internal class ExploreFeedLoader(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val requests: ExploreFeedRequests,
    private val sessionStore: SiteSessionStore?,
) {
    val state = MutableStateFlow(ExploreLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    private var pendingPrivatePage: ExploreLoadState? = null

    fun loadIfNeeded(key: ExploreLoadKey) {
        if (!key.isBrowsing) {
            stop()
            pendingPrivatePage = null
            state.value = ExploreLoadState()
            return
        }
        val current = state.value
        if (current.loadedKey != key || (current.isLoading && loadJob?.isActive != true)) load(key, isRefresh = false)
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        val idle = state.value.copy(isRefreshing = false, isLoadingMore = false)
        val key = idle.loadedKey
        if (key?.requiresAuth == true) {
            pendingPrivatePage = idle.takeIf {
                sessionStore != null && it.rawItems.isNotEmpty() && matchesSession(key)
            }
            state.value = ExploreLoadState()
        } else {
            state.value = idle
        }
    }

    fun refresh() {
        val current = state.value
        val key = current.loadedKey ?: return
        if (sites.visible().none { it.id == key.siteId } || !matchesSession(key)) return
        load(key, isRefresh = current.rawItems.isNotEmpty())
    }

    fun load(key: ExploreLoadKey, isRefresh: Boolean) {
        val resume = pendingPrivatePage?.takeIf { it.loadedKey == key && !isRefresh }
        pendingPrivatePage = null
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val plugin = registry.get(key.siteId)
            val feedSource = plugin?.feedSource
            if (plugin == null || feedSource == null) {
                state.value = ExploreLoadState(loadedKey = key, isLoading = false, errorMessage = "当前站点不支持发现浏览")
                return@launch
            }
            state.update { current ->
                if (isRefresh && current.loadedKey == key) {
                    current.copy(isRefreshing = true, isLoading = false, errorMessage = null, connectionIssue = false, paginationErrorMessage = null, isLoadingMore = false)
                } else {
                    ExploreLoadState(loadedKey = key)
                }
            }
            try {
                if (key.requiresAuth) {
                    val signedIn = sessionStore != null && withContext(dispatchers.io) {
                        plugin.authProvider.currentAuthState().isAuthenticated
                    }
                    ensureActive()
                    if (!isCurrent(generation, key)) return@launch
                    if (!signedIn) {
                        state.value = ExploreLoadState(loadedKey = key, isLoading = false, authGateRequired = true)
                        return@launch
                    }
                    if (resume != null) {
                        state.value = resume
                        return@launch
                    }
                }
                val paging = BrowseFeedPaging(emptyList(), 1, 1, null, false)
                paging.loadFirstVisible(
                    fetch = { page, cursor ->
                        val request = requests.build(plugin, key.siteId, key.filter, page, cursor, key.kind)
                        withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    },
                    isVisible = { items ->
                        val filters = key.filter.advancedFilters
                        !filters.hasDateFilter || items.any { filters.matchesPublishedDate(it) }
                    },
                )
                ensureActive()
                if (!isCurrent(generation, key)) return@launch
                state.value = ExploreLoadState(
                    loadedKey = key,
                    isLoading = false,
                    rawItems = paging.items,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                    pageTitle = paging.title,
                )
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoading = false, isRefreshing = false) }
                throw error
            } catch (error: Throwable) {
                if (!isCurrent(generation, key)) return@launch
                val failure = error.recordBrowseFailure("ExploreFeed", deviceConnected = null)
                state.update { current ->
                    if (isRefresh && current.loadedKey == key && !failure.authRequired) {
                        current.copy(isLoading = false, isRefreshing = false, errorMessage = failure.message, connectionIssue = failure.connectionIssue)
                    } else {
                        ExploreLoadState(
                            loadedKey = key, isLoading = false, authGateRequired = failure.authRequired,
                            errorMessage = failure.message, connectionIssue = failure.connectionIssue,
                        )
                    }
                }
            }
        }
    }

    fun loadNextPage() {
        if (loadJob?.isActive == true || paginateJob?.isActive == true) return
        val snapshot = state.value
        val key = snapshot.loadedKey ?: return
        if (sites.visible().none { it.id == key.siteId }) return
        if (snapshot.isLoading || snapshot.isRefreshing || snapshot.isLoadingMore || snapshot.authGateRequired || !snapshot.hasMore) return
        val plugin = registry.get(key.siteId) ?: return
        if (key.authEpoch != sessionStore.browseEpoch(plugin)) return
        val feedSource = plugin.feedSource ?: return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val paging = BrowseFeedPaging(snapshot.rawItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                paging.append(
                    fetch = { page, cursor ->
                        val request = requests.build(plugin, key.siteId, key.filter, page, cursor, key.kind)
                        withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    },
                    countVisible = { items -> countVisible(items, key.filter.advancedFilters) },
                )
                ensureActive()
                if (isCurrent(generation, key)) publishAppend(key, paging, null)
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoadingMore = false) }
                throw error
            } catch (error: Throwable) {
                if (isCurrent(generation, key)) publishAppend(key, paging, error)
            }
        }
    }

    private fun isCurrent(generation: Long, key: ExploreLoadKey) = generation == requestGeneration && matchesSession(key)

    private fun matchesSession(key: ExploreLoadKey) = key.authEpoch == sessionStore.browseEpoch(registry.get(key.siteId))

    private fun publishAppend(key: ExploreLoadKey, paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            if (it.loadedKey != key) return@update it
            if (key.requiresAuth && error?.isAuthError() == true) {
                return@update ExploreLoadState(
                    loadedKey = key, isLoading = false, authGateRequired = true,
                    errorMessage = "登录状态已失效，请重新登录",
                )
            }
            it.copy(
                isLoadingMore = false,
                rawItems = paging.items,
                currentPage = paging.page,
                nextPage = paging.nextPage,
                nextCursor = paging.cursor,
                hasMore = paging.hasMore,
                paginationErrorMessage = error?.toBrowseErrorMessage(),
            )
        }
    }

    private fun countVisible(items: List<MediaItem>, filters: AdvancedSearchFilters): Int =
        if (filters.hasDateFilter) items.count { filters.matchesPublishedDate(it) } else items.size
}

internal fun AdvancedSearchFilters.matchesPublishedDate(item: MediaItem): Boolean =
    MediaDateParser.matchesDateRange(item.dateLabel, publishedFrom, publishedTo)
