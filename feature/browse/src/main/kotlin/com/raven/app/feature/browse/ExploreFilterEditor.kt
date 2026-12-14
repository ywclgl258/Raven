package com.raven.app.feature.browse

import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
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
    private var navigationEpoch = 0L
    private val sessionFilters = mutableMapOf<DiscoveryScope, ExploreFilterState>()
    val result = MutableStateFlow<ExploreResult?>(null)

    init {
        scope.launch {
            combine(preferences.settings, result) { settings, opened ->
                opened?.takeIf { settings.isDiscoveryPrivate(it.scope.siteId) != it.isPrivate }
            }.collect { stale ->
                if (stale != null && result.value == stale) close()
            }
        }
    }

    fun close() {
        navigationEpoch++
        result.value = null
    }

    fun open(target: DiscoveryScope?) = mutate(target, startFresh = true) { it }

    fun selectSection(target: DiscoveryScope?, section: SiteSectionSpec?) {
        val siteId = target?.siteId ?: return
        val plugin = registry.get(siteId)
        mutate(target, startFresh = result.value?.scope != target, recordedSectionId = section?.id) { current ->
            val candidate = current.copy(
                section = section?.id,
                category = section?.category?.takeIf { it.isNotBlank() },
                sort = FeedSort.DEFAULT,
            )
            val supportedSorts = requests.supportedSorts(plugin, siteId, candidate, target.kind)
            val resolvedSort = when {
                section == null -> FeedSort.DEFAULT
                current.sort != FeedSort.DEFAULT && current.sort in supportedSorts -> current.sort
                else -> section.defaultSort
            }
            candidate.copy(sort = resolvedSort)
        }
    }

    fun selectSort(target: DiscoveryScope?, sort: FeedSort) = mutate(target) { it.copy(sort = sort) }

    fun selectLanguage(target: DiscoveryScope?, language: ComicLanguage) =
        mutate(target) { it.copy(language = language) }

    fun applyAdvancedFilters(target: DiscoveryScope?, filters: AdvancedSearchFilters, language: ComicLanguage) =
        mutate(target, startFresh = result.value?.scope != target) {
            it.copy(advancedFilters = filters.withoutTagExclusions(), language = language)
        }

    fun resetAdvancedFilters(target: DiscoveryScope?) = mutate(target, open = false) {
        it.copy(advancedFilters = AdvancedSearchFilters())
    }

    fun setDateRange(target: DiscoveryScope?, publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        mutate(target, startFresh = result.value?.scope != target) { current ->
            current.copy(advancedFilters = current.advancedFilters.copy(publishedFrom = cleanFrom, publishedTo = cleanTo))
        }
    }

    fun clearFilters(target: DiscoveryScope?) {
        close()
        mutate(target, open = false) { ExploreFilterState() }
    }

    private fun mutate(
        target: DiscoveryScope?,
        open: Boolean = true,
        startFresh: Boolean = false,
        recordedSectionId: String? = null,
        transform: (ExploreFilterState) -> ExploreFilterState,
    ) {
        val siteId = target?.siteId ?: return
        val epoch = navigationEpoch
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val private = settings.isDiscoveryPrivate(siteId)
                val primary = registry.get(siteId)?.descriptor?.primaryKind == target.kind
                val stored = settings.exploreFilterFor(siteId).takeIf { primary && !private } ?: ExploreFilterState()
                val plugin = registry.get(siteId)
                val opened = result.value?.takeIf { it.scope == target && it.isPrivate == private }?.filter
                val current = when {
                    private -> opened ?: stored
                    opened != null && requests.section(plugin, opened)?.accountList != null -> opened
                    !primary -> sessionFilters[target] ?: stored
                    else -> stored
                }
                val next = transform(if (startFresh) ExploreFilterState() else current.withoutTagExclusions())
                // Account channels stay in the current result, never in filter or usage history.
                val remember = !private && requests.section(plugin, next)?.accountList == null
                if (remember && !primary) {
                    sessionFilters[target] = next
                    if (recordedSectionId != null) preferences.sites.recordSectionOpen(siteId, recordedSectionId)
                } else if (remember && (next != stored || recordedSectionId != null)) {
                    preferences.sites.setSiteExploreFilterAndRecordSection(siteId, next.takeUnless { it.isEmpty }, recordedSectionId)
                }
                if (epoch == navigationEpoch && (open || result.value?.scope == target)) {
                    result.value = ExploreResult(target, next, private)
                }
            }
        }
    }
}

internal data class ExploreResult(val scope: DiscoveryScope, val filter: ExploreFilterState, val isPrivate: Boolean)
