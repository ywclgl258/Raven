package com.raven.app.feature.browse

import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ExploreFilterEditor(
    private val scope: CoroutineScope,
    private val preferences: PreferencesRepository,
    private val registry: SiteRegistry,
    private val requests: ExploreFeedRequests,
    private val sessions: SiteSessionStore?,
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
        if (sessions != null) scope.launch {
            result.collectLatest { opened ->
                val epoch = opened?.accountEpoch ?: return@collectLatest
                sessions.authEpochFlow(opened.scope.siteId).first { it != epoch }
                if (result.value === opened) discardAccountInput()
            }
        }
    }

    fun close() {
        navigationEpoch++
        result.value = null
    }

    // Keep the requested channel for the login gate, not its last viewer's edits.
    fun discardAccountInput() {
        val current = result.value?.takeIf { it.accountEpoch != null } ?: return
        navigationEpoch++
        result.value = current.copy(
            filter = ExploreFilterState(section = current.filter.section),
            accountEpoch = sessions?.authEpoch(current.scope.siteId) ?: 0L,
        )
    }

    fun editGuard(rendered: ExploreUiState): () -> Boolean {
        val generation = navigationEpoch
        val epoch = rendered.accountFilterEpoch
        val section = rendered.filter.section
        val siteId = rendered.activeSite?.id
        return {
            val opened = result.value
            generation == navigationEpoch && opened?.accountEpoch == epoch &&
                (epoch == null || (opened?.filter?.section == section && siteId != null && sessions?.authEpoch(siteId) == epoch))
        }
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
        val account = result.value?.accountEpoch != null
        close()
        if (!account) mutate(target, open = false) { ExploreFilterState() }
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
        val accountEpoch = result.value?.takeIf { it.scope == target }?.accountEpoch
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val private = settings.isDiscoveryPrivate(siteId)
                val plugin = registry.get(siteId)
                val primary = plugin?.descriptor?.primaryKind == target.kind
                val opened = result.value?.takeIf { it.scope == target && it.isPrivate == private }
                // A site switch can close the result before queued public visits are counted.
                // Only account edits must be dropped before writing, even when the result is already closed.
                val authEpoch = sessions?.authEpoch(siteId) ?: 0L
                if (opened?.accountEpoch != accountEpoch) return@withLock
                if (accountEpoch != null && (epoch != navigationEpoch || accountEpoch != authEpoch)) return@withLock
                val stored = when {
                    private -> null
                    primary -> settings.exploreFilterFor(siteId)
                    else -> sessionFilters[target]
                }?.takeUnless { requests.section(plugin, it)?.accountList != null } ?: ExploreFilterState()
                val next = editFilter(opened, stored, startFresh, transform)
                val account = requests.section(plugin, next)?.accountList != null
                val remember = !private && !account
                if (remember && !primary) {
                    sessionFilters[target] = next
                    if (recordedSectionId != null) preferences.sites.recordSectionOpen(siteId, recordedSectionId)
                } else if (remember && (next != stored || recordedSectionId != null)) {
                    preferences.sites.setSiteExploreFilterAndRecordSection(siteId, next.takeUnless { it.isEmpty }, recordedSectionId)
                }
                if (epoch == navigationEpoch && (open || result.value?.scope == target)) {
                    if ((account || opened?.accountEpoch != null) && next.section != opened?.filter?.section) navigationEpoch++
                    result.value = ExploreResult(target, next, private, authEpoch.takeIf { account })
                }
            }
        }
    }

    // Section changes must start from the destination's preset, never the other side's draft.
    private fun editFilter(
        opened: ExploreResult?,
        stored: ExploreFilterState,
        startFresh: Boolean,
        transform: (ExploreFilterState) -> ExploreFilterState,
    ): ExploreFilterState {
        val current = when {
            startFresh -> ExploreFilterState()
            opened != null && (opened.isPrivate || opened.accountEpoch != null) -> opened.filter
            else -> stored
        }
        val candidate = transform(current.withoutTagExclusions())
        if (opened == null || candidate.section == opened.filter.section) return candidate
        val account = requests.section(registry.get(opened.scope.siteId), candidate)?.accountList != null
        return when {
            account -> transform(ExploreFilterState())
            opened.accountEpoch != null && !startFresh -> transform(stored.withoutTagExclusions())
            else -> candidate
        }
    }
}

internal data class ExploreResult(
    val scope: DiscoveryScope,
    val filter: ExploreFilterState,
    val isPrivate: Boolean,
    val accountEpoch: Long?,
)
