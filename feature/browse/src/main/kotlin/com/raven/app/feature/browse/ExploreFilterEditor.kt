package com.raven.app.feature.browse

import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ExploreFilterEditor(
    private val scope: CoroutineScope,
    private val preferences: PreferencesRepository,
    private val registry: SiteRegistry,
    private val requests: ExploreFeedRequests,
) {
    private val mutex = Mutex()

    fun selectSite(siteId: SiteId) {
        if (registry.get(siteId) == null) return
        scope.launch {
            mutex.withLock { preferences.selectActiveSiteAndRecordOpen(siteId) }
        }
    }

    fun selectSection(siteId: SiteId?, section: SiteSectionSpec?) {
        val targetSite = siteId ?: return
        val plugin = registry.get(targetSite)
        mutate(targetSite, recordedSectionId = section?.id) { current ->
            val candidate = current.copy(
                section = section?.id,
                category = section?.category?.takeIf { it.isNotBlank() },
                sort = FeedSort.DEFAULT,
            )
            val supportedSorts = requests.supportedSorts(plugin, targetSite, candidate)
            val resolvedSort = when {
                section == null -> FeedSort.DEFAULT
                current.sort != FeedSort.DEFAULT && current.sort in supportedSorts -> current.sort
                else -> section.defaultSort
            }
            candidate.copy(sort = resolvedSort)
        }
    }

    fun selectSort(siteId: SiteId?, sort: FeedSort) = mutate(siteId) { it.copy(sort = sort) }

    fun selectLanguage(siteId: SiteId?, language: ComicLanguage) =
        mutate(siteId, alsoSetLanguage = language) { it.copy(language = language) }

    fun applyAdvancedFilters(siteId: SiteId?, filters: AdvancedSearchFilters, language: ComicLanguage) =
        mutate(siteId, alsoSetLanguage = language) { it.copy(advancedFilters = filters.withoutTagExclusions(), language = language) }

    fun resetAdvancedFilters(siteId: SiteId?) = mutate(siteId) { it.copy(advancedFilters = AdvancedSearchFilters()) }

    fun setDateRange(siteId: SiteId?, publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        mutate(siteId) { current ->
            current.copy(advancedFilters = current.advancedFilters.copy(publishedFrom = cleanFrom, publishedTo = cleanTo))
        }
    }

    fun clearFilters(siteId: SiteId?) {
        val targetSite = siteId ?: return
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val supportsLanguage = registry.get(targetSite)?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
                if (supportsLanguage && settings.languageFor(targetSite) != ComicLanguage.ALL) {
                    preferences.setSiteLanguage(targetSite, ComicLanguage.ALL)
                }
                preferences.setSiteExploreFilter(targetSite, null)
            }
        }
    }

    private fun mutate(
        siteId: SiteId?,
        alsoSetLanguage: ComicLanguage? = null,
        recordedSectionId: String? = null,
        transform: (ExploreFilterState) -> ExploreFilterState,
    ) {
        val targetSite = siteId ?: return
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val next = transform(settings.exploreFilterFor(targetSite).withoutTagExclusions())
                if (alsoSetLanguage != null) preferences.setSiteLanguage(targetSite, alsoSetLanguage)
                preferences.setSiteExploreFilterAndRecordSection(targetSite, next.takeUnless { it.isEmpty }, recordedSectionId)
            }
        }
    }
}
