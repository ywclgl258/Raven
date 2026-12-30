package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.hasActiveAccountSession
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.featuredSections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeedKey(
    val siteId: SiteId,
    val language: ComicLanguage,
    val authEpoch: Long,
    val pluginVersion: Long,
    val incognito: Boolean,
    val kind: MediaKind? = null,
) {
    val session get() = copy(kind = null)
}

internal fun SitePlugin?.homeKinds(): List<MediaKind> =
    this?.selectableKinds(feedSource?.supportedHomeKinds.orEmpty())?.takeIf { descriptor.primaryKind in it }.orEmpty()

internal data class HomeFeedLoadState(
    val loadedKey: HomeFeedKey? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val featuredSections: List<SiteSectionSpec> = emptyList(),
    val channelAccess: ChannelAccess = ChannelAccess(),
    val errorMessage: String? = null,
    val connectionIssue: Boolean = false,
    val paginationErrorMessage: String? = null,
    val rawSections: List<FeedSection> = emptyList(),
    val rawPrimaryItems: List<MediaItem> = emptyList(),
    val paginationBaseRequest: FeedRequest? = null,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val fromCache: Boolean = false,
    val awaitingPrimaryPage: Boolean = false,
)

private val HomeFeed.isSectionPreview: Boolean
    get() = primaryFeedPage == null && primaryFeedRequest != null &&
        sections.singleOrNull()?.seeAllRequest == primaryFeedRequest

private fun HomeFeedLoadState.withRankedChannels(plugin: SitePlugin, sections: List<FeedSection>): List<SiteSectionSpec> {
    val kind = loadedKey?.kind ?: return featuredSections
    val ranked = sections.filter { it.isRanked }.mapNotNull { it.seeAllRequest?.section }
    return (featuredSections + plugin.descriptor.sections.filter {
        it.id in ranked && it.mediaKind == kind && !it.requiresAuth
    }).distinctBy { it.id }
}

internal fun SiteRegistry.homeLanguage(siteId: SiteId, settings: AppSettings): ComicLanguage =
    if (get(siteId)?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true) settings.languageFor(siteId)
    else ComicLanguage.ALL

