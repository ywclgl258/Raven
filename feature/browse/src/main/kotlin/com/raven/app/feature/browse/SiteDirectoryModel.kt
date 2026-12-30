package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.directorySections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SiteDirectoryViewModel(
    val route: RavenRoute.SiteDirectory,
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    sessionStore: SiteSessionStore? = null,
) : ViewModel() {

    val siteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    val plugin: SitePlugin? = siteId?.let(siteRegistry::get)

    private fun loadedOnly(section: String) = plugin?.directorySource?.loadedOnly(section) == true
    private fun filterLocally(section: String) =
        loadedOnly(section) || plugin?.directorySource?.filterLoadedPages(section) == true

    private val availableSections: List<SiteSectionSpec> = plugin?.directorySections().orEmpty()

    private val activeSection = MutableStateFlow(
        route.section.ifBlank { availableSections.firstOrNull()?.id.orEmpty() },
    )
    private val filterQuery = MutableStateFlow("")
    private val loadState = MutableStateFlow(DirectoryLoadState())

    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var requestGeneration = 0L
    private var requestedQuery: String? = null

    val uiState: StateFlow<SiteDirectoryUiState> = combine(
        preferencesRepository.settings,
        activeSection,
        filterQuery,
        loadState,
    ) { settings, section, query, state ->
        val orderedSections = if (siteId != null) {
            settings.sortSectionsByUsage(siteId, availableSections) { it.id }
        } else {
            availableSections
        }
        state.toDirectoryUiState(
            site = plugin?.descriptor,
            activeSection = section,
            sections = orderedSections,
            query = query,
            dictionary = tagDictionary,
            translateTags = settings.translateTags,
            loadedOnly = filterLocally(section),
            parentTitle = route.parentTitle?.takeIf { section == route.section },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SiteDirectoryUiState(
            site = plugin?.descriptor,
            activeSection = activeSection.value,
            sections = availableSections,
            isLoading = true,
        ),
    )

    init {
        val targetSiteId = siteId
        val initialSection = activeSection.value.trim()
        if (targetSiteId != null && initialSection.isNotEmpty()) {
            viewModelScope.launch { preferencesRepository.sites.recordSectionOpen(targetSiteId, initialSection) }
        }
        viewModelScope.launch {
            sessionStore.browseEpochFlow(plugin).collect { triggerLoad(activeSection.value, requestedQuery, isRefresh = false) }
        }
    }

    fun selectSection(sectionId: String) {
        if (sectionId == activeSection.value) return
        filterQuery.value = ""
        activeSection.value = sectionId
        triggerLoad(section = sectionId, remoteQuery = null, isRefresh = false)
        val targetSiteId = siteId
        if (targetSiteId != null && sectionId.isNotBlank()) {
            viewModelScope.launch {
                preferencesRepository.sites.recordSectionOpen(targetSiteId, sectionId)
            }
        }
    }

    fun updateFilterQuery(query: String) {
        filterQuery.value = query
        // Clearing an active or already loaded remote query restores the unfiltered first page.
        if (query.isBlank() && (requestedQuery != null || loadState.value.loadedQuery != null)) {
            triggerLoad(section = activeSection.value, remoteQuery = null, isRefresh = false)
        }
    }

    fun submitRemoteFilter() {
        if (filterLocally(activeSection.value)) return
        val q = filterQuery.value.trim().takeIf { it.isNotEmpty() }
        triggerLoad(section = activeSection.value, remoteQuery = q, isRefresh = false)
    }

    fun refresh() {
        val q = filterQuery.value.trim().takeIf { !filterLocally(activeSection.value) && it.isNotEmpty() }
        triggerLoad(
            section = activeSection.value,
            remoteQuery = q,
            isRefresh = loadState.value.rawEntries.isNotEmpty(),
        )
    }

    fun loadNextPage() {
        val snap = loadState.value
        val currentQuery = filterQuery.value.trim().takeIf { it.isNotEmpty() }
        if (!siteDirDecision(
                "SITE_DIR_CAN_PAGINATE",
                snap.isLoading,
                snap.isRefreshing,
                snap.isLoadingMore,
                snap.authGateRequired,
                snap.hasMore,
                snap.loadedQuery == currentQuery,
            )
        ) return
        val dirSource = plugin?.directorySource ?: return
        val section = activeSection.value

        val generation = requestGeneration
        loadState.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
        paginateJob = viewModelScope.launch {
            val nextPage = snap.currentPage + 1
            try {
                val incoming = withContext(dispatchers.io) {
                    dirSource.loadDirectory(
                        section = section,
                        page = nextPage,
                        query = snap.loadedQuery,
                    )
                }
                if (generation != requestGeneration) return@launch
                val appended = siteDirDedup(loadState.value.rawEntries, incoming)
                loadState.update { state ->
                    state.copy(
                        isLoadingMore = false,
                        paginationErrorMessage = null,
                        rawEntries = if (appended.isEmpty()) state.rawEntries else state.rawEntries + appended,
                        currentPage = nextPage,
                        hasMore = appended.isNotEmpty(),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (generation != requestGeneration) return@launch
                loadState.update {
                    it.copy(
                        isLoadingMore = false,
                        paginationErrorMessage = error.toBrowseErrorMessage(),
                    )
                }
            }
        }
    }

    private fun triggerLoad(section: String, remoteQuery: String?, isRefresh: Boolean) {
        val generation = ++requestGeneration
        requestedQuery = remoteQuery
        loadJob?.cancel()
        paginateJob?.cancel()
        loadState.update { current ->
            if (siteDirDecision("SITE_DIR_BEGIN_REFRESH", isRefresh, current.rawEntries.isNotEmpty())) {
                current.copy(isRefreshing = true, isLoading = false, isLoadingMore = false, errorMessage = null)
            } else {
                DirectoryLoadState(isLoading = true)
            }
        }
        loadJob = viewModelScope.launch {
            val targetPlugin = plugin
            val dirSource = targetPlugin?.directorySource
            if (targetPlugin == null || dirSource == null) {
                loadState.value = DirectoryLoadState(
                    isLoading = false,
                    errorMessage = "当前站点暂未提供目录索引",
                )
                return@launch
            }

            try {
                val needsAuth = targetPlugin.authProvider.requiresAuthGate || availableSections.any { it.id == section && it.requiresAuth }
                if (needsAuth) {
                    val auth = withContext(dispatchers.io) { targetPlugin.authProvider.currentAuthState() }
                    if (generation != requestGeneration) return@launch
                    if (!auth.isAuthenticated) {
                        loadState.value = DirectoryLoadState(
                            isLoading = false,
                            authGateRequired = true,
                        )
                        return@launch
                    }
                }

                val entries = withContext(dispatchers.io) {
                    dirSource.loadDirectory(section = section, page = 1, query = remoteQuery)
                }
                if (generation != requestGeneration) return@launch
                val unique = siteDirDedup(emptyList(), entries)
                loadState.value = DirectoryLoadState(
                    isLoading = false,
                    isRefreshing = false,
                    authGateRequired = false,
                    rawEntries = unique,
                    currentPage = 1,
                    hasMore = !loadedOnly(section) && unique.isNotEmpty(),
                    loadedQuery = remoteQuery?.trim()?.takeIf { it.isNotEmpty() },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (generation != requestGeneration) return@launch
                val isAuth = error is SiteException.AuthRequired
                loadState.update { current ->
                    if (siteDirDecision("SITE_DIR_FAILED_KEEP", isRefresh, current.rawEntries.isNotEmpty(), isAuth)) {
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    } else {
                        DirectoryLoadState(
                            isLoading = false,
                            isRefreshing = false,
                            authGateRequired = isAuth,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    }
                }
            }
        }
    }

    private fun siteDirDecision(action: String, vararg flags: Boolean): Boolean =
        checkNotNull(
            RustParsers.request(877, {
                text(action)
                flags.forEach { flag(it) }
            }) { flag() },
        ) { "Rust site directory policy (op 877) unavailable: $action" }

    private fun siteDirDedup(
        existing: List<com.raven.app.core.model.DirectoryEntry>,
        incoming: List<com.raven.app.core.model.DirectoryEntry>,
    ): List<com.raven.app.core.model.DirectoryEntry> {
        if (incoming.isEmpty()) return emptyList()
        return checkNotNull(
            RustParsers.request(877, {
                text("SITE_DIR_DEDUP")
                strings(existing.map { "${it.id}:${it.url}" })
                strings(incoming.map { "${it.id}:${it.url}" })
            }) {
                indices(incoming.size).map { incoming[it] }
            },
        ) { "Rust site directory dedup (op 877) unavailable" }
    }
}
