package com.raven.app.feature.browse

import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SearchInputEditor(
    private val session: SearchSession,
    private val registry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val sites: SearchSites,
    private val scope: CoroutineScope,
) {
    private val input = session.input

    fun setMode(mode: SearchMode, activeSite: () -> SiteId?) {
        if (input.value.mode == mode) return
        session.cancelPending()
        val snapshot = input.value
        val query = snapshot.query.trim()
        val staleSubmitted = query.isEmpty() || query != snapshot.submittedQuery
        if (mode == SearchMode.CROSS_SITE && staleSubmitted) {
            session.cross.reset()
        } else if (mode == SearchMode.SINGLE_SITE && staleSubmitted) {
            session.single.reset(activeSite())
        }
    val crossMode = mode == SearchMode.CROSS_SITE
    input.update {
        it.copy(
            mode = mode, mediaKind = null, crossSiteFilterSiteId = null,
            submittedQuery = if (query.isEmpty()) "" else it.submittedQuery,
            // Cross-site never inherits single-site-only state; stale people scopes, tag filters and
            // language overrides would silently leak into sites that cannot honor them.
            scope = if (crossMode) SearchScope.ALL else it.scope,
            advancedFilters = if (crossMode) it.advancedFilters.crossSiteCompatibleFilters() else it.advancedFilters,
            languageOverride = if (crossMode) null else it.languageOverride,
            sort = if (crossMode) it.sort.crossSiteCompatibleSort() else it.sort,
        )
    }
    if (query.isNotEmpty() || (mode == SearchMode.SINGLE_SITE && !snapshot.advancedFilters.isEmpty)) session.submit()
}

    fun selectActiveSite(siteId: SiteId, currentSiteId: SiteId?) {
        if (sites.selectedSiteId(currentSiteId) == siteId || sites.browse.visible().none { it.id == siteId }) return
        val snapshot = input.value
        val repeatSearch = snapshot.mode == SearchMode.SINGLE_SITE && snapshot.query.isNotBlank() &&
            snapshot.query.trim() == snapshot.submittedQuery
        session.cancelPending()
        session.single.reset(siteId, loading = repeatSearch)
        sites.overrideSite(siteId)
        input.update {
            it.copy(
                submittedQuery = if (repeatSearch) snapshot.submittedQuery else "",
                scope = SearchScope.ALL, mediaKind = null, sort = FeedSort.DEFAULT,
                languageOverride = null, advancedFilters = AdvancedSearchFilters(), lastSavedNotice = null,
            )
        }
        if (repeatSearch) session.submit(overrideSingleSiteId = siteId)
        scope.launch { preferences.sites.recordSiteOpen(siteId) }
    }

    fun selectMediaKind(kind: MediaKind, currentSiteId: SiteId?) {
        val snapshot = input.value
        if (snapshot.mode != SearchMode.SINGLE_SITE) return
        val siteId = sites.selectedSiteId(currentSiteId) ?: return
        val plugin = registry.get(siteId)
        val kinds = plugin.searchMediaKinds()
        if (kind !in kinds || kind == snapshot.requestMediaKind(plugin, kinds)) return

        val next = snapshot.withSearchKind(kind)
        val query = next.query.trim()
        val repeatSearch = query == next.submittedQuery && (query.isNotEmpty() ||
            (session.single.current().hasSearched && (!next.advancedFilters.isEmpty || next.hasLanguageFilter(siteId))))
        session.cancelPending()
        input.value = next.copy(submittedQuery = if (repeatSearch) query else "", lastSavedNotice = null)
        session.single.reset(siteId, loading = repeatSearch, mediaKind = kind)
        if (repeatSearch) session.submit(overrideSingleSiteId = siteId)
    }

    fun updateQuery(newQuery: String) {
        input.update { it.copy(query = newQuery, lastSavedNotice = null) }
        session.rememberHomeQuery()
    }

    fun clearQuery(activeSite: () -> SiteId?) {
        session.cancelPending()
        input.update { it.copy(query = "", submittedQuery = "", crossSiteFilterSiteId = null) }
        session.rememberHomeQuery()
        session.single.reset(activeSite())
        session.cross.reset()
    }

    fun applyTagSuggestion(suggestion: TagSuggestion, autoSubmit: Boolean) {
        val nextQuery = applySuggestionToken(input.value.query, suggestion.slug)
        updateQuery(nextQuery)
        if (autoSubmit) session.submit()
    }

    /** Quiet scope setter for tag-chip handoffs; the caller updates the query and submits once itself. */
    fun selectTagSearchScope(scope: SearchScope) {
        if (input.value.scope == scope) return
        input.update { it.copy(scope = scope) }
    }

    fun selectScope(scope: SearchScope) {
        val current = input.value
        if (current.scope == scope) return
        val single = session.single.current()
        val plugin = if (current.mode == SearchMode.SINGLE_SITE) single.siteId?.let(registry::get) else null
        val keepSort = current.sort == FeedSort.DEFAULT || plugin == null ||
            sortSupportedAtScope(plugin, scope, current.sort)
        input.update { it.copy(scope = scope, sort = if (keepSort) it.sort else FeedSort.DEFAULT) }
        val hasCriteria = current.query.isNotBlank() || !current.advancedFilters.isEmpty || current.hasLanguageFilter()
        if (current.mode == SearchMode.SINGLE_SITE && hasCriteria && single.hasSearched) {
            session.submit()
        }
    }

    fun selectSort(sort: FeedSort) {
        val current = input.value
        if (current.sort == sort) return
        input.update { it.copy(sort = sort) }
        when (current.mode) {
            SearchMode.SINGLE_SITE -> {
                val single = session.single.current()
                val plugin = single.siteId?.let(registry::get) ?: return
                // Sorting refines an executed search; drafts that were never submitted stay untouched.
                if (!single.hasSearched) return
                val nativeSorts = nativeSearchSorts(plugin, plugin.searchSource.resolveSearchScope(current.scope))
                if (single.fetchedSort == resolveSearchServerSort(nativeSorts, sort)) return
                session.submit()
            }
            SearchMode.CROSS_SITE -> {
                val cross = session.cross.state.value
                // The default cross-site run already submitted RELEVANCE; re-clicking it must not refetch.
                if (current.sort == FeedSort.DEFAULT && sort == FeedSort.RELEVANCE &&
                    cross.fetchedSort == FeedSort.RELEVANCE
                ) {
                    return
                }
                if (cross.hasSearched) session.submit()
            }
        }
    }

    fun applyAdvancedFilters(filters: AdvancedSearchFilters, language: ComicLanguage, autoSubmit: Boolean) {
        input.update { it.copy(advancedFilters = filters, languageOverride = language) }
        if (autoSubmit && input.value.mode == SearchMode.SINGLE_SITE) session.submit()
    }

    fun clearAdvancedFilters(autoSubmit: Boolean) {
        input.update { it.copy(advancedFilters = AdvancedSearchFilters(), languageOverride = ComicLanguage.ALL) }
        if (autoSubmit && input.value.query.isNotBlank()) session.submit()
    }

    fun resetAllFilters(autoSubmit: Boolean, currentSiteId: SiteId? = null) {
        val current = input.value
        val siteId = sites.selectedSiteId(currentSiteId)
        val plugin = siteId?.let(registry::get)
        val declaredScopes = plugin?.searchSource?.supportedScopes.orEmpty()
        val defaultScope = SearchScope.entries.firstOrNull { it in declaredScopes } ?: SearchScope.ALL
        val defaultSort = if (current.mode == SearchMode.SINGLE_SITE && plugin != null) {
            nativeSearchSorts(plugin, defaultScope).firstOrNull() ?: FeedSort.DEFAULT
        } else {
            FeedSort.RELEVANCE
        }
        val wasSingleSearched = current.mode == SearchMode.SINGLE_SITE && session.single.current().hasSearched
        val wasCrossSearched = current.mode == SearchMode.CROSS_SITE && session.cross.state.value.hasSearched
        input.update {
            it.copy(
                sort = defaultSort,
                scope = defaultScope,
                advancedFilters = AdvancedSearchFilters(),
                languageOverride = ComicLanguage.ALL,
            )
        }
        if (!autoSubmit) return
        if (current.query.isNotBlank() && (wasSingleSearched || wasCrossSearched)) {
            session.submit()
        } else if (wasSingleSearched && current.query.isBlank()) {
            session.single.reset(siteId)
            input.update { it.copy(submittedQuery = "") }
        }
    }

    fun setDateRange(publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        val snapshot = input.value
        val unchanged = snapshot.advancedFilters.publishedFrom == cleanFrom &&
            snapshot.advancedFilters.publishedTo == cleanTo
        input.update { current ->
            current.copy(advancedFilters = current.advancedFilters.copy(publishedFrom = cleanFrom, publishedTo = cleanTo))
        }
        if (unchanged) return
        // Resubmit so pagination rebuilds its submitted request instead of carrying stale date filters.
        when (snapshot.mode) {
            SearchMode.SINGLE_SITE -> if (session.single.current().hasSearched) session.submit()
            SearchMode.CROSS_SITE -> if (session.cross.state.value.hasSearched) session.submit()
        }
    }

    fun toggleCrossSiteResultFilter(siteId: SiteId) {
        input.update { current ->
            val next = if (current.crossSiteFilterSiteId == siteId) null else siteId
            current.copy(crossSiteFilterSiteId = next)
        }
    }

    private fun sortSupportedAtScope(plugin: SitePlugin, scope: SearchScope, sort: FeedSort): Boolean {
        val native = nativeSearchSorts(plugin, scope)
        return sort in native || sort in localSearchFallbackSorts(plugin.descriptor.primaryKind, native)
    }
}
