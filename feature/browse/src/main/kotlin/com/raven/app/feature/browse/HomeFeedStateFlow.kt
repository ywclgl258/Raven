package com.raven.app.feature.browse

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
internal class HomeFeedStateFlow(
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val dictionary: TagDictionary,
) {
    fun observe(
        settings: Flow<AppSettings>,
        siteKey: Flow<Pair<SiteId, ComicLanguage>>,
        feed: Flow<HomeFeedLoadState>,
        tutorial: Flow<Boolean>,
        dismissedRestoreKey: Flow<String?>,
        blockedTerms: BlockedTermsRepository,
        history: HistoryRepository,
        shelves: ShelfRepository,
        positions: BrowsePositionRepository,
        cache: MediaTagCacheRepository?,
        dictionaryRepository: TagDictionaryRepository?,
    ): Flow<HomeUiState> {
        val revision = dictionaryRepository?.observeRevision() ?: flowOf(0L)
        val local = siteKey.flatMapLatest { (siteId, language) ->
            val reading = history.observeReadingProgressBySite(siteId).map { it to it.latestReadingByWork() }
            val base = combine(
                blockedTerms.observeEffectiveTermsBySite(siteId),
                cache?.observeTagsBySite(siteId) ?: flowOf(emptyMap()),
                history.observeWatchProgressBySite(siteId),
                reading,
                shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
            ) { blocked, tags, watches, (raw, grouped), watchLater ->
                LocalContext(blocked, tags, watches, raw, grouped, watchLater)
            }
            combine(base, positions.observe(HomeViewModel.homePositionKey(siteId, language)), revision) { data, position, rev ->
                data.copy(browsePosition = position, dictRevision = rev, key = siteId to language)
            }
        }
        return combine(combine(settings, sites.visibility, ::Pair), local, feed, tutorial, dismissedRestoreKey) {
                (current, policy), localData, network, tutorialVisible, dismissedKey ->
            build(current, policy, localData, network, tutorialVisible, dismissedKey)
        }
    }

    private fun build(
        settings: AppSettings,
        policy: PrivateLibraryVisibility?,
        cachedLocal: LocalContext,
        network: HomeFeedLoadState,
        tutorialVisible: Boolean,
        dismissedKey: String?,
    ): HomeUiState {
        val siteId = sites.resolve(settings.activeSiteId, policy)
        if (siteId.isGlobal) return HomeUiState(isLoading = false, errorMessage = "当前没有可见站点")
        val descriptor = registry.get(siteId)?.descriptor
        val supportsLanguage = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val language = if (supportsLanguage) settings.languageFor(siteId) else ComicLanguage.ALL
        val key = siteId to language
        val aligned = network.loadedKey == key && cachedLocal.key == key
        val local = cachedLocal.takeIf { it.key == key } ?: LocalContext()
        val translateTags = settings.translateTags
        val blocked = local.blockedTerms
        val allowed: (MediaItem) -> Boolean = { item ->
            ContentFilter.isAllowed(item, blocked, dictionary, local.cachedTags[item.compositeKey].orEmpty(), enabled = settings.blockedTermsEnabled)
        }
        val primary = if (aligned) network.rawPrimaryItems.filter(allowed).withLocalizedTags(dictionary, translateTags) else emptyList()
        val sections = if (aligned) {
            val visibleSections = network.rawSections.mapNotNull { section ->
                val items = section.items.filter(allowed).withLocalizedTags(dictionary, translateTags)
                if (items.isEmpty()) null else section.copy(items = items)
            }
            settings.sortSectionsByUsage(siteId, visibleSections) { it.id }
        } else {
            emptyList()
        }
        val rawHeroes = if (aligned) network.rawHeroItems.filter(allowed).withLocalizedTags(dictionary, translateTags) else emptyList()
        val heroes = if (descriptor?.primaryKind == MediaKind.VIDEO && rawHeroes.isEmpty()) primary.take(5) else rawHeroes
        val watching = continueWatching(local.watchProgress, allowed)
        val reading = continueReading(local.readingHistory, allowed)
        val readingMarkers = buildMap {
            local.readingProgress.forEach { put(it.mediaId, it.progressFraction) }
            local.readingHistory.forEach { put(it.workId, it.progressFraction) }
        }
        val positionKey = HomeViewModel.homePositionKey(siteId, language)
        val restored = local.browsePosition?.takeIf { it.throughPage > 1 && dismissedKey != positionKey }
        return HomeUiState(
            activeSite = descriptor,
            allSites = settings.sortSitesByUsage(sites.visible(policy)) { it.id },
            pinnedSiteIds = settings.pinnedSiteIds,
            dynamicSiteSorting = settings.dynamicSiteSorting,
            siteOpenCounts = settings.siteOpenCounts,
            startupDefaultSiteId = settings.startupDefaultSiteId,
            comicLanguage = language,
            supportsLanguageFilter = supportsLanguage,
            translateTags = translateTags,
            isLoading = !aligned || network.isLoading,
            isRefreshing = aligned && network.isRefreshing,
            isLoadingMore = aligned && network.isLoadingMore,
            authGateRequired = aligned && network.authGateRequired,
            errorMessage = if (aligned) network.errorMessage else null,
            paginationErrorMessage = if (aligned) network.paginationErrorMessage else null,
            heroItems = heroes,
            sections = sections,
            primaryItems = primary,
            hasMore = aligned && network.hasMore,
            currentPage = if (aligned) network.currentPage else 1,
            continueWatching = watching,
            resumeReading = reading.firstOrNull(),
            continueReading = reading,
            watchProgressMap = local.watchProgress.associate { it.mediaId to it.progressFraction },
            readingProgressMap = readingMarkers,
            watchLaterKeys = local.watchLaterKeys,
            showSiteSwitchTutorial = tutorialVisible,
            showHomeTutorial = !settings.hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE),
            restoredPosition = restored,
            fromCache = aligned && network.fromCache,
            filteredOutCount = if (aligned) (network.rawPrimaryItems.size - primary.size).coerceAtLeast(0) else 0,
            showLimitedTagBlockNotice = shouldShowLimitedTagBlockNotice(descriptor, settings.blockedTermsEnabled, blocked),
        )
    }

    private fun continueWatching(progress: List<WatchProgress>, allowed: (MediaItem) -> Boolean) = progress
        .filter { !it.completed && it.positionMs > 0L }
        .filter {
            allowed(MediaItem(siteId = it.siteId, id = it.mediaId, url = it.url, kind = MediaKind.VIDEO, title = it.title, coverUrl = it.coverUrl))
        }
        .take(12)

    private fun continueReading(progress: List<ReadingProgress>, allowed: (MediaItem) -> Boolean) = progress
        // Completing a chapter in a serial does not complete the work.
        .filter { it.currentPage > 0 && (it.seriesId != null || it.workId != it.mediaId || !it.completed) }
        .filter {
            allowed(MediaItem(siteId = it.siteId, id = it.mediaId, url = it.url, kind = it.kind, title = it.workTitle, coverUrl = it.coverUrl))
        }
        .sortedByDescending { it.updatedAt }
        .take(HomeViewModel.CONTINUE_READING_LIMIT)

    private data class LocalContext(
        val blockedTerms: List<String> = emptyList(),
        val cachedTags: Map<String, List<TagRef>> = emptyMap(),
        val watchProgress: List<WatchProgress> = emptyList(),
        val readingProgress: List<ReadingProgress> = emptyList(),
        val readingHistory: List<ReadingProgress> = emptyList(),
        val watchLaterKeys: Set<String> = emptySet(),
        val browsePosition: BrowsePosition? = null,
        val dictRevision: Long = 0L,
        val key: Pair<SiteId, ComicLanguage>? = null,
    )
}
