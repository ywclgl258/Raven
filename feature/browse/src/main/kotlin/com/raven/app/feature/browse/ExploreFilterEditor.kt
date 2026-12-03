package com.raven.app.feature.browse

import com.raven.app.core.database.model.AppSettings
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ExploreFilterEditor(
    private val scope: CoroutineScope,
    private val preferences: PreferencesRepository,
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val requests: ExploreFeedRequests,
) {
    private val mutex = Mutex()
    private val latestSettings = MutableStateFlow(AppSettings())

    suspend fun observeSettings() {
        preferences.settings.collect { latestSettings.value = it }
    }

    fun selectSite(siteId: SiteId) {
        if (registry.get(siteId) == null) return
        scope.launch {
            mutex.withLock { preferences.selectActiveSiteAndRecordOpen(siteId) }
        }
    }

    fun selectSection(section: SiteSectionSpec?) {
        mutate(recordedSectionId = section?.id) { current ->
            val siteId = sites.resolve(latestSettings.value.activeSiteId)
            val plugin = registry.get(siteId)
            val candidate = current.copy(
                section = section?.id,
                category = section?.category?.takeIf { it.isNotBlank() },
                sort = FeedSort.DEFAULT,
            )
            val supportedSorts = requests.supportedSorts(plugin, siteId, candidate)
            val resolvedSort = when {
                section == null -> FeedSort.DEFAULT
                current.sort != FeedSort.DEFAULT && current.sort in supportedSorts -> current.sort
                else -> section.defaultSort
            }
            candidate.copy(sort = resolvedSort)
        }
    }

    fun selectSort(sort: FeedSort) = mutate { it.copy(sort = sort) }

    fun selectLanguage(language: ComicLanguage) = mutate(alsoSetLanguage = language) { it.copy(language = language) }

    fun applyAdvancedFilters(filters: AdvancedSearchFilters, language: ComicLanguage) =
        mutate(alsoSetLanguage = language) { it.copy(advancedFilters = filters.withoutTagExclusions(), language = language) }

    fun resetAdvancedFilters() = mutate { it.copy(advancedFilters = AdvancedSearchFilters()) }

    fun setDateRange(publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        mutate { current ->
            current.copy(advancedFilters = current.advancedFilters.copy(publishedFrom = cleanFrom, publishedTo = cleanTo))
        }
    }

    fun clearFilters() {
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val siteId = sites.resolve(settings.activeSiteId)
                val supportsLanguage = registry.get(siteId)?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
                if (supportsLanguage && settings.languageFor(siteId) != ComicLanguage.ALL) {
                    preferences.setSiteLanguage(siteId, ComicLanguage.ALL)
                }
                preferences.setSiteExploreFilter(siteId, null)
            }
        }
    }

    private fun mutate(
        alsoSetLanguage: ComicLanguage? = null,
        recordedSectionId: String? = null,
        transform: (ExploreFilterState) -> ExploreFilterState,
    ) {
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val siteId = sites.resolve(settings.activeSiteId)
                if (siteId.isGlobal) return@withLock
                val next = transform(settings.exploreFilterFor(siteId).withoutTagExclusions())
                if (alsoSetLanguage != null) preferences.setSiteLanguage(siteId, alsoSetLanguage)
                preferences.setSiteExploreFilterAndRecordSection(siteId, next.takeUnless { it.isEmpty }, recordedSectionId)
            }
        }
    }
}
