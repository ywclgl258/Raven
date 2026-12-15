package com.raven.app.feature.browse

import com.raven.app.core.model.FeedSection
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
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
    private val sessionStore: SiteSessionStore?,
    private val subscriptions: SubscriptionRepository? = null,
) {
    fun observe(
        settings: Flow<AppSettings>,
        siteKey: Flow<HomeFeedKey>,
        feed: Flow<HomeFeedLoadState>,
        tutorial: Flow<Boolean>,
        dismissedKeys: Flow<Set<String>>,
        history: HistoryRepository,
        shelves: ShelfRepository,
        positions: BrowsePositionRepository,
        dictionaryRepository: TagDictionaryRepository?,
    ): Flow<HomeUiState> {
        val revision = dictionaryRepository?.observeRevision() ?: flowOf(0L)
        val local = siteKey.flatMapLatest { key ->
            val (siteId, language) = key
            val alternate = key.kind?.takeUnless { it == registry.get(siteId)?.descriptor?.primaryKind }
            val positionKey = HomeViewModel.homePositionKey(siteId, language, alternate)
            val reading = combine(history.observeReadingProgressBySite(siteId), followedChapters(key)) { raw, chapters ->
                Triple(raw, raw.latestReadingByWork(), chapters)
            }
            combine(
                if (key.incognito && registry.get(siteId)?.descriptor?.primaryKind == MediaKind.AUDIO) {
                    flowOf(emptyList())
                } else history.observeWatchProgressBySite(siteId),
                reading,
                shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
                if (key.incognito) flowOf(null) else positions.observe(positionKey),
                revision,
            ) { watches, (raw, grouped, updates), watchLater, position, rev ->
                LocalContext(watches, raw, grouped, watchLater, position, rev, key, updates)
            }
        }
        return combine(combine(settings, sites.visibility, ::Pair), local, feed, tutorial, dismissedKeys) {
                (current, policy), localData, network, tutorialVisible, dismissed ->
            build(current, policy, localData, network, tutorialVisible, dismissed)
        }
    }

    private fun followedChapters(key: HomeFeedKey): Flow<List<MediaItem>> {
        val store = subscriptions ?: return flowOf(emptyList())
        if (key.incognito || registry.get(key.siteId)?.seriesSource == null) return flowOf(emptyList())
        return combine(store.observeSeriesFollows(key.siteId), store.observeInboxBySite(key.siteId), ::unreadFollowChapters)
    }

    private fun HomeFeedLoadState.visibleSections(siteId: SiteId, settings: AppSettings): List<FeedSection> {
        val visible = rawSections.mapNotNull { section ->
            if (section.items.isEmpty() && (!section.isRanked || section.subtitle.isBlank())) null
            else section.copy(items = section.items.withLocalizedTags(dictionary, settings.translateTags))
        }
        return settings.sortSectionsByUsage(siteId, visible) { it.id }
    }

    private fun build(
        settings: AppSettings,
        policy: PrivateLibraryVisibility?,
        cachedLocal: LocalContext,
        network: HomeFeedLoadState,
        tutorialVisible: Boolean,
        dismissedKeys: Set<String>,
    ): HomeUiState {
        val siteId = sites.resolve(settings.activeSiteId, policy)
        if (siteId.isGlobal) return HomeUiState(isLoading = false, errorMessage = "当前没有可见站点")
        val plugin = registry.get(siteId)
        val descriptor = plugin?.descriptor
        val supportsLanguage = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val language = if (supportsLanguage) settings.languageFor(siteId) else ComicLanguage.ALL
        val kinds = plugin.homeKinds()
        val kind = cachedLocal.key?.takeIf { it.siteId == siteId }?.kind?.takeIf { it in kinds }
            ?: descriptor?.primaryKind?.takeIf { it in kinds }
        val key = HomeFeedKey(siteId, language, sessionStore.browseEpoch(plugin), registry.version(siteId), settings.isIncognitoForSite(siteId), kind)
        val aligned = network.loadedKey == key && cachedLocal.key == key
        val local = cachedLocal.takeIf { it.key == key } ?: LocalContext()
        val translateTags = settings.translateTags
        val primary = if (aligned) network.rawPrimaryItems.withLocalizedTags(dictionary, translateTags) else emptyList()
        val sections = if (aligned) network.visibleSections(siteId, settings) else emptyList()
        val rawHeroes = if (aligned) network.rawHeroItems.withLocalizedTags(dictionary, translateTags) else emptyList()
        val heroes = if ((kind ?: descriptor?.primaryKind) == MediaKind.VIDEO && rawHeroes.isEmpty()) primary.take(5) else rawHeroes
        val watching = if (descriptor?.primaryKind == MediaKind.AUDIO) {
            local.watchProgress.filter(CompletionPolicy::isWatchResumable).take(12)
        } else continueWatching(local.watchProgress)
        val reading = continueReading(local.readingHistory)
        val readingMarkers = buildMap {
            local.readingProgress.forEach { put(it.mediaId, it.progressFraction) }
            local.readingHistory.forEach { put(it.workId, it.progressFraction) }
        }
        val restored = local.browsePosition?.takeIf { it.throughPage > 1 && it.positionKey !in dismissedKeys }
        return HomeUiState(
            activeSite = descriptor,
            mediaKinds = kinds,
            mediaKind = kind,
            searchKind = kind?.takeIf { it in plugin.searchMediaKinds() },
            homeSession = key.session.toString(),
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
            connectionIssue = aligned && network.connectionIssue,
            paginationErrorMessage = if (aligned) network.paginationErrorMessage else null,
            heroItems = heroes,
            sections = sections,
            primaryItems = primary,
            hasMore = aligned && network.hasMore,
            currentPage = if (aligned) network.currentPage else 1,
            continueWatching = watching,
            followedUpdates = local.updates,
            resumeReading = reading.firstOrNull(),
            continueReading = reading,
            watchProgressMap = local.watchProgress.associate { it.mediaId to it.progressFraction },
            readingProgressMap = readingMarkers,
            watchLaterKeys = local.watchLaterKeys,
            showSiteSwitchTutorial = tutorialVisible,
            showHomeTutorial = !settings.hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE),
            restoredPosition = restored,
            fromCache = aligned && network.fromCache,
            featuredSections = if (aligned) network.featuredSections else emptyList(),
            channelAccess = if (aligned) network.channelAccess else ChannelAccess(),
            primaryFeedRequest = network.paginationBaseRequest.takeIf { aligned && primary.isNotEmpty() },
            isIncognito = settings.isIncognitoForSite(siteId),
        )
    }

    private fun continueWatching(progress: List<WatchProgress>) = progress
        .filter { !it.completed && it.positionMs > 0L }
        .take(12)

    private fun continueReading(progress: List<ReadingProgress>) = progress
        // Completing a chapter in a serial does not complete the work.
        .filter { it.currentPage > 0 && (it.seriesId != null || it.workId != it.mediaId || !it.completed) }
        .sortedByDescending { it.updatedAt }
        .take(HomeViewModel.CONTINUE_READING_LIMIT)

    private data class LocalContext(
        val watchProgress: List<WatchProgress> = emptyList(),
        val readingProgress: List<ReadingProgress> = emptyList(),
        val readingHistory: List<ReadingProgress> = emptyList(),
        val watchLaterKeys: Set<String> = emptySet(),
        val browsePosition: BrowsePosition? = null,
        val dictRevision: Long = 0L,
        val key: HomeFeedKey? = null,
        val updates: List<MediaItem> = emptyList(),
    )
}

internal fun unreadFollowChapters(follows: List<SeriesFollow>, inbox: List<UpdateInboxItem>): List<MediaItem> {
    val active = follows.associateBy { "${it.siteId.value}:${it.seriesId}" }
    return inbox.asSequence()
        .filter { !it.isRead && it.sourceKind == InboxSourceKind.SERIES_FOLLOW && it.item.siteId == active[it.sourceId]?.siteId }
        .sortedByDescending { it.discoveredAt }
        .map { it.item }
        .distinctBy { it.browseKey }
        .take(12)
        .toList()
}
