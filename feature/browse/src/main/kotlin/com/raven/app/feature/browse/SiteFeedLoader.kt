package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SiteFeedKey(val sort: FeedSort, val language: ComicLanguage, val authEpoch: Long)

internal data class SiteFeedNetworkState(
    val loadedKey: SiteFeedKey? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val connectionIssue: Boolean = false,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val serverTitle: String? = null,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
)

internal class SiteFeedLoader(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId?,
    private val plugin: SitePlugin?,
    private val requests: SiteFeedRequests,
    private val preferences: PreferencesRepository,
    private val supportsLanguage: Boolean,
    private val initialPage: Int,
    private val selectedSort: MutableStateFlow<FeedSort>,
    private val sessionStore: SiteSessionStore?,
) {
    val state = MutableStateFlow(SiteFeedNetworkState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    private var pendingPrivatePage: SiteFeedNetworkState? = null
    // Consume the share link's starting page after its first successful fetch.
    private var initialPageConsumed = false

    fun loadIfNeeded(key: SiteFeedKey) {
        val current = state.value
        if (current.loadedKey != key || (current.isLoading && loadJob?.isActive != true)) load(key, isRefresh = false)
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        val idle = state.value.copy(isRefreshing = false, isLoadingMore = false)
        if (requests.requiresAuth) {
            // Cookie expiry can leave the epoch unchanged. Keep the page out of the flow until reauthenticated.
            pendingPrivatePage = idle.takeIf {
                sessionStore != null && it.rawItems.isNotEmpty() && it.loadedKey?.let(::matchesSession) == true
            }
            state.value = SiteFeedNetworkState()
        } else {
            state.value = idle
        }
    }

    fun refresh() {
        val targetId = siteId ?: return
        scope.launch {
            val language = if (supportsLanguage) preferences.currentSettings().languageFor(targetId) else ComicLanguage.ALL
            val key = SiteFeedKey(selectedSort.value, language, sessionStore.browseEpoch(plugin))
            val previous = state.value
            if (requests.requiresAuth && previous.loadedKey == null) return@launch
            load(key, isRefresh = previous.loadedKey == key && previous.rawItems.isNotEmpty())
        }
    }

    private fun load(key: SiteFeedKey, isRefresh: Boolean) {
        val (sort, language) = key
        val resume = pendingPrivatePage?.takeIf { it.loadedKey == key && !isRefresh }
        pendingPrivatePage = null
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val targetPlugin = plugin
            val targetId = siteId
            if (targetPlugin == null || targetId == null || (targetPlugin.feedSource == null && targetPlugin.searchSource == null)) {
                state.value = SiteFeedNetworkState(loadedKey = key, isLoading = false, errorMessage = "未找到对应站点或该站点不支持列表浏览")
                return@launch
            }
            state.update { current ->
                if (isRefresh && current.loadedKey == key && current.rawItems.isNotEmpty()) {
                    current.copy(isRefreshing = true, isLoading = false, errorMessage = null, connectionIssue = false, isLoadingMore = false)
                } else {
                    SiteFeedNetworkState(loadedKey = key)
                }
            }
            try {
                if (requests.requiresAuth) {
                    val signedIn = sessionStore != null && withContext(dispatchers.io) {
                        targetPlugin.authProvider.currentAuthState().isAuthenticated
                    }
                    ensureActive()
                    if (!isCurrent(generation, key)) return@launch
                    if (!signedIn) {
                        state.value = SiteFeedNetworkState(loadedKey = key, isLoading = false, authGateRequired = true)
                        return@launch
                    }
                    if (resume != null) {
                        state.value = resume
                        return@launch
                    }
                }
                val start = if (!isRefresh && !initialPageConsumed) initialPage else 1
                val paging = BrowseFeedPaging(emptyList(), start, start, null, false)
                paging.loadFirstVisible(
                    fetch = { page, cursor ->
                        fetch(targetPlugin, sort, language, page, cursor)
                    },
                )
                ensureActive()
                if (!isCurrent(generation, key)) return@launch
                initialPageConsumed = true
                state.value = SiteFeedNetworkState(
                    isLoading = false,
                    loadedKey = key,
                    rawItems = paging.items,
                    serverTitle = paging.title,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                )
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoading = false, isRefreshing = false) }
                throw error
            } catch (error: Throwable) {
                if (!isCurrent(generation, key)) return@launch
                val failure = error.recordBrowseFailure("SiteFeed", deviceConnected = null)
                state.update { current ->
                    if (isRefresh && current.rawItems.isNotEmpty() && !failure.authRequired) {
                        current.copy(isLoading = false, isRefreshing = false, errorMessage = failure.message, connectionIssue = failure.connectionIssue)
                    } else {
                        SiteFeedNetworkState(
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
        val snap = state.value
        val key = snap.loadedKey?.takeIf(::matchesSession) ?: return
        val (sort, language) = key
        if (snap.isLoading || snap.isRefreshing || snap.isLoadingMore || snap.authGateRequired || !snap.hasMore) return
        val targetPlugin = plugin ?: return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val paging = BrowseFeedPaging(snap.rawItems, snap.currentPage, snap.nextPage, snap.nextCursor, snap.hasMore)
            try {
                paging.append(
                    fetch = { page, cursor -> fetch(targetPlugin, sort, language, page, cursor) },
                )
                ensureActive()
                if (isCurrent(generation, key)) publishAppend(paging, null)
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoadingMore = false) }
                throw error
            } catch (error: Throwable) {
                if (!isCurrent(generation, key)) return@launch
                if (requests.requiresAuth && error.isAuthError()) {
                    state.value = SiteFeedNetworkState(
                        loadedKey = key, isLoading = false, authGateRequired = true,
                        errorMessage = "登录状态已失效，请重新登录",
                    )
                } else {
                    publishAppend(paging, error)
                }
            }
        }
    }

    private fun isCurrent(generation: Long, key: SiteFeedKey) = generation == requestGeneration && matchesSession(key)

    private fun matchesSession(key: SiteFeedKey): Boolean = key.authEpoch == sessionStore.browseEpoch(plugin)

    private fun publishAppend(paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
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

    private suspend fun fetch(
        plugin: SitePlugin,
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
    ) = requests.build(sort, language, page, cursor).let { request ->
        withContext(dispatchers.io) { executeFeedOrSearch(plugin, request) }
    }

    private suspend fun executeFeedOrSearch(targetPlugin: SitePlugin, request: FeedRequest) =
        if (!request.query.isNullOrBlank() && targetPlugin.searchSource != null) {
            requireNotNull(targetPlugin.searchSource).search(request)
        } else if (targetPlugin.feedSource != null) {
            requireNotNull(targetPlugin.feedSource).loadFeed(request)
        } else {
            requireNotNull(targetPlugin.searchSource).search(request)
        }
}
