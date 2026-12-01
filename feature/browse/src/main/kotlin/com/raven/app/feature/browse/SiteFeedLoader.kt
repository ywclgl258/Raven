package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SiteFeedNetworkState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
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
    private val blockedTerms: BlockedTermsRepository,
    private val filtering: BrowseFeedFiltering,
    private val supportsLanguage: Boolean,
    private val initialPage: Int,
    private val selectedSort: MutableStateFlow<FeedSort>,
) {
    val state = MutableStateFlow(SiteFeedNetworkState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    // Consume the share link's starting page after its first successful fetch.
    private var initialPageConsumed = false

    fun refresh() {
        val targetId = siteId ?: return
        scope.launch {
            val language = if (supportsLanguage) preferences.currentSettings().languageFor(targetId) else ComicLanguage.ALL
            load(selectedSort.value, language, isRefresh = state.value.rawItems.isNotEmpty())
        }
    }

    fun load(sort: FeedSort, language: ComicLanguage, isRefresh: Boolean) {
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            val targetPlugin = plugin
            val targetId = siteId
            if (targetPlugin == null || targetId == null || (targetPlugin.feedSource == null && targetPlugin.searchSource == null)) {
                state.value = SiteFeedNetworkState(isLoading = false, errorMessage = "未找到对应站点或该站点不支持列表浏览")
                return@launch
            }
            state.update { current ->
                if (isRefresh && current.rawItems.isNotEmpty()) {
                    current.copy(isRefreshing = true, isLoading = false, errorMessage = null, isLoadingMore = false)
                } else {
                    SiteFeedNetworkState()
                }
            }
            try {
                if (targetPlugin.authProvider.requiresAuthGate &&
                    !withContext(dispatchers.io) { targetPlugin.authProvider.currentAuthState() }.isAuthenticated
                ) {
                    state.value = SiteFeedNetworkState(isLoading = false, authGateRequired = true)
                    return@launch
                }
                val enabled = preferences.currentSettings().blockedTermsEnabled
                val blocked = blockedTerms.feedBlockedTerms(targetId, enabled, dispatchers.io)
                val start = if (!isRefresh && !initialPageConsumed) initialPage else 1
                val paging = BrowseFeedPaging(emptyList(), start, start, null, false)
                paging.loadFirstVisible(
                    fetch = { page, cursor ->
                        fetch(targetPlugin, sort, language, page, cursor, blocked, enabled).also {
                            initialPageConsumed = true
                        }
                    },
                    isVisible = { items ->
                        val tags = filtering.loadCachedTags(targetId, items)
                        filtering.countAllowed(items, blocked, enabled, tags) > 0
                    },
                )
                state.value = SiteFeedNetworkState(
                    isLoading = false,
                    rawItems = paging.items,
                    serverTitle = paging.title,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val isAuth = error.isAuthError()
                state.update { current ->
                    if (isRefresh && current.rawItems.isNotEmpty() && !isAuth) {
                        current.copy(isLoading = false, isRefreshing = false, errorMessage = error.toBrowseErrorMessage())
                    } else {
                        SiteFeedNetworkState(isLoading = false, authGateRequired = isAuth, errorMessage = error.toBrowseErrorMessage())
                    }
                }
            }
        }
    }

    fun loadNextPage() {
        val snap = state.value
        if (snap.isLoading || snap.isLoadingMore || snap.authGateRequired || !snap.hasMore) return
        val targetId = siteId ?: return
        val targetPlugin = plugin ?: return
        paginateJob?.cancel()
        paginateJob = scope.launch {
            state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            val settings = preferences.currentSettings()
            val enabled = settings.blockedTermsEnabled
            val language = if (supportsLanguage) settings.languageFor(targetId) else ComicLanguage.ALL
            val blocked = blockedTerms.feedBlockedTerms(targetId, enabled, dispatchers.io)
            val paging = BrowseFeedPaging(snap.rawItems, snap.currentPage, snap.nextPage, snap.nextCursor, snap.hasMore)
            try {
                paging.append(
                    fetch = { page, cursor -> fetch(targetPlugin, selectedSort.value, language, page, cursor, blocked, enabled) },
                    countVisible = { items, baseline ->
                        val tags = filtering.loadCachedTags(targetId, items)
                        val before = baseline?.let { filtering.countAllowed(it, blocked, enabled, tags) } ?: 0
                        before to filtering.countAllowed(items, blocked, enabled, tags)
                    },
                )
                publishAppend(paging, null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                publishAppend(paging, error)
            }
        }
    }

    private fun publishAppend(paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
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

    private suspend fun fetch(
        plugin: SitePlugin,
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
        blocked: List<String>,
        enabled: Boolean,
    ) = requests.build(sort, language, page, cursor, blocked, enabled).let { request ->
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
