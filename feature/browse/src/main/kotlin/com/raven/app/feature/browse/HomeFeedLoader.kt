package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.featuredSections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeedKey(val siteId: SiteId, val language: ComicLanguage, val authEpoch: Long, val pluginVersion: Long = 0)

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
    val rawHeroItems: List<MediaItem> = emptyList(),
    val rawSections: List<FeedSection> = emptyList(),
    val rawPrimaryItems: List<MediaItem> = emptyList(),
    val paginationBaseRequest: FeedRequest? = null,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val fromCache: Boolean = false,
)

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
) {
    val state = MutableStateFlow(HomeFeedLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L

    fun loadIfNeeded(key: HomeFeedKey) {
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
            val key = HomeFeedKey(
                siteId, registry.homeLanguage(siteId, settings), sessionStore.browseEpoch(registry.get(siteId)), registry.version(siteId),
            )
            val current = state.value
            load(key, current.loadedKey == key && (current.rawPrimaryItems.isNotEmpty() || current.rawHeroItems.isNotEmpty()))
        }
    }

    fun load(key: HomeFeedKey, isRefresh: Boolean) {
        val (siteId, language) = key
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val plugin = registry.get(siteId)
            val initial = HomeFeedLoadState(
                loadedKey = key,
                featuredSections = plugin?.featuredSections().orEmpty(),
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
            var access = initial.channelAccess
            try {
                val provider = plugin?.authProvider
                if (provider != null && (provider.requiresAuthGate || initial.featuredSections.any { it.requiresAuth })) {
                    val signedIn = withContext(dispatchers.io) {
                        if (provider.requiresAuthGate) provider.currentAuthState() else provider.channelAuthState()
                    }.isAuthenticated
                    if (generation != requestGeneration || key.authEpoch != sessionStore.browseEpoch(plugin)) return@launch
                    if (provider.requiresAuthGate && !signedIn) {
                        state.value = initial.copy(isLoading = false, authGateRequired = true)
                        return@launch
                    }
                    access = access.copy(isAuthenticated = signedIn)
                    state.update { it.copy(channelAccess = access) }
                }
                val feedSource = plugin?.feedSource
                if (feedSource == null) {
                    state.update { it.copy(isLoading = false, isRefreshing = false, errorMessage = "当前站点不支持首页浏览") }
                    return@launch
                }
                val home = withContext(dispatchers.io) { feedSource.loadHome(language) }
                val primary = home.primaryFeedPage
                val sections = home.sections.map { it.copy(items = it.items.distinctBy(MediaItem::browseKey)) }
                val items = primary?.items?.distinctBy(MediaItem::browseKey)
                    ?: sections.lastOrNull { !it.isRanked }?.items.orEmpty()
                val paginationBaseRequest = home.primaryFeedRequest
                    ?: home.sections.lastOrNull { !it.isRanked && it.seeAllRequest != null }?.seeAllRequest
                    ?: defaultRequest(siteId, language)
                val heroes = home.heroItems.distinctBy(MediaItem::browseKey)
                ensureActive()
                if (generation != requestGeneration || key.authEpoch != sessionStore.browseEpoch(plugin)) return@launch
                state.value = initial.copy(
                    channelAccess = access,
                    isLoading = false, rawHeroItems = heroes, rawSections = sections,
                    rawPrimaryItems = items, paginationBaseRequest = paginationBaseRequest,
                    nextPage = primary?.nextPage, nextCursor = primary?.nextCursor, hasMore = primary?.hasMore ?: false,
                    fromCache = home.fromCache,
                )
            } catch (error: CancellationException) {
                if (generation == requestGeneration) state.update { it.copy(isLoading = false, isRefreshing = false) }
                throw error
            } catch (error: Throwable) {
                if (generation != requestGeneration) return@launch
                val failure = error.recordBrowseFailure("Home feed load failed", networkConnected?.value)
                state.update { current ->
                    val failed = if (isRefresh && current.loadedKey == key && !failure.authRequired) {
                        current
                    } else {
                        initial.copy(channelAccess = access)
                    }
                    failed.copy(
                        isLoading = false,
                        isRefreshing = false,
                        authGateRequired = failure.authRequired,
                        errorMessage = failure.message,
                        connectionIssue = failure.connectionIssue,
                    )
                }
            }
        }
    }

    fun loadNextPage() {
        if (loadJob?.isActive == true || paginateJob?.isActive == true) return
        val snapshot = state.value
        val key = snapshot.loadedKey ?: return
        if (snapshot.isLoading || snapshot.isRefreshing || snapshot.isLoadingMore || snapshot.authGateRequired || !snapshot.hasMore) return
        val (siteId, language) = key
        if (sites.visible().none { it.id == siteId }) return
        val plugin = registry.get(siteId) ?: return
        val feed = plugin.feedSource ?: return
        if (key.authEpoch != sessionStore.browseEpoch(plugin)) return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val paging = BrowseFeedPaging(snapshot.rawPrimaryItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                val base = snapshot.paginationBaseRequest ?: defaultRequest(siteId, language)
                val filters = base.advancedFilters.withoutTagExclusions()
                paging.append(
                    fetch = { page, cursor ->
                        val request = base.copy(siteId = siteId, language = language, page = page, cursor = cursor, advancedFilters = filters)
                        withContext(dispatchers.io) { feed.loadFeed(request) }
                    },
                )
                ensureActive()
                if (generation == requestGeneration && key.authEpoch == sessionStore.browseEpoch(plugin)) {
                    publishAppend(key, paging, null)
                }
            } catch (error: CancellationException) {
                if (generation == requestGeneration) state.update { it.copy(isLoadingMore = false) }
                throw error
            } catch (error: Throwable) {
                if (generation == requestGeneration) publishAppend(key, paging, error)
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
    }

    private fun defaultRequest(siteId: SiteId, language: ComicLanguage) =
        FeedRequest(siteId = siteId, section = "latest", sort = FeedSort.NEWEST, language = language)
}
