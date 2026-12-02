package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeedLoadState(
    val loadedKey: Pair<SiteId, ComicLanguage>? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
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
    private val blockedTerms: BlockedTermsRepository,
    private val dictionary: TagDictionary,
    private val filtering: BrowseFeedFiltering,
) {
    val state = MutableStateFlow(HomeFeedLoadState())
    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L

    fun loadIfNeeded(key: Pair<SiteId, ComicLanguage>) {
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
            val key = siteId to registry.homeLanguage(siteId, settings)
            val current = state.value
            load(key, current.loadedKey == key && (current.rawPrimaryItems.isNotEmpty() || current.rawHeroItems.isNotEmpty()))
        }
    }

    fun load(key: Pair<SiteId, ComicLanguage>, isRefresh: Boolean) {
        val (siteId, language) = key
        val generation = ++requestGeneration
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val plugin = registry.get(siteId)
            val feedSource = plugin?.feedSource
            if (plugin == null || feedSource == null) {
                state.value = HomeFeedLoadState(loadedKey = key, isLoading = false, errorMessage = "当前站点不支持首页浏览")
                return@launch
            }
            state.update { current ->
                if (isRefresh && current.loadedKey == key) {
                    current.copy(isRefreshing = true, isLoading = false, errorMessage = null, paginationErrorMessage = null, isLoadingMore = false)
                } else {
                    HomeFeedLoadState(loadedKey = key)
                }
            }
            try {
                if (plugin.authProvider.requiresAuthGate &&
                    !withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }.isAuthenticated
                ) {
                    state.value = HomeFeedLoadState(loadedKey = key, isLoading = false, authGateRequired = true)
                    return@launch
                }
                val enabled = preferences.currentSettings().blockedTermsEnabled
                val blocked = blockedTerms.feedBlockedTerms(siteId, enabled, dispatchers.io)
                val exclude = if (enabled) BlockedTermExcludeInjection.merge(emptyList(), blocked, dictionary) else emptyList()
                val home = withContext(dispatchers.io) { feedSource.loadHome(language, exclude) }
                val primary = home.primaryFeedPage
                val items = (primary?.items ?: home.sections.lastOrNull { !it.isRanked }?.items.orEmpty())
                    .distinctBy { it.compositeKey }
                val base = home.sections.lastOrNull { !it.isRanked && it.seeAllRequest != null }?.seeAllRequest
                    ?: defaultRequest(siteId, language)
                val request = if (enabled) {
                    base.copy(advancedFilters = BlockedTermExcludeInjection.apply(base.advancedFilters, blocked, dictionary))
                } else {
                    base
                }
                val heroes = home.heroItems.distinctBy { it.compositeKey }
                val paging = BrowseFeedPaging(items, 1, primary?.nextPage, primary?.nextCursor, primary?.hasMore ?: false)
                val usesCinema = plugin.descriptor.primaryKind == MediaKind.VIDEO
                paging.skipHiddenHomePages(
                    fetch = { page, cursor ->
                        withContext(dispatchers.io) { feedSource.loadFeed(request.copy(siteId = siteId, language = language, page = page, cursor = cursor)) }
                    },
                    isVisible = { current ->
                        val tags = filtering.loadCachedTags(siteId, current + heroes + home.sections.flatMap { it.items })
                        val primaryCount = filtering.countAllowed(current, blocked, enabled, tags)
                        val heroCount = if (usesCinema) filtering.countAllowed(heroes, blocked, enabled, tags) else 0
                        val sectionCount = if (usesCinema) {
                            home.sections.sumOf { filtering.countAllowed(it.items, blocked, enabled, tags) }
                        } else {
                            0
                        }
                        primaryCount > 0 || heroCount > 0 || sectionCount > 0
                    },
                )
                ensureActive()
                if (generation != requestGeneration) return@launch
                state.value = HomeFeedLoadState(
                    loadedKey = key, isLoading = false, rawHeroItems = heroes, rawSections = home.sections,
                    rawPrimaryItems = paging.items, paginationBaseRequest = request, currentPage = paging.page,
                    nextPage = paging.nextPage, nextCursor = paging.cursor, hasMore = paging.hasMore, fromCache = home.fromCache,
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
                        HomeFeedLoadState(loadedKey = key, isLoading = false, authGateRequired = isAuth, errorMessage = error.toBrowseErrorMessage())
                    }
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
        val feed = registry.get(siteId)?.feedSource ?: return
        val generation = requestGeneration
        state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = scope.launch {
            if (generation != requestGeneration) return@launch
            val paging = BrowseFeedPaging(snapshot.rawPrimaryItems, snapshot.currentPage, snapshot.nextPage, snapshot.nextCursor, snapshot.hasMore)
            try {
                val enabled = preferences.currentSettings().blockedTermsEnabled
                val blocked = blockedTerms.feedBlockedTerms(siteId, enabled, dispatchers.io)
                val base = snapshot.paginationBaseRequest ?: defaultRequest(siteId, language)
                paging.append(
                    fetch = { page, cursor ->
                        val filters = if (enabled) {
                            BlockedTermExcludeInjection.apply(base.advancedFilters, blocked, dictionary)
                        } else {
                            base.advancedFilters.copy(excludeTags = emptyList())
                        }
                        val request = base.copy(siteId = siteId, language = language, page = page, cursor = cursor, advancedFilters = filters)
                        withContext(dispatchers.io) { feed.loadFeed(request) }
                    },
                    countVisible = { items, baseline ->
                        val tags = filtering.loadCachedTags(siteId, items)
                        val before = baseline?.let { filtering.countAllowed(it, blocked, enabled, tags) } ?: 0
                        before to filtering.countAllowed(items, blocked, enabled, tags)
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

    private fun publishAppend(key: Pair<SiteId, ComicLanguage>, paging: BrowseFeedPaging, error: Throwable?) {
        state.update {
            if (it.loadedKey != key) return@update it
            it.copy(
                isLoadingMore = false,
                rawPrimaryItems = paging.items,
                currentPage = paging.page,
                nextPage = if (error == null) paging.nextPage else it.nextPage,
                nextCursor = paging.cursor,
                hasMore = paging.hasMore,
                paginationErrorMessage = error?.toBrowseErrorMessage(),
            )
        }
    }

    private fun defaultRequest(siteId: SiteId, language: ComicLanguage) =
        FeedRequest(siteId = siteId, section = "latest", sort = FeedSort.NEWEST, language = language)
}
