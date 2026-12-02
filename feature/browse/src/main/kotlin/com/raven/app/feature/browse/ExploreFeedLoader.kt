package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ExploreLoadKey(val siteId: SiteId, val filter: ExploreFilterState)

internal data class ExploreLoadState(
    val loadedKey: ExploreLoadKey? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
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
    private val preferences: PreferencesRepository,
    private val blockedTerms: BlockedTermsRepository,
    private val filtering: BrowseFeedFiltering,
) {
    val state = MutableStateFlow(ExploreLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L

    fun loadIfNeeded(key: ExploreLoadKey) {
        val current = state.value
        if (current.loadedKey != key || (current.isLoading && loadJob?.isActive != true)) load(key, isRefresh = false)
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        state.update { it.copy(isRefreshing = false, isLoadingMore = false) }
    }

    fun refresh() {
        scope.launch {
            val settings = preferences.currentSettings()
            val siteId = sites.resolve(settings.activeSiteId)
            val key = ExploreLoadKey(siteId, requests.normalize(registry.get(siteId), settings.exploreFilterFor(siteId), settings.languageFor(siteId)))
            load(key, isRefresh = state.value.loadedKey == key && state.value.rawItems.isNotEmpty())
        }
    }

    fun load(key: ExploreLoadKey, isRefresh: Boolean) {
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val plugin = registry.get(key.siteId)
            val feedSource = plugin?.feedSource
            if (plugin == null || feedSource == null) {
                state.value = ExploreLoadState(loadedKey = key, isLoading = false, errorMessage = "当前站点不支持发现浏览")
                return@launch
            }
            state.update { current ->
                if (isRefresh && current.loadedKey == key) {
                    current.copy(isRefreshing = true, isLoading = false, errorMessage = null, paginationErrorMessage = null, isLoadingMore = false)
                } else {
                    ExploreLoadState(loadedKey = key)
                }
            }
            try {
                if (plugin.authProvider.requiresAuthGate &&
                    !withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }.isAuthenticated
                ) {
                    state.value = ExploreLoadState(loadedKey = key, isLoading = false, authGateRequired = true)
                    return@launch
                }
                val enabled = preferences.currentSettings().blockedTermsEnabled
                val blocked = blockedTerms.feedBlockedTerms(key.siteId, enabled, dispatchers.io)
                val paging = BrowseFeedPaging(emptyList(), 1, 1, null, false)
                paging.loadFirstVisible(
                    fetch = { page, cursor ->
                        val request = requests.build(plugin, key.siteId, key.filter, page, cursor, blocked, enabled)
                        withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    },
                    isVisible = { items ->
                        val tags = filtering.loadCachedTags(key.siteId, items)
                        countVisible(items, key.filter, blocked, enabled, tags) > 0
                    },
                )
                ensureActive()
                if (generation != requestGeneration) return@launch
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
                if (generation == requestGeneration) state.update { it.copy(isLoading = false, isRefreshing = false) }
                throw error
            } catch (error: Throwable) {
                if (generation != requestGeneration) return@launch
                val isAuth = error.isAuthError()
                state.update { current ->
                    if (isRefresh && current.loadedKey == key && !isAuth) {
                        current.copy(isLoading = false, isRefreshing = false, errorMessage = error.toBrowseErrorMessage())
                    } else {
                        ExploreLoadState(loadedKey = key, isLoading = false, authGateRequired = isAuth, errorMessage = error.toBrowseErrorMessage())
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
        val feedSource = plugin.feedSource ?: return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val paging = BrowseFeedPaging(snapshot.rawItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                val enabled = preferences.currentSettings().blockedTermsEnabled
                val blocked = blockedTerms.feedBlockedTerms(key.siteId, enabled, dispatchers.io)
                paging.append(
                    fetch = { page, cursor ->
                        val request = requests.build(plugin, key.siteId, key.filter, page, cursor, blocked, enabled)
                        withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    },
                    countVisible = { items, baseline ->
                        val tags = filtering.loadCachedTags(key.siteId, items)
                        val before = baseline?.let { countVisible(it, key.filter, blocked, enabled, tags) } ?: 0
                        before to countVisible(items, key.filter, blocked, enabled, tags)
                    },
                )
                ensureActive()
                if (generation == requestGeneration) publishAppend(key, paging, null)
            } catch (error: CancellationException) {
                if (generation == requestGeneration) state.update { it.copy(isLoadingMore = false) }
                throw error
            } catch (error: Throwable) {
                if (generation == requestGeneration) publishAppend(key, paging, error)
            }
        }
    }

    private fun publishAppend(key: ExploreLoadKey, paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            if (it.loadedKey != key) return@update it
            it.copy(
                isLoadingMore = false,
                rawItems = paging.items,
                currentPage = paging.page,
                nextPage = if (error == null) paging.nextPage else it.nextPage,
                nextCursor = paging.cursor,
                hasMore = paging.hasMore,
                paginationErrorMessage = error?.toBrowseErrorMessage(),
            )
        }
    }

    private fun countVisible(
        items: List<MediaItem>,
        filter: ExploreFilterState,
        blockedTerms: Collection<String>,
        blockedEnabled: Boolean,
        cachedTags: Map<String, List<TagRef>>,
    ): Int = filtering.countAllowed(items, blockedTerms, blockedEnabled, cachedTags) { item ->
        MediaDateParser.matchesDateRange(item.dateLabel, filter.advancedFilters.publishedFrom, filter.advancedFilters.publishedTo)
    }
}
