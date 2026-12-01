package com.raven.app.feature.browse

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

    fun selectHistoryEntry(entry: SearchHistoryEntry) {
        val targetMode = if (entry.siteId == SiteId.GLOBAL) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE
        session.resetResults(targetMode, entry.siteId)
        input.update {
            it.copy(
                mode = targetMode, query = entry.query, scope = entry.scope, sort = FeedSort.DEFAULT,
                languageOverride = null, advancedFilters = AdvancedSearchFilters(), crossSiteFilterSiteId = null,
            )
        }
        val siteId = entry.siteId
        if (targetMode == SearchMode.CROSS_SITE || registry.get(siteId) == null) {
            session.submit(overrideMode = targetMode)
            return
        }
        sites.overrideSite(siteId)
        scope.launch {
            preferences.selectActiveSiteAndRecordOpen(siteId)
            session.submit(overrideMode = targetMode, overrideSingleSiteId = siteId)
        }
    }

    fun removeHistoryEntry(entry: SearchHistoryEntry) {
        scope.launch { history.removeByQueryAndScope(entry.query, entry.scope) }
    }

    fun clearSiteHistory() {
        scope.launch { history.clearAll() }
    }

    fun saveCurrentSearch(rawName: String) {
        val snapshot = input.value
        scope.launch {
            val settings = preferences.currentSettings()
            val activeSiteId = sites.resolve(settings)
            val activeSite = registry.get(activeSiteId)?.descriptor
            val selectedCross = sites.selection(settings, sites.visibleSearchable())
            val targetSites = when (snapshot.mode) {
                SearchMode.SINGLE_SITE -> listOfNotNull(activeSite?.id)
                SearchMode.CROSS_SITE -> selectedCross
            }
            if (targetSites.isEmpty()) return@launch
            val fallbackName = snapshot.query.trim().ifBlank {
                activeSite?.shortName?.let { "$it 筛选搜索" } ?: "已保存搜索"
            }
            val name = rawName.trim().ifBlank { fallbackName }.take(SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH)
            val sort = when {
                snapshot.sort != FeedSort.DEFAULT -> snapshot.sort
                snapshot.mode == SearchMode.CROSS_SITE -> FeedSort.RELEVANCE
                else -> nativeSearchSorts(registry.get(activeSiteId), snapshot.scope).first()
            }
            val language = snapshot.languageOverride ?: settings.languageFor(activeSiteId)
            val saved = subscriptions.saveSavedSearch(
                SavedSearch(
                    id = "", name = name, query = snapshot.query.trim(), scope = snapshot.scope, siteIds = targetSites,
                    sort = sort, language = language, filters = snapshot.advancedFilters,
                ),
            )
            input.update { it.copy(lastSavedNotice = "已保存搜索「${saved.name}」") }
        }
    }

    fun dismissSavedSearchNotice() {
        input.update { it.copy(lastSavedNotice = null) }
    }

    fun applySavedSearch(savedSearch: SavedSearch) {
        val allowedIds = sites.visibleSearchable().mapTo(HashSet()) { it.id }
        val validSites = savedSearch.siteIds.filter { it in allowedIds }
        val targetMode = if (validSites.size > 1) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE
        session.resetResults(targetMode, validSites.firstOrNull())
        scope.launch {
            if (targetMode == SearchMode.SINGLE_SITE && validSites.size == 1) {
                sites.overrideSite(validSites.first())
                preferences.setActiveSiteId(validSites.first())
            } else if (targetMode == SearchMode.CROSS_SITE) {
                sites.restoreCrossSearchSites(validSites)
            }
            input.update {
                it.copy(
                    mode = targetMode,
                    query = savedSearch.query,
                    scope = savedSearch.scope,
                    sort = savedSearch.sort,
                    languageOverride = savedSearch.language.takeUnless {
                        it == ComicLanguage.ALL && savedSearch.filters.siteLanguages.isNotEmpty()
                    },
                    advancedFilters = savedSearch.filters,
                    crossSiteFilterSiteId = null,
                )
            }
            session.submit(targetMode, validSites.firstOrNull(), validSites.takeIf { targetMode == SearchMode.CROSS_SITE })
        }
    }

    fun deleteSavedSearch(id: String) {
        scope.launch { subscriptions.deleteSavedSearch(id) }
    }
}
