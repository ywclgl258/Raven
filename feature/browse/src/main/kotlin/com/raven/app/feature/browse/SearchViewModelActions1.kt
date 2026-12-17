package com.raven.app.feature.browse

import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.launch

/**
 * SearchViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun SearchViewModel.cachedDiscoverySiteIdsForTest(): Set<SiteId> = screen.discovery.cachedSiteIdsForTest()

internal fun SearchViewModel.getPlugin(siteId: SiteId): SitePlugin? = siteRegistry.get(siteId)

internal fun SearchViewModel.setMode(mode: SearchMode) = input.setMode(mode) { uiState.value.activeSite?.id }

internal fun SearchViewModel.selectActiveSite(siteId: SiteId) = input.selectActiveSite(siteId, uiState.value.activeSite?.id)

internal fun SearchViewModel.togglePinnedSite(siteId: SiteId) = browseSites.togglePinnedSite(siteId)

internal fun SearchViewModel.reorderPinnedSites(siteIds: List<SiteId>) = browseSites.reorderPinnedSites(siteIds)

internal fun SearchViewModel.setDynamicSiteSorting(enabled: Boolean) = browseSites.setDynamicSiteSorting(enabled)

internal fun SearchViewModel.setStartupDefaultSiteId(siteId: SiteId?) = browseSites.setStartupDefaultSiteId(siteId)

internal fun SearchViewModel.updateQuery(newQuery: String) = input.updateQuery(newQuery)

internal fun SearchViewModel.clearQuery() = input.clearQuery { uiState.value.activeSite?.id }

internal fun SearchViewModel.applyTagSuggestion(suggestion: TagSuggestion, autoSubmit: Boolean = false) = input.applyTagSuggestion(suggestion, autoSubmit)

internal fun SearchViewModel.selectMediaKind(kind: MediaKind) = input.selectMediaKind(kind, uiState.value.activeSite?.id)

internal fun SearchViewModel.selectScope(scope: SearchScope) = input.selectScope(scope)

internal fun SearchViewModel.selectTagSearchScope(scope: SearchScope) = input.selectTagSearchScope(scope)

internal fun SearchViewModel.selectSort(sort: FeedSort) = input.selectSort(sort)

internal fun SearchViewModel.applyAdvancedFilters(filters: AdvancedSearchFilters, language: ComicLanguage, autoSubmit: Boolean = true) =
        input.applyAdvancedFilters(filters, language, autoSubmit)

internal fun SearchViewModel.clearAdvancedFilters(autoSubmit: Boolean = false) = input.clearAdvancedFilters(autoSubmit)

internal fun SearchViewModel.resetAllFilters(autoSubmit: Boolean = true) =
    input.resetAllFilters(autoSubmit, uiState.value.activeSite?.id)

internal fun SearchViewModel.setDateRange(publishedFrom: String?, publishedTo: String?) = input.setDateRange(publishedFrom, publishedTo)

internal fun SearchViewModel.toggleCrossSiteResultFilter(siteId: SiteId) = input.toggleCrossSiteResultFilter(siteId)

internal fun SearchViewModel.toggleCrossSearchSite(siteId: SiteId) =
    sites.toggleCrossSearchSites(session.cross.state.value) { it.id == siteId }

internal fun SearchViewModel.selectAllCrossSearchSites() = sites.selectAllCrossSearchSites()

internal fun SearchViewModel.toggleCrossSearchSitesByKind(kind: MediaKind) =
    sites.toggleCrossSearchSites(session.cross.state.value) { it.primaryKind == kind }

internal fun SearchViewModel.applyCrossSearchSites(siteIds: Collection<SiteId>) {
    sites.applyCrossSearchSites(siteIds)
    val input = session.input.value
    if (input.mode != SearchMode.CROSS_SITE || input.query.isBlank() || input.query.trim() != input.submittedQuery) return
    val searched = session.cross.state.value
    if (searched.hasSearched) {
        siteIds.distinct().filterNot(searched.bucketsBySite::containsKey).forEach(session::retryCrossSite)
    }
}

internal fun SearchViewModel.selectHistoryEntry(entry: SearchHistoryEntry) = history.selectHistoryEntry(entry, uiState.value.activeSite?.id)

internal fun SearchViewModel.removeHistoryEntry(entry: SearchHistoryEntry) = history.removeHistoryEntry(entry)

internal fun SearchViewModel.clearSiteHistory(siteId: SiteId) = history.clearSiteHistory(siteId)

internal fun SearchViewModel.saveCurrentSearch(rawName: String) = history.saveCurrentSearch(rawName)

internal fun SearchViewModel.dismissSavedSearchNotice() = history.dismissSavedSearchNotice()

internal fun SearchViewModel.applySavedSearch(savedSearch: SavedSearch, fromMode: SearchMode = session.input.value.mode) =
        history.applySavedSearch(savedSearch, fromMode)

internal fun SearchViewModel.deleteSavedSearch(id: String) = history.deleteSavedSearch(id)

internal fun SearchViewModel.completeSearchTutorial() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.tutorials.markTutorialSeen(FeatureTutorialIds.SEARCH_DISCOVER) }
    }

internal fun SearchViewModel.skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL) }
    }
