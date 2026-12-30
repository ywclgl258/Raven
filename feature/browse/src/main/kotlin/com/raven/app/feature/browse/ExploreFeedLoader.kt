package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.hasActiveAccountSession
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val accountEpoch: Long? = null,
    val isPrivate: Boolean = false,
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
    private val snapshotStore: FeedPageSnapshotStore? = null,
    private val preferences: PreferencesRepository? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val routeEpoch: StateFlow<Long>? = null,
) {
    private data class RetainedExploreState(
        val state: ExploreLoadState,
        val savedAtMs: Long,
    )

    val state = MutableStateFlow(ExploreLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    private var unverifiedSnapshotKey: ExploreLoadKey? = null

    private val retainedStates = object : LinkedHashMap<ExploreLoadKey, RetainedExploreState>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ExploreLoadKey, RetainedExploreState>?): Boolean =
            size > MAX_RETAINED_STATES
    }

    fun loadIfNeeded(key: ExploreLoadKey) {
        pruneStaleSiteEntries(key)
        if (!key.isBrowsing) {
            retainCurrentIfEligible(state.value)
            stop()
            state.value = ExploreLoadState()
            return
        }
        val current = state.value
        if (current.loadedKey == key) {
            if (current.isLoading && loadJob?.isActive != true) load(key, isRefresh = false)
            return
        }
        retainCurrentIfEligible(current)
        val restored = restoreRetained(key)
        if (restored != null) {
            stop()
            unverifiedSnapshotKey = null
            state.value = restored
            return
        }
        load(key, isRefresh = false)
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        state.update {
            if (it.loadedKey?.requiresAuth == true) ExploreLoadState()
            else it.copy(isRefreshing = false, isLoadingMore = false)
        }
    }

    fun refresh() {
        val current = state.value
        val key = current.loadedKey ?: return
        if (sites.visible().none { it.id == key.siteId } || !matchesSession(key)) return
        retainedStates.remove(key)
        load(key, isRefresh = current.rawItems.isNotEmpty())
    }

    fun load(key: ExploreLoadKey, isRefresh: Boolean) {
        val request = PageEpochs(++requestGeneration, key.authEpoch, routeEpoch?.value ?: 0L)
        loadJob?.cancel()
        paginateJob?.cancel()
        unverifiedSnapshotKey = null
        loadJob = scope.launch {
            if (request.intent != requestGeneration || !matchesSession(key)) return@launch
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
            var showingSnapshot = false
            val firstRequest = requests.build(plugin, key.siteId, key.filter, 1, null, key.kind)
            try {
                if (!checkAccess(request, key, plugin)) return@launch
                val eligible = snapshotStore != null && canSnapshot(key, plugin)
                if (eligible && !isRefresh) {
                    val diskPage = withContext(dispatchers.io) {
                        snapshotStore.read(
                            scope = FeedPageSnapshotStore.SCOPE_EXPLORE,
                            request = firstRequest,
                            plugin = plugin,
                            pluginVersion = key.pluginVersion,
                            authEpoch = key.authEpoch,
                        )
                    }
                    ensureActive()
                    if (request != epochs(key)) return@launch
                    if (diskPage != null) {
                        unverifiedSnapshotKey = key
                        showingSnapshot = true
                        state.value = ExploreLoadState(
                            loadedKey = key,
                            isLoading = false,
                            isRefreshing = true,
                            rawItems = diskPage.items,
                            currentPage = diskPage.currentPage,
                            nextPage = diskPage.nextPage,
                            nextCursor = diskPage.nextCursor,
                            hasMore = diskPage.hasMore,
                            pageTitle = diskPage.serverTitle,
                        )
                    }
                }
                if (request != epochs(key)) return@launch
                val paging = BrowseFeedPaging(emptyList(), 1, 1, null, false)
                paging.loadFirstVisible(
                    epochs = request, current = { epochs(key) },
                    fetch = { page, cursor ->
                        val pageRequest = requests.build(plugin, key.siteId, key.filter, page, cursor, key.kind)
                        withContext(dispatchers.io) { feedSource.loadFeed(pageRequest) }
                    },
                    isVisible = { items ->
                        val filters = key.filter.advancedFilters
                        !filters.hasDateFilter || items.any { filters.matchesPublishedDate(it) }
                    },
                )
                ensureActive()
                if (request != epochs(key)) return@launch
                val loaded = ExploreLoadState(
                    loadedKey = key,
                    isLoading = false,
                    rawItems = paging.items,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                    pageTitle = paging.title,
                )
                unverifiedSnapshotKey = null
                showingSnapshot = false
                state.value = loaded
                retainCurrentIfEligible(loaded)
                if (eligible && canSnapshot(key, plugin) && request == epochs(key)) {
                    withContext(dispatchers.io) {
                        if (request != epochs(key)) return@withContext
                        snapshotStore.write(
                            scope = FeedPageSnapshotStore.SCOPE_EXPLORE,
                            request = firstRequest,
                            plugin = plugin,
                            pluginVersion = key.pluginVersion,
                            authEpoch = key.authEpoch,
                            page = snapshotStore.snapshotOf(paging),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (request != epochs(key)) return@launch
                val failure = error.feedFailure("ExploreFeed", requests.requestedSection(plugin, key.filter, key.kind))
                state.update { current ->
                    val keepCurrent = checkNotNull(RustParsers.request(877, {
                        text("EXPLORE_FAILED")
                        flag(isRefresh)
                        flag(showingSnapshot)
                        flag(current.loadedKey == key)
                        flag(current.rawItems.isNotEmpty())
                        flag(failure.authRequired)
                    }) { flag() }) { "Rust explore failure policy (op 877) unavailable" }
                    if (keepCurrent) {
                        current.copy(isLoading = false, isRefreshing = false, errorMessage = failure.message, connectionIssue = failure.connectionIssue)
                    } else {
                        ExploreLoadState(
                            loadedKey = key, isLoading = false, authGateRequired = failure.authRequired,
                            errorMessage = failure.message, connectionIssue = failure.connectionIssue,
                        )
                    }
                }
            } finally {
                if (request.intent == requestGeneration) state.update { it.copy(isLoading = false, isRefreshing = false) }
            }
        }
    }

    private suspend fun canSnapshot(key: ExploreLoadKey, plugin: SitePlugin): Boolean {
        if (key.isPrivate) {
            withContext(dispatchers.io) { snapshotStore?.clearSite(key.siteId.value) }
            return false
        }
        return !key.requiresAuth && key.accountEpoch == null && isSitePubliclyVisible(key.siteId) &&
            !hasActiveAccountSession(plugin, sessionStore, dispatchers.io)
    }

    private suspend fun checkAccess(request: PageEpochs, key: ExploreLoadKey, plugin: SitePlugin): Boolean {
        if (!key.requiresAuth) return true
        val auth = sessionStore.feedAuth(plugin, dispatchers.io)
        if (request != epochs(key)) return false
        if (auth.isAuthenticated) return true
        state.value = ExploreLoadState(
            loadedKey = key, isLoading = false, authGateRequired = true,
            errorMessage = EXPIRED_SESSION_MESSAGE.takeIf { auth.sessionExpired },
        )
        return false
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
        val request = PageEpochs(requestGeneration, key.authEpoch, routeEpoch?.value ?: 0L)
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (request.intent != requestGeneration) return@launch
            val paging = BrowseFeedPaging(snapshot.rawItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                if (request != epochs(key)) return@launch
                paging.append(
                    epochs = request, current = { epochs(key) },
                    fetch = { page, cursor ->
                        val pageRequest = requests.build(plugin, key.siteId, key.filter, page, cursor, key.kind)
                        withContext(dispatchers.io) { feedSource.loadFeed(pageRequest) }
                    },
                    countVisible = { items -> countVisible(items, key.filter.advancedFilters) },
                )
                ensureActive()
                if (request == epochs(key)) publishAppend(key, paging, null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (request == epochs(key)) publishAppend(key, paging, error)
            } finally {
                if (request.intent == requestGeneration) state.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    private fun epochs(key: ExploreLoadKey) =
        PageEpochs(requestGeneration, sessionStore.browseEpoch(registry.get(key.siteId)), routeEpoch?.value ?: 0L)

    private fun matchesSession(key: ExploreLoadKey) = key.authEpoch == sessionStore.browseEpoch(registry.get(key.siteId))

    private fun publishAppend(key: ExploreLoadKey, paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            if (it.loadedKey != key) return@update it
            if (key.requiresAuth && error?.isAuthError() == true) {
                return@update ExploreLoadState(
                    loadedKey = key, isLoading = false, authGateRequired = true,
                    errorMessage = EXPIRED_SESSION_MESSAGE,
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
        if (error == null) retainCurrentIfEligible(state.value)
    }

    private fun pruneStaleSiteEntries(key: ExploreLoadKey) {
        val iterator = retainedStates.entries.iterator()
        val now = clockMs()
        while (iterator.hasNext()) {
            val (cachedKey, retained) = iterator.next()
            val expired = now - retained.savedAtMs > RETAIN_TTL_MS
            val sameSiteSessionMismatch = cachedKey.siteId == key.siteId &&
                (key.isPrivate || cachedKey.authEpoch != key.authEpoch || cachedKey.pluginVersion != key.pluginVersion)
            if (expired || sameSiteSessionMismatch) iterator.remove()
        }
    }

    private fun retainCurrentIfEligible(candidate: ExploreLoadState) {
        val key = candidate.loadedKey ?: return
        val canRetain = checkNotNull(RustParsers.request(877, {
            text("EXPLORE_RETAIN")
            flag(key.isPrivate)
            flag(key.requiresAuth)
            flag(key.accountEpoch != null)
            flag(key.isBrowsing)
            flag(key == unverifiedSnapshotKey)
            flag(candidate.isLoading)
            flag(candidate.authGateRequired)
            flag(candidate.errorMessage != null)
            flag(candidate.rawItems.isNotEmpty())
        }) { flag() }) { "Rust explore retention policy (op 877) unavailable" }
        if (!canRetain) return
        retainedStates[key] = RetainedExploreState(
            state = candidate.copy(isRefreshing = false, isLoadingMore = false, paginationErrorMessage = null),
            savedAtMs = clockMs(),
        )
    }

    private fun restoreRetained(key: ExploreLoadKey): ExploreLoadState? {
        if (key.isPrivate || key.requiresAuth || key.accountEpoch != null) return null
        val retained = retainedStates[key] ?: return null
        if (clockMs() - retained.savedAtMs > RETAIN_TTL_MS) {
            retainedStates.remove(key)
            return null
        }
        return retained.state
    }

    private fun countVisible(items: List<MediaItem>, filters: AdvancedSearchFilters): Int =
        if (filters.hasDateFilter) items.count { filters.matchesPublishedDate(it) } else items.size

    private suspend fun isSitePubliclyVisible(siteId: SiteId): Boolean {
        if (privateLibrary != null && privateLibrary.snapshot(includeUnlocked = false)?.allowsSite(siteId) != true) return false
        val settings = preferences?.currentSettings() ?: return false
        return !settings.isIncognitoForSite(siteId) && siteId !in settings.hiddenSiteIds
    }

    private companion object {
        const val MAX_RETAINED_STATES: Int = 8
        const val RETAIN_TTL_MS: Long = 10L * 60L * 1_000L
    }
}

internal fun AdvancedSearchFilters.matchesPublishedDate(item: MediaItem): Boolean =
    MediaDateParser.matchesDateRange(item.dateLabel, publishedFrom, publishedTo)
