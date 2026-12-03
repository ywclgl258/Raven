package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
internal class ExploreFeedStateFlow(
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val requests: ExploreFeedRequests,
    private val tagDictionary: TagDictionary,
) {
    fun observe(
        settings: Flow<AppSettings>,
        loadKey: Flow<ExploreLoadKey>,
        loadState: Flow<ExploreLoadState>,
        history: HistoryRepository,
        shelves: ShelfRepository,
        dictionary: TagDictionaryRepository?,
    ): Flow<ExploreUiState> {
        val revision = dictionary?.observeRevision() ?: flowOf(0L)
        val local = loadKey.map { it.siteId }.distinctUntilChanged().flatMapLatest { siteId ->
            val reading = history.observeReadingProgressBySite(siteId).map { raw ->
                buildMap {
                    raw.forEach { put(it.mediaId, it.progressFraction) }
                    raw.latestReadingByWork().forEach { put(it.workId, it.progressFraction) }
                }
            }
            combine(
                history.observeWatchProgressBySite(siteId),
                reading,
                shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
                revision,
            ) { watches, readingMap, watchLater, rev ->
                LocalContext(watches.associate { it.mediaId to it.progressFraction }, readingMap, watchLater, rev)
            }
        }
        return combine(settings, sites.visibility, loadKey, local, loadState, ::build)
    }

    private fun build(
        settings: AppSettings,
        policy: PrivateLibraryVisibility?,
        key: ExploreLoadKey,
        local: LocalContext,
        network: ExploreLoadState,
    ): ExploreUiState {
        if (key.siteId.isGlobal || policy?.allowsSite(key.siteId) == false) {
            return ExploreUiState(isLoading = false, errorMessage = "当前没有可见站点")
        }
        val plugin = registry.get(key.siteId)
        val descriptor = plugin?.descriptor
        val declared = descriptor?.sections?.filterNot { it.isDirectory }.orEmpty()
        val sections = settings.sortSectionsByUsage(key.siteId, declared) { it.id }
        val directories = settings.sortSectionsByUsage(key.siteId, directorySections(plugin)) { it.id }
        val requestedSection = declared.firstOrNull { !key.filter.section.isNullOrBlank() && it.id == key.filter.section }
            ?: declared.firstOrNull()
        val sorts = requests.supportedSorts(plugin, key.siteId, key.filter)
        val declaredFilters = descriptor?.supportedFilters.orEmpty()
        val supportedFilters = if (AdvancedFilterField.EXCLUDE_TAGS in declaredFilters) {
            declaredFilters - AdvancedFilterField.EXCLUDE_TAGS
        } else {
            declaredFilters
        }
        val selectedSpec = sections.firstOrNull { spec ->
            (!key.filter.section.isNullOrBlank() && spec.id == key.filter.section) ||
                (!key.filter.category.isNullOrBlank() && spec.category == key.filter.category)
        }
        val aligned = network.loadedKey == key
        val advanced = key.filter.advancedFilters
        val items = if (aligned) {
            val visible = if (advanced.hasDateFilter) network.rawItems.filter { advanced.matchesPublishedDate(it) } else network.rawItems
            visible.withLocalizedTags(tagDictionary, settings.translateTags)
        } else {
            emptyList()
        }
        return ExploreUiState(
            activeSite = descriptor,
            allSites = settings.sortSitesByUsage(sites.visible(policy)) { it.id },
            pinnedSiteIds = settings.pinnedSiteIds,
            dynamicSiteSorting = settings.dynamicSiteSorting,
            siteOpenCounts = settings.siteOpenCounts,
            startupDefaultSiteId = settings.startupDefaultSiteId,
            filter = key.filter,
            requestedSectionSpec = requestedSection,
            availableSections = sections,
            availableSorts = sorts,
            supportedFilters = supportedFilters,
            directorySections = directories,
            supportsLanguageFilter = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true,
            supportsAdvancedFilters = supportedFilters.isNotEmpty() ||
                (declaredFilters.isEmpty() && descriptor?.hasCapability(SiteCapability.ADVANCED_SEARCH) == true),
            effectiveMediaKind = selectedSpec?.mediaKind ?: descriptor?.primaryKind ?: MediaKind.VIDEO,
            items = items,
            watchProgressMap = local.watchProgressMap,
            readingProgressMap = local.readingProgressMap,
            watchLaterKeys = local.watchLaterKeys,
            isLoading = !aligned || network.isLoading,
            isRefreshing = aligned && network.isRefreshing,
            isLoadingMore = aligned && network.isLoadingMore,
            authGateRequired = aligned && network.authGateRequired,
            errorMessage = if (aligned) network.errorMessage else null,
            paginationErrorMessage = if (aligned) network.paginationErrorMessage else null,
            hasMore = aligned && network.hasMore,
            currentPage = if (aligned) network.currentPage else 1,
            pageTitle = if (aligned) network.pageTitle else null,
            filteredOutCount = if (aligned) (network.rawItems.size - items.size).coerceAtLeast(0) else 0,
        )
    }

    private fun directorySections(plugin: SitePlugin?): List<SiteSectionSpec> {
        if (plugin == null) return emptyList()
        val fromSource = plugin.directorySource?.directorySections().orEmpty()
        return fromSource.ifEmpty { plugin.descriptor.sections.filter { it.isDirectory } }
    }

    private data class LocalContext(
        val watchProgressMap: Map<String, Float>,
        val readingProgressMap: Map<String, Float>,
        val watchLaterKeys: Set<String>,
        val dictRevision: Long = 0L,
    )
}
