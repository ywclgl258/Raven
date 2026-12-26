package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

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
        val translateTagsFlow = settings.map { it.translateTags }.distinctUntilChanged()
        val localizedFeed = flow {
            var lastInput: FeedTranslationInput? = null
            var lastOutput: Triple<List<MediaItem>, List<MediaItem>, List<FeedSection>>? = null
            combine(feed, translateTagsFlow, revision, ::Triple).collect { (network, translateTags, rev) ->
                val input = FeedTranslationInput(
                    loadedKey = network.loadedKey,
                    rawPrimaryItems = network.rawPrimaryItems,
                    rawHeroItems = network.rawHeroItems,
                    rawSections = network.rawSections,
                    translateTags = translateTags,
                    revision = rev,
                )
                val cached = lastOutput
                val previous = lastInput
                val sameContent = previous != null && cached != null &&
                    previous.loadedKey == input.loadedKey &&
                    previous.rawPrimaryItems === input.rawPrimaryItems &&
                    previous.rawHeroItems === input.rawHeroItems &&
                    previous.rawSections === input.rawSections &&
                    previous.translateTags == input.translateTags &&
                    previous.revision == input.revision
                val translated = if (sameContent) {
                    cached
                } else {
                    Triple(
                        network.rawPrimaryItems.withLocalizedTags(dictionary, translateTags),
                        network.rawHeroItems.withLocalizedTags(dictionary, translateTags),
                        network.visibleSections(translateTags),
                    ).also {
                        lastInput = input
                        lastOutput = it
                    }
                }
                emit(LocalizedFeedSnapshot(network, translated.first, translated.second, translated.third))
            }
        }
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
            ) { watches, (raw, grouped, updates), watchLater, position ->
                LocalContext(watches, raw, grouped, watchLater, position, key, updates)
            }
        }
        // A bulk write can hold the library connection long after the site and feed are ready.
        val selection = combine(settings, sites.visibility, siteKey, ::Triple)
        return combine(selection, local.onStart { emit(LocalContext()) }, localizedFeed, tutorial, dismissedKeys) {
                (current, policy, selected), localData, localized, tutorialVisible, dismissed ->
            build(current, policy, selected, localData, localized, tutorialVisible, dismissed)
        }
    }

    private fun followedChapters(key: HomeFeedKey): Flow<List<MediaItem>> {
        val store = subscriptions ?: return flowOf(emptyList())
        if (key.incognito || registry.get(key.siteId)?.seriesSource == null) return flowOf(emptyList())
        return combine(store.observeSeriesFollows(key.siteId), store.observeInboxBySite(key.siteId), ::unreadFollowChapters)
    }

    private fun HomeFeedLoadState.visibleSections(translateTags: Boolean): List<FeedSection> =
        rawSections.mapNotNull { section ->
            if (section.items.isEmpty() && (!section.isRanked || section.subtitle.isBlank())) null
            else section.copy(items = section.items.withLocalizedTags(dictionary, translateTags))
        }

    private fun build(
        settings: AppSettings,
        policy: PrivateLibraryVisibility?,
        selected: HomeFeedKey,
        cachedLocal: LocalContext,
        localized: LocalizedFeedSnapshot,
        tutorialVisible: Boolean,
        dismissedKeys: Set<String>,
    ): HomeUiState {
        val network = localized.network
        val siteId = sites.resolve(settings.activeSiteId, policy)
        if (siteId.isGlobal) return HomeUiState(isLoading = false, errorMessage = "当前没有可见站点")
        val plugin = registry.get(siteId)
        val descriptor = plugin?.descriptor
        val supportsLanguage = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val language = if (supportsLanguage) settings.languageFor(siteId) else ComicLanguage.ALL
        val kinds = plugin.homeKinds()
        val kind = selected.takeIf { it.siteId == siteId }?.kind?.takeIf { it in kinds }
            ?: descriptor?.primaryKind?.takeIf { it in kinds }
        val key = HomeFeedKey(siteId, language, sessionStore.browseEpoch(plugin), registry.version(siteId), settings.isIncognitoForSite(siteId), kind)
        val aligned = network.loadedKey == key && selected == key
        val local = cachedLocal.takeIf { it.key == key } ?: LocalContext()
        val translateTags = settings.translateTags
        val primary = if (aligned) localized.primaryItems else emptyList()
        val sections = if (aligned) settings.sortSectionsByUsage(siteId, localized.sections) { it.id } else emptyList()
        val rawHeroes = if (aligned) localized.heroItems else emptyList()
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
            browsePositionLoaded = local.key == key,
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
        val key: HomeFeedKey? = null,
        val updates: List<MediaItem> = emptyList(),
    )

    private data class FeedTranslationInput(
        val loadedKey: HomeFeedKey?,
        val rawPrimaryItems: List<MediaItem>,
        val rawHeroItems: List<MediaItem>,
        val rawSections: List<FeedSection>,
        val translateTags: Boolean,
        val revision: Long,
    )

    private data class LocalizedFeedSnapshot(
        val network: HomeFeedLoadState,
        val primaryItems: List<MediaItem>,
        val heroItems: List<MediaItem>,
        val sections: List<FeedSection>,
    )
}

internal fun unreadFollowChapters(follows: List<SeriesFollow>, inbox: List<UpdateInboxItem>): List<MediaItem> {
    nativeUnreadChapters(follows, inbox)?.let { return it }
    val active = follows.associateBy { "${it.siteId.value}:${it.seriesId}" }
    return inbox.asSequence()
        .filter { !it.isRead && it.sourceKind == InboxSourceKind.SERIES_FOLLOW && it.item.siteId == active[it.sourceId]?.siteId }
        .sortedByDescending { it.discoveredAt }
        .map { it.item }
        .distinctBy { it.browseKey }
        .take(12)
        .toList()
}

internal fun nativeUnreadChapters(
    follows: List<SeriesFollow>,
    inbox: List<UpdateInboxItem>,
): List<MediaItem>? = RustParsers.request(93, {
    int(follows.size)
    follows.forEach {
        text(it.siteId.value)
        text(it.seriesId)
    }
    int(inbox.size)
    inbox.forEach {
        flag(it.isRead)
        flag(it.sourceKind == InboxSourceKind.SERIES_FOLLOW)
        text(it.sourceId)
        text(it.item.siteId.value)
        text(it.item.browseKey)
        long(it.discoveredAt)
    }
}) {
    indices(inbox.size).also { require(it.size <= 12) }.map { inbox[it].item }
}
