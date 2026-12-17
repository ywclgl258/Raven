package com.raven.app.feature.browse

import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.raven.app.core.database.repository.saveSavedSearch
import com.raven.app.core.database.repository.deleteSavedSearch

internal class SearchHistoryActions(
    private val scope: CoroutineScope,
    private val session: SearchSession,
    private val sites: SearchSites,
    private val registry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val history: SearchHistoryRepository,
    private val subscriptions: SubscriptionRepository,
) {
    private val input = session.input

    fun selectHistoryEntry(entry: SearchHistoryEntry, currentSiteId: SiteId?) {
        val targetMode = if (entry.siteId == SiteId.GLOBAL) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE
        session.resetResults(targetMode, entry.siteId)
        input.update {
            it.copy(
                mode = targetMode, query = entry.query, scope = entry.scope, sort = FeedSort.DEFAULT,
                mediaKind = it.mediaKind.takeIf { targetMode == SearchMode.SINGLE_SITE && sites.selectedSiteId(currentSiteId) == entry.siteId },
                languageOverride = null, advancedFilters = AdvancedSearchFilters(), crossSiteFilterSiteId = null,
            )
        }
        val siteId = entry.siteId
        if (targetMode == SearchMode.CROSS_SITE || registry.get(siteId) == null) {
            session.submit(overrideMode = targetMode)
            return
        }
        sites.overrideSite(siteId)
        session.submit(overrideMode = targetMode, overrideSingleSiteId = siteId)
        scope.launch { preferences.sites.recordSiteOpen(siteId) }
    }

    fun removeHistoryEntry(entry: SearchHistoryEntry) {
        scope.launch { history.removeEntry(entry.siteId, entry.query, entry.scope) }
    }

    fun clearSiteHistory(siteId: SiteId) {
        scope.launch { history.clearSite(siteId) }
    }

    fun saveCurrentSearch(rawName: String) {
        val snapshot = input.value
        scope.launch {
            val settings = preferences.currentSettings()
            val activeSiteId = sites.resolve(settings)
            val plugin = registry.get(activeSiteId)
            val activeSite = plugin?.descriptor
            val targetSites = when (snapshot.mode) {
                SearchMode.SINGLE_SITE -> listOfNotNull(activeSite?.id)
                SearchMode.CROSS_SITE -> sites.selectedIds(settings, session.cross.state.value)
            }
            if (targetSites.isEmpty()) return@launch
            val searchSource = plugin?.searchSource
            val searchScope = if (snapshot.mode == SearchMode.SINGLE_SITE) {
                searchSource.resolveSearchScope(snapshot.scope)
            } else {
                snapshot.scope
            }
            val supportsExcludeTags = snapshot.mode == SearchMode.SINGLE_SITE &&
                searchSource?.supportsExcludeTags(searchScope) == true
            val filters = snapshot.advancedFilters.withExcludeTagSupport(supportsExcludeTags)
            val language = snapshot.searchLanguage(plugin, settings.languageFor(activeSiteId))
            val rawQuery = snapshot.query.trim()
            val terms = parseSearchTagExclusions(rawQuery)
            if (!terms.canSaveSearch(filters, supportsExcludeTags, snapshot.hasExplicitSearchLanguage(plugin, language))) return@launch
            val query = if (supportsExcludeTags) rawQuery else terms.query
            val fallbackName = query.ifBlank {
                activeSite?.shortName?.let { "$it 筛选搜索" } ?: "已保存搜索"
            }
            val name = rawName.trim().ifBlank { fallbackName }.take(SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH)
            val sort = when {
                snapshot.sort != FeedSort.DEFAULT -> snapshot.sort
                snapshot.mode == SearchMode.CROSS_SITE -> FeedSort.RELEVANCE
                else -> nativeSearchSorts(plugin, searchScope).first()
            }
            val saved = subscriptions.saveSavedSearch(
                SavedSearch(
                    id = "", name = name, query = query, scope = searchScope, siteIds = targetSites,
                    mediaKind = snapshot.requestMediaKind(plugin), sort = sort, language = language, filters = filters,
                ),
            )
            input.update { it.copy(lastSavedNotice = "已保存搜索「${saved.name}」") }
        }
    }

    fun dismissSavedSearchNotice() {
        input.update { it.copy(lastSavedNotice = null) }
    }

    fun applySavedSearch(savedSearch: SavedSearch, fromMode: SearchMode) {
        val allowedIds = sites.visibleSearchable().mapTo(HashSet()) { it.id }
        val validSites = savedSearch.siteIds.filter { it in allowedIds }
        if (savedSearch.siteIds.isNotEmpty() && validSites.isEmpty()) return
        val targetMode = when (savedSearch.siteIds.size) {
            0 -> SearchMode.SINGLE_SITE
            1 -> fromMode
            else -> SearchMode.CROSS_SITE
        }
        val source = validSites.singleOrNull()?.let { registry.get(it)?.searchSource }
        val supportsExcludeTags = targetMode == SearchMode.SINGLE_SITE &&
            source?.supportsExcludeTags(savedSearch.scope) == true
        val query = if (supportsExcludeTags) savedSearch.query else parseSearchTagExclusions(savedSearch.query).query
        val targetFilters = savedSearch.filters.withExcludeTagSupport(supportsExcludeTags).let { filters ->
            if (targetMode == SearchMode.SINGLE_SITE && source != null) {
                filters.restrictToFilters(source.supportedFilters)
            } else {
                filters
            }
        }
        session.resetResults(targetMode, validSites.firstOrNull())
        if (targetMode == SearchMode.SINGLE_SITE && validSites.size == 1) {
            sites.overrideSite(validSites.first())
        } else if (targetMode == SearchMode.CROSS_SITE) {
            scope.launch { sites.restoreCrossSearchSites(validSites) }
        }
        input.update {
            it.copy(
                mode = targetMode,
                query = query,
                scope = savedSearch.scope,
                sort = savedSearch.sort,
                languageOverride = savedSearch.language.takeUnless {
                    it == ComicLanguage.ALL && savedSearch.filters.siteLanguages.isNotEmpty()
                },
                advancedFilters = targetFilters,
                crossSiteFilterSiteId = null,
            ).withSearchKind(savedSearch.mediaKind.takeIf { targetMode == SearchMode.SINGLE_SITE })
        }
        session.submit(targetMode, validSites.firstOrNull(), validSites.takeIf { targetMode == SearchMode.CROSS_SITE })
    }

    fun deleteSavedSearch(id: String) {
        scope.launch { subscriptions.deleteSavedSearch(id) }
    }
}
