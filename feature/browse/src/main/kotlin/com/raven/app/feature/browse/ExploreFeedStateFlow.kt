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
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.directorySections
import com.raven.app.core.sitespi.feedSections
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
    private val sessionStore: SiteSessionStore?,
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
                LocalContext(siteId, watches.associate { it.mediaId to it.progressFraction }, readingMap, watchLater, rev)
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
        val declared = plugin?.let { site ->
            site.feedSections().filter { it.supportsDiscoveryKind(site.descriptor.primaryKind, key.kind) }
        }.orEmpty()
        val sections = settings.sortSectionsByUsage(key.siteId, declared) { it.id }
        val directoryEntries = plugin?.let { site ->
            site.directorySections().filter { it.supportsDiscoveryKind(site.descriptor.primaryKind, key.kind) }
        }.orEmpty()
        val directories = settings.sortSectionsByUsage(key.siteId, directoryEntries) { it.id }
        val requestedSection = declared.firstOrNull { !key.filter.section.isNullOrBlank() && it.id == key.filter.section }
            ?: declared.firstOrNull()
        val sorts = requests.supportedSorts(plugin, key.siteId, key.filter, key.kind)
        val declaredFilters = descriptor?.supportedFilters.orEmpty()
        val supportedFilters = if (AdvancedFilterField.EXCLUDE_TAGS in declaredFilters) {
            declaredFilters - AdvancedFilterField.EXCLUDE_TAGS
        } else {
            declaredFilters
        }
        val selectedSpec = requests.section(plugin, key.filter)
        val aligned = key.isBrowsing && network.loadedKey == key && key.authEpoch == sessionStore.browseEpoch(plugin)
        val localAligned = local.siteId == key.siteId
        val advanced = key.filter.advancedFilters
        val items = if (aligned) {
            val visible = network.rawItems.filter {
                (key.kind == null || it.kind == key.kind) && policy?.allowsMedia(it.siteId, it.id) != false &&
                    (!advanced.hasDateFilter || advanced.matchesPublishedDate(it))
            }
            visible.withLocalizedTags(tagDictionary, settings.translateTags)
        } else {
            emptyList()
        }
        val discoverable = sites.visible(policy).filter {
            registry.get(it.id)?.let { site -> site.feedSource != null || site.directorySource != null } == true
        }
        return ExploreUiState(
            activeSite = descriptor,
            allSites = settings.sortSitesByUsage(discoverable) { it.id },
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
            mediaKinds = MediaKind.entries.filter { kind -> discoverable.any { kind in it.supportedKinds } },
            canBrowseFeed = plugin?.feedSource != null,
            isBrowsing = key.isBrowsing,
            supportsLanguageFilter = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true,
            supportsAdvancedFilters = supportedFilters.isNotEmpty() ||
                (declaredFilters.isEmpty() && descriptor?.hasCapability(SiteCapability.ADVANCED_SEARCH) == true),
            effectiveMediaKind = key.kind ?: selectedSpec?.mediaKind ?: descriptor?.primaryKind ?: MediaKind.VIDEO,
            items = items,
            watchProgressMap = if (localAligned) local.watchProgressMap else emptyMap(),
            readingProgressMap = if (localAligned) local.readingProgressMap else emptyMap(),
            watchLaterKeys = local.watchLaterKeys,
            isLoading = key.isBrowsing && (!aligned || network.isLoading),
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

    private data class LocalContext(
        val siteId: SiteId,
        val watchProgressMap: Map<String, Float>,
        val readingProgressMap: Map<String, Float>,
        val watchLaterKeys: Set<String>,
        val dictRevision: Long = 0L,
    )
}