internal class HomeFeedLoader(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val preferences: PreferencesRepository,
    private val sessionStore: SiteSessionStore?,
    private val networkConnected: StateFlow<Boolean>?,
    private val snapshotStore: HomeFeedSnapshotStore? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val routeEpoch: StateFlow<Long>? = null,
) {
    private data class RetainedHomeState(
        val state: HomeFeedLoadState,
        val savedAtMs: Long,
    )

    val state = MutableStateFlow(HomeFeedLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    private var unverifiedSnapshotKey: HomeFeedKey? = null

    private val retainedStates = object : LinkedHashMap<HomeFeedKey, RetainedHomeState>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HomeFeedKey, RetainedHomeState>?): Boolean =
            size > MAX_RETAINED_STATES
    }

    fun invalidateSession(key: HomeFeedKey): Boolean {
        pruneStaleSiteEntries(key)
        val current = state.value
        val previous = current.loadedKey ?: return false
        if (previous.session == key.session) return false
        if (previous.siteId != key.siteId) {
            retainCurrentIfEligible(current)
        }
        stop()
        unverifiedSnapshotKey = null
        state.value = HomeFeedLoadState()
        return true
    }

    fun loadIfNeeded(key: HomeFeedKey) {
        pruneStaleSiteEntries(key)
        val current = state.value
        val previous = current.loadedKey
        if (previous == key) {
            if ((current.isLoading || current.awaitingPrimaryPage) && loadJob?.isActive != true) {
                load(key, isRefresh = current.awaitingPrimaryPage)
            }
            return
        }
        stop()
        retainCurrentIfEligible(current)
        val restored = restoreRetained(key)
        if (restored != null) {
            unverifiedSnapshotKey = null
            state.value = restored
            if (restored.awaitingPrimaryPage) load(key, isRefresh = true)
        } else {
            load(key, isRefresh = false)
        }
    }

    fun stop() {
        requestGeneration++
        loadJob?.cancel()
        paginateJob?.cancel()
        state.update { it.copy(isRefreshing = false, isLoadingMore = false) }
    }

    fun refresh() {
        val before = state.value.loadedKey
        scope.launch {
            val settings = preferences.currentSettings()
            if (before != state.value.loadedKey) return@launch
            val siteId = sites.resolve(settings.activeSiteId)
            val key = HomeFeedKey(
                siteId, registry.homeLanguage(siteId, settings), sessionStore.browseEpoch(registry.get(siteId)), registry.version(siteId),
                settings.isIncognitoForSite(siteId), before?.kind,
            )
            if (before != null && key != before) return@launch
            retainedStates.remove(key)
            val current = state.value
            val hasContent = current.rawPrimaryItems.isNotEmpty() || current.rawSections.any { it.items.isNotEmpty() }
            load(key, current.loadedKey == key && hasContent)
        }
    }

    private fun load(key: HomeFeedKey, isRefresh: Boolean) {
        val (siteId, language) = key
        val request = PageEpochs(++requestGeneration, key.authEpoch, routeEpoch?.value ?: 0L)
        loadJob?.cancel()
        paginateJob?.cancel()
        unverifiedSnapshotKey = null
        loadJob = scope.launch {
            if (request.intent != requestGeneration) return@launch
            val plugin = registry.get(siteId)
            val initial = beginLoad(key, plugin, isRefresh)
            var access = initial.channelAccess
            var showingSnapshot = false
            try {
                access = channelAccess(plugin, initial)
                if (request != epochs(plugin)) return@launch
                if (access.requiresAuthGate && !access.isAuthenticated) {
                    state.value = initial.copy(
                        isLoading = false,
                        authGateRequired = true,
                        errorMessage = EXPIRED_SESSION_MESSAGE.takeIf { sessionStore?.sessionExpired(siteId) == true },
                    )
                    return@launch
                }
                state.update { it.copy(channelAccess = access) }
                val feedSource = plugin?.feedSource
                if (feedSource == null) {
                    state.update { it.copy(isLoading = false, isRefreshing = false, errorMessage = "当前站点不支持首页浏览") }
                    return@launch
                }

                if (key.incognito && snapshotStore != null) {
                    withContext(dispatchers.io) { snapshotStore.clearSite(siteId.value) }
                }
                val hasAccountSession = hasActiveAccountSession(plugin, sessionStore, dispatchers.io)
                if (!isRefresh && snapshotStore != null && !key.incognito) {
                    val snapshot = withContext(dispatchers.io) {
                        snapshotStore.read(key, plugin, isSitePubliclyVisible(siteId), hasAccountSession)
                    }
                    ensureActive()
                    if (request != epochs(plugin)) return@launch
                    if (snapshot != null) {
                        unverifiedSnapshotKey = key
                        showingSnapshot = true
                        state.value = projectHomeFeed(initial, plugin, access, key, snapshot, previousStage = null)
                            .copy(isRefreshing = true, fromCache = true)
                    }
                }

                if (request != epochs(plugin)) return@launch
                var stageIndex = 0
                var latestHome: HomeFeed? = null
                feedSource.homeUpdates(language, key.kind)
                    .flowOn(dispatchers.io)
                    .collect { home ->
                        ensureActive()
                        if (request != epochs(plugin)) return@collect
                        latestHome = home
                        val previousStage = if (stageIndex > 0) state.value.takeIf { it.loadedKey == key } else null
                        val preview = home.isSectionPreview
                        if (preview && (showingSnapshot || isRefresh)) return@collect
                        val projected = projectHomeFeed(initial, plugin, access, key, home, previousStage)
                        unverifiedSnapshotKey = null
                        showingSnapshot = false
                        state.value = if (preview) projected.copy(awaitingPrimaryPage = true) else projected
                        stageIndex++
                    }

                ensureActive()
                if (request != epochs(plugin)) return@launch
                val finalHome = latestHome
                if (finalHome?.isSectionPreview == true) {
                    // A section-only source may complete without a separate paginated stage.
                    unverifiedSnapshotKey = null
                    state.value = projectHomeFeed(initial, plugin, access, key, finalHome, previousStage = null)
                }
                retainCurrentIfEligible(state.value)
                saveSnapshot(key, plugin, finalHome, hasAccountSession, request)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (request != epochs(plugin)) return@launch
                val failure = error.recordBrowseFailure("Home feed load failed", networkConnected?.value)
                state.update { current ->
                    val keepCurrent = checkNotNull(RustParsers.request(877, {
                        text("LOAD_FAILED")
                        flag(isRefresh)
                        flag(showingSnapshot)
                        flag(current.loadedKey == key)
                        flag(failure.authRequired)
                    }) { flag() }) { "Rust home load failure policy (op 877) unavailable" }
                    val failed = if (keepCurrent) current else initial.copy(channelAccess = access)
                    failed.copy(
                        isLoading = false,
                        isRefreshing = false,
                        channelAccess = if (failure.authRequired) access.copy(isAuthenticated = false) else failed.channelAccess,
                        authGateRequired = failure.authRequired,
                        errorMessage = failure.message,
                        connectionIssue = failure.connectionIssue,
                    )
                }
            } finally {
                if (request.intent == requestGeneration) state.update { it.copy(isLoading = false, isRefreshing = false) }
            }
        }
    }

    private suspend fun saveSnapshot(
        key: HomeFeedKey, plugin: SitePlugin, home: HomeFeed?, hadAccountSession: Boolean, request: PageEpochs,
    ) {
        if (snapshotStore == null || home == null || key.incognito) return
        val hasSession = hadAccountSession || hasActiveAccountSession(plugin, sessionStore, dispatchers.io)
        withContext(dispatchers.io) {
            val visible = isSitePubliclyVisible(key.siteId)
            if (request == epochs(plugin)) snapshotStore.write(key, plugin, home, visible, hasSession)
        }
    }

    private fun beginLoad(key: HomeFeedKey, plugin: SitePlugin?, isRefresh: Boolean): HomeFeedLoadState {
        val initial = HomeFeedLoadState(
            loadedKey = key,
            featuredSections = plugin?.let { site ->
                site.featuredSections().filter { it.supportsDiscoveryKind(site.descriptor.primaryKind, key.kind) }
            }.orEmpty(),
            channelAccess = ChannelAccess(requiresAuthGate = plugin?.authProvider?.requiresAuthGate == true),
        )
        state.update { current ->
            if (isRefresh && current.loadedKey == key) {
                current.copy(
                    isRefreshing = true, isLoading = false, isLoadingMore = false,
                    errorMessage = null, connectionIssue = false, paginationErrorMessage = null,
                )
            } else {
                initial
            }
        }
        return initial
    }

    private fun epochs(plugin: SitePlugin?) =
        PageEpochs(requestGeneration, sessionStore.browseEpoch(plugin), routeEpoch?.value ?: 0L)

    private suspend fun channelAccess(plugin: SitePlugin?, initial: HomeFeedLoadState): ChannelAccess {
        val provider = plugin?.authProvider ?: return initial.channelAccess
        if (!provider.requiresAuthGate && plugin.accountFolders == null &&
            plugin.descriptor.sections.none { it.requiresAuth } && initial.featuredSections.none { it.requiresAuth }
        ) return initial.channelAccess
        val auth = withContext(dispatchers.io) {
            if (provider.requiresAuthGate) provider.currentChannelAuth() else provider.channelAuthState()
        }
        return initial.channelAccess.copy(isAuthenticated = auth.isAuthenticated)
    }

    private fun projectHomeFeed(
        initial: HomeFeedLoadState,
        plugin: SitePlugin,
        access: ChannelAccess,
        key: HomeFeedKey,
        home: HomeFeed,
        previousStage: HomeFeedLoadState?,
    ): HomeFeedLoadState {
        val primary = home.primaryFeedPage
        val primaryItemsRaw = primary?.items.orEmpty()
        val keyIds = HashMap<String, Int>()
        fun keyId(item: MediaItem): Int = keyIds.getOrPut(item.browseKey) { keyIds.size }
        val projected = checkNotNull(RustParsers.request(877, {
            text("PROJECT")
            int(previousStage?.currentPage ?: 0)
            flag(primary != null)
            flag(home.primaryFeedRequest != null)
            int(primaryItemsRaw.size)
            primaryItemsRaw.forEach { int(keyId(it)) }
            int(home.heroItems.size)
            home.heroItems.forEach { int(keyId(it)) }
            int(home.sections.size)
            home.sections.forEach { section ->
                flag(section.isRanked)
                flag(section.seeAllRequest != null)
                int(section.items.size)
                section.items.forEach { int(keyId(it)) }
            }
        }) {
            val keepPagination = flag()
            require(!keepPagination || previousStage != null)
            val requestSectionIndex = int()
            require(
                requestSectionIndex == -1 ||
                    (requestSectionIndex in home.sections.indices && home.sections[requestSectionIndex].seeAllRequest != null),
            )
            val sections = home.sections.map { section ->
                val selected = indices(section.items.size)
                section.copy(items = selected.map(section.items::get))
            }
            val source = int()
            val sourceItems = when (source) {
                -1 -> primaryItemsRaw
                -2 -> home.heroItems
                else -> {
                    require(source in home.sections.indices)
                    home.sections[source].items
                }
            }
            val items = indices(sourceItems.size).map(sourceItems::get)
            ProjectedHomeFeed(keepPagination, requestSectionIndex, sections, items)
        }) { "Rust home feed projection (op 877) unavailable" }
        val paginationBaseRequest = home.primaryFeedRequest
            ?: home.sections.getOrNull(projected.requestSectionIndex)?.seeAllRequest
            ?: defaultRequest(key)
        val keepPagination = projected.keepPagination && previousStage != null
        return initial.copy(
            channelAccess = access,
            featuredSections = initial.withRankedChannels(plugin, projected.sections),
            isLoading = false,
            isRefreshing = false,
            rawSections = projected.sections,
            rawPrimaryItems = if (keepPagination) previousStage.rawPrimaryItems else projected.items,
            paginationBaseRequest = if (keepPagination) previousStage.paginationBaseRequest else paginationBaseRequest,
            currentPage = if (keepPagination) previousStage.currentPage else 1,
            nextPage = if (keepPagination) previousStage.nextPage else primary?.nextPage,
            nextCursor = if (keepPagination) previousStage.nextCursor else primary?.nextCursor,
            hasMore = if (keepPagination) previousStage.hasMore else (primary?.hasMore ?: false),
            fromCache = home.fromCache,
        )
    }

    private data class ProjectedHomeFeed(
        val keepPagination: Boolean,
        val requestSectionIndex: Int,
        val sections: List<FeedSection>,
        val items: List<MediaItem>,
    )

    fun loadNextPage() {
        if (paginateJob?.isActive == true) return
        val snapshot = state.value
        val key = snapshot.loadedKey ?: return
        if (snapshot.isLoading || snapshot.isRefreshing || snapshot.isLoadingMore || snapshot.authGateRequired || !snapshot.hasMore) return
        val (siteId, language) = key
        if (sites.visible().none { it.id == siteId }) return
        val plugin = registry.get(siteId) ?: return
        val feed = plugin.feedSource ?: return
        val request = epochs(plugin)
        if (key.authEpoch != request.session) return
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (request.intent != requestGeneration) return@launch
            val paging = BrowseFeedPaging(snapshot.rawPrimaryItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                if (request != epochs(plugin)) return@launch
                val base = snapshot.paginationBaseRequest ?: defaultRequest(key)
                val filters = base.advancedFilters.withoutTagExclusions()
                paging.append(
                    epochs = request, current = { epochs(plugin) },
                    fetch = { page, cursor ->
                        val pageRequest = base.copy(siteId = siteId, language = language, page = page, cursor = cursor, advancedFilters = filters)
                        withContext(dispatchers.io) { feed.loadFeed(pageRequest) }
                    },
                )
                ensureActive()
                if (request == epochs(plugin)) {
                    publishAppend(key, paging, null)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (request == epochs(plugin)) publishAppend(key, paging, error)
            } finally {
                if (request.intent == requestGeneration) state.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    private fun publishAppend(key: HomeFeedKey, paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            if (it.loadedKey != key) return@update it
            it.copy(
                isLoadingMore = false,
                rawPrimaryItems = paging.items,
                currentPage = paging.page,
                nextPage = paging.nextPage,
                nextCursor = paging.cursor,
                hasMore = paging.hasMore,
                paginationErrorMessage = error?.toBrowseFailure(networkConnected?.value)?.message,
            )
        }
        if (error == null) retainCurrentIfEligible(state.value)
    }

    private suspend fun isSitePubliclyVisible(siteId: SiteId): Boolean {
        if (privateLibrary != null && privateLibrary.snapshot(includeUnlocked = false)?.allowsSite(siteId) != true) return false
        val settings = preferences.currentSettings()
        return !settings.isIncognitoForSite(siteId) && siteId !in settings.hiddenSiteIds
    }

    private fun pruneStaleSiteEntries(key: HomeFeedKey) {
        val iterator = retainedStates.entries.iterator()
        val now = clockMs()
        while (iterator.hasNext()) {
            val (cachedKey, retained) = iterator.next()
            val expired = now - retained.savedAtMs > RETAIN_TTL_MS
            val sameSiteSessionMismatch = cachedKey.siteId == key.siteId &&
                (key.incognito || cachedKey.authEpoch != key.authEpoch || cachedKey.pluginVersion != key.pluginVersion)
            if (expired || sameSiteSessionMismatch) {
                iterator.remove()
            }
        }
    }

    private fun retainCurrentIfEligible(candidate: HomeFeedLoadState) {
        val key = candidate.loadedKey ?: return
        val plugin = registry.get(key.siteId) ?: return
        val restricted = plugin.descriptor.sections.filter { it.requiresAuth }.map { it.id }
        val requested = buildList {
            candidate.paginationBaseRequest?.section?.let(::add)
            candidate.rawSections.mapNotNullTo(this) { it.seeAllRequest?.section }
        }
        val canRetain = checkNotNull(RustParsers.request(877, {
            text("RETAIN")
            flag(key.incognito)
            flag(key == unverifiedSnapshotKey)
            flag(plugin.authProvider.requiresAuthGate)
            flag(candidate.isLoading)
            flag(candidate.authGateRequired)
            flag(candidate.errorMessage != null)
            strings(restricted)
            strings(requested)
        }) { flag() }) { "Rust home retention policy (op 877) unavailable" }
        if (!canRetain) return
        retainedStates[key] = RetainedHomeState(
            state = candidate.copy(isRefreshing = false, isLoadingMore = false, paginationErrorMessage = null),
            savedAtMs = clockMs(),
        )
    }

    private fun restoreRetained(key: HomeFeedKey): HomeFeedLoadState? {
        if (key.incognito) return null
        val retained = retainedStates[key] ?: return null
        if (clockMs() - retained.savedAtMs > RETAIN_TTL_MS) {
            retainedStates.remove(key)
            return null
        }
        return retained.state
    }

    private fun defaultRequest(key: HomeFeedKey) =
        FeedRequest(siteId = key.siteId, section = "latest", sort = FeedSort.NEWEST, language = key.language, mediaKind = key.kind)

    private companion object {
        const val MAX_RETAINED_STATES: Int = 8
        const val RETAIN_TTL_MS: Long = 10L * 60L * 1_000L
    }
}
