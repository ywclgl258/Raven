package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.hasActiveAccountSession
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountFolders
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

internal data class SiteFeedKey(
    val sort: FeedSort, val language: ComicLanguage, val authEpoch: Long, val sectionOverride: String? = null,
)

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
    val folderSelectionExpired: Boolean = false,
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
    private val selectedSection: MutableStateFlow<String?>,
    private val sessionStore: SiteSessionStore?,
    private val pageCache: SiteFeedCacheScope? = null,
) {
    val state = MutableStateFlow(SiteFeedNetworkState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    // Consume the share link's starting page after its first successful fetch.
    private var initialPageConsumed = false
    private val tabPages = mutableMapOf<SiteFeedKey, SiteFeedNetworkState>()
    private var cachedAs: SiteFeedPageCache.Key? = null

    fun loadIfNeeded(key: SiteFeedKey) {
        val current = state.value
        if (current.loadedKey == key && (!current.isLoading || loadJob?.isActive == true)) return
        if (requests.tabs && restoreTab(current, key)) return
        load(key, isRefresh = false)
    }

    private fun restoreTab(current: SiteFeedNetworkState, key: SiteFeedKey): Boolean {
        tabPages.keys.removeAll { it.authEpoch != key.authEpoch || it.language != key.language || it.sort != key.sort }
        val previous = current.loadedKey
        val sameScopeKey = previous != null && previous.copy(sectionOverride = key.sectionOverride) == key
        if (previous != null && siteFeedDecision(
                "SITE_FEED_TAB_SAVE",
                true,
                sameScopeKey,
                current.rawItems.isNotEmpty(),
                current.isRefreshing,
                current.errorMessage != null,
            )
        ) {
            tabPages[previous] = current.copy(isRefreshing = false, isLoadingMore = false)
        }
        val restored = tabPages.remove(key) ?: return false
        stop()
        cachedAs = null
        state.value = restored
        return true
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        state.update {
            if (requests.requiresAuth) SiteFeedNetworkState()
            else it.copy(isRefreshing = false, isLoadingMore = false)
        }
    }

    fun refresh() {
        val targetId = siteId ?: return
        scope.launch {
            val language = if (supportsLanguage) preferences.currentSettings().languageFor(targetId) else ComicLanguage.ALL
            val key = SiteFeedKey(selectedSort.value, language, sessionStore.browseEpoch(plugin), selectedSection.value)
            val previous = state.value
            if (requests.requiresAuth && previous.loadedKey == null) return@launch
            load(key, isRefresh = previous.loadedKey == key && previous.rawItems.isNotEmpty())
        }
    }

    private fun load(key: SiteFeedKey, isRefresh: Boolean) {
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        cachedAs = null
        loadJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val targetPlugin = plugin
            val targetId = siteId
            if (targetPlugin == null || targetId == null || (targetPlugin.feedSource == null && targetPlugin.searchSource == null)) {
                state.value = SiteFeedNetworkState(loadedKey = key, isLoading = false, errorMessage = "未找到对应站点或该站点不支持列表浏览")
                return@launch
            }
            var showingSnapshot = false
            try {
                val start = if (!isRefresh && !initialPageConsumed && key.sectionOverride == null) initialPage else 1
                val firstRequest = requests.build(key.sort, key.language, start, null, key.sectionOverride)
                val cacheKey = eligibleKey(targetId, key, firstRequest)
                if (!isCurrent(generation, key)) return@launch
                if (!isRefresh && restoreFromMemory(key, cacheKey, generation)) return@launch
                beginLoad(key, isRefresh)
                val snapshotStore = pageCache?.snapshotStore
                val pluginVersion = pageCache?.pluginVersion ?: 0L
                if (!checkAccess(generation, key, targetPlugin)) return@launch
                val canDiskSnapshot = snapshotStore != null && cacheKey != null
                if (canDiskSnapshot && !isRefresh) {
                    val diskPage = withContext(dispatchers.io) {
                        snapshotStore.read(
                            scope = FeedPageSnapshotStore.SCOPE_CHANNEL,
                            request = firstRequest,
                            plugin = targetPlugin,
                            pluginVersion = pluginVersion,
                            authEpoch = key.authEpoch,
                        )
                    }
                    ensureActive()
                    if (!isCurrent(generation, key)) return@launch
                    if (diskPage != null) {
                        showingSnapshot = true
                        state.value = SiteFeedNetworkState(
                            loadedKey = key,
                            isLoading = false,
                            isRefreshing = true,
                            rawItems = diskPage.items,
                            serverTitle = diskPage.serverTitle,
                            currentPage = diskPage.currentPage,
                            nextPage = diskPage.nextPage,
                            nextCursor = diskPage.nextCursor,
                            hasMore = diskPage.hasMore,
                        )
                    }
                }
                val paging = BrowseFeedPaging(emptyList(), start, start, null, false)
                paging.loadFirstVisible(
                    fetch = { page, cursor ->
                        fetch(targetPlugin, key, page, cursor)
                    },
                )
                ensureActive()
                if (!isCurrent(generation, key)) return@launch
                initialPageConsumed = true
                val loadedState = SiteFeedNetworkState(
                    isLoading = false,
                    loadedKey = key,
                    rawItems = paging.items,
                    serverTitle = paging.title,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                )
                state.value = loadedState
                storePage(generation, key, cacheKey, loadedState, paging)
            } catch (_: AccountFolders.SelectionExpired) {
                expireFolderSelection(generation, key)
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoading = false, isRefreshing = false) }
                throw error
            } catch (error: Throwable) {
                if (!isCurrent(generation, key)) return@launch
                val failure = error.feedFailure("SiteFeed", requests.section)
                state.update { current ->
                    if (siteFeedDecision(
                            "SITE_FEED_FAILED",
                            isRefresh,
                            showingSnapshot,
                            current.loadedKey == key,
                            current.rawItems.isNotEmpty(),
                            failure.authRequired,
                        )
                    ) {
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

    private fun beginLoad(key: SiteFeedKey, isRefresh: Boolean) {
        state.update { current ->
            if (siteFeedDecision("SITE_FEED_BEGIN_REFRESH", isRefresh, current.loadedKey == key, current.rawItems.isNotEmpty())) {
                current.copy(isRefreshing = true, isLoading = false, errorMessage = null, connectionIssue = false, isLoadingMore = false)
            } else {
                SiteFeedNetworkState(loadedKey = key)
            }
        }
    }

    private suspend fun storePage(
        generation: Long,
        key: SiteFeedKey,
        cacheKey: SiteFeedPageCache.Key?,
        loaded: SiteFeedNetworkState,
        paging: BrowseFeedPaging,
    ) {
        val target = siteId ?: return
        if (cacheKey == null || cacheKey != eligibleKey(target, key, cacheKey.firstPage)) return
        if (!isCurrent(generation, key)) return
        pageCache?.cache?.put(cacheKey, loaded)
        cachedAs = cacheKey
        val store = pageCache?.snapshotStore ?: return
        withContext(dispatchers.io) {
            store.write(
                scope = FeedPageSnapshotStore.SCOPE_CHANNEL,
                request = cacheKey.firstPage,
                plugin = plugin,
                pluginVersion = cacheKey.pluginVersion,
                authEpoch = key.authEpoch,
                page = store.snapshotOf(paging),
            )
        }
    }

    private fun restoreFromMemory(key: SiteFeedKey, cacheKey: SiteFeedPageCache.Key?, generation: Long): Boolean {
        if (cacheKey == null) return false
        val cached = pageCache?.cache?.get(cacheKey) ?: return false
        if (!isCurrent(generation, key)) return false
        initialPageConsumed = true
        cachedAs = cacheKey
        state.value = cached.copy(loadedKey = key)
        return true
    }

    private suspend fun checkAccess(generation: Long, key: SiteFeedKey, plugin: SitePlugin): Boolean {
        if (!requests.requiresAuth) return true
        val auth = sessionStore.feedAuth(plugin, dispatchers.io)
        if (!isCurrent(generation, key)) return false
        if (auth.isAuthenticated) return true
        state.value = SiteFeedNetworkState(
            loadedKey = key, isLoading = false, authGateRequired = true,
            errorMessage = EXPIRED_SESSION_MESSAGE.takeIf { auth.sessionExpired },
        )
        return false
    }

    fun loadNextPage() {
        val snap = state.value
        val candidateKey = snap.loadedKey?.takeIf(::matchesSession)
        if (!siteFeedDecision(
                "SITE_FEED_CAN_PAGINATE",
                loadJob?.isActive == true,
                paginateJob?.isActive == true,
                candidateKey != null,
                snap.isLoading,
                snap.isRefreshing,
                snap.isLoadingMore,
                snap.authGateRequired,
                snap.hasMore,
            )
        ) {
            return
        }
        val key = candidateKey ?: return
        val targetPlugin = plugin ?: return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (!isCurrent(generation, key)) return@launch
            val paging = BrowseFeedPaging(snap.rawItems, snap.currentPage, snap.nextPage, snap.nextCursor, snap.hasMore)
            try {
                paging.append(
                    fetch = { page, cursor -> fetch(targetPlugin, key, page, cursor) },
                )
                ensureActive()
                if (isCurrent(generation, key)) publishAppend(paging, null)
            } catch (_: AccountFolders.SelectionExpired) {
                expireFolderSelection(generation, key)
            } catch (error: CancellationException) {
                if (isCurrent(generation, key)) state.update { it.copy(isLoadingMore = false) }
                throw error
            } catch (error: Throwable) {
                if (!isCurrent(generation, key)) return@launch
                if (requests.requiresAuth && error.isAuthError()) {
                    state.value = SiteFeedNetworkState(
                        loadedKey = key, isLoading = false, authGateRequired = true,
                        errorMessage = EXPIRED_SESSION_MESSAGE,
                    )
                } else {
                    publishAppend(paging, error)
                }
            }
        }
    }

    private fun expireFolderSelection(generation: Long, key: SiteFeedKey) {
        if (!isCurrent(generation, key)) return
        state.value = SiteFeedNetworkState(loadedKey = key, isLoading = false, folderSelectionExpired = true)
    }

    private fun siteFeedDecision(action: String, vararg flags: Boolean): Boolean =
        checkNotNull(
            RustParsers.request(877, {
                text(action)
                flags.forEach { flag(it) }
            }) { flag() },
        ) { "Rust site feed policy (op 877) unavailable: $action" }

    private fun isCurrent(generation: Long, key: SiteFeedKey) = generation == requestGeneration && matchesSession(key)

    private fun matchesSession(key: SiteFeedKey): Boolean = key.authEpoch == sessionStore.browseEpoch(plugin)

    private fun publishAppend(paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            it.copy(
                isLoadingMore = false,
                rawItems = paging.items,
                serverTitle = paging.title ?: it.serverTitle,
                currentPage = paging.page,
                nextPage = paging.nextPage,
                nextCursor = paging.cursor,
                hasMore = paging.hasMore,
                paginationErrorMessage = error?.toBrowseErrorMessage(),
            )
        }
        if (error == null) cachedAs?.let { pageCache?.cache?.put(it, state.value) }
    }

    /** Only anonymous, visible, non-incognito lists may be kept in the shared memory cache. */
    private suspend fun eligibleKey(target: SiteId, key: SiteFeedKey, firstRequest: FeedRequest): SiteFeedPageCache.Key? {
        val scope = pageCache ?: return null
        if (requests.requiresAuth || requests.section?.accountList != null || !firstRequest.query.isNullOrBlank()) return null
        val settings = preferences.currentSettings()
        if (settings.isIncognitoForSite(target) || !isSitePubliclyVisible(target, settings.hiddenSiteIds)) {
            scope.cache?.clearSite(target)
            withContext(dispatchers.io) { scope.snapshotStore?.clearSite(target.value) }
            return null
        }
        if (hasActiveAccountSession(plugin, sessionStore, dispatchers.io)) return null
        return SiteFeedPageCache.Key(firstRequest, key.authEpoch, scope.pluginVersion)
    }

    private fun isSitePubliclyVisible(target: SiteId, hiddenSiteIds: Set<SiteId>): Boolean {
        val library = pageCache?.privateLibrary
        if (library != null && library.snapshot(includeUnlocked = false)?.allowsSite(target) != true) return false
        return target !in hiddenSiteIds
    }

    private suspend fun fetch(
        plugin: SitePlugin,
        key: SiteFeedKey,
        page: Int,
        cursor: String?,
    ) = requests.build(key.sort, key.language, page, cursor, key.sectionOverride).let { request ->
        withContext(dispatchers.io) { executeFeedOrSearch(plugin, request) }
    }

    private suspend fun executeFeedOrSearch(targetPlugin: SitePlugin, request: FeedRequest) =
        if (requests.folder) {
            targetPlugin.accountFolders?.load(request)
                ?: throw SiteException.Unsupported("当前站点不支持此分组", targetPlugin.id)
        } else if (requests.section?.accountList == null && !request.query.isNullOrBlank() && targetPlugin.searchSource != null) {
            requireNotNull(targetPlugin.searchSource).search(request)
        } else if (targetPlugin.feedSource != null) {
            requireNotNull(targetPlugin.feedSource).loadFeed(request)
        } else {
            requireNotNull(targetPlugin.searchSource).search(request)
        }
}
