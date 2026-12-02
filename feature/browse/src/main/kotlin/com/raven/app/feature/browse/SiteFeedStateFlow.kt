package com.raven.app.feature.browse

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class SiteFeedStateFlow(
    private val route: RavenRoute.SiteFeed,
    private val siteId: SiteId?,
    private val plugin: SitePlugin?,
    private val scope: SearchScope,
    private val querySlug: String?,
    private val canSubscribe: Boolean,
    private val supportsLanguage: Boolean,
    private val requests: SiteFeedRequests,
    private val tagDictionary: TagDictionary,
) {
    fun observe(
        settings: Flow<AppSettings>,
        sort: Flow<FeedSort>,
        network: Flow<SiteFeedNetworkState>,
        blockedTerms: BlockedTermsRepository,
        history: HistoryRepository,
        shelves: ShelfRepository,
        subscriptions: SubscriptionRepository,
        cache: MediaTagCacheRepository?,
        dictionary: TagDictionaryRepository?,
    ): Flow<SiteFeedUiState> {
        val subscribed = if (canSubscribe && querySlug != null && siteId != null) {
            subscriptions.observeIsSubscribed(siteId, querySlug, scope)
        } else {
            flowOf(false)
        }
        val tags = siteId?.let { cache?.observeTagsBySite(it) } ?: flowOf(emptyMap())
        val reading = if (siteId != null) {
            history.observeReadingProgressBySite(siteId).map { raw ->
                buildMap {
                    raw.forEach { put(it.mediaId, it.progressFraction) }
                    raw.latestReadingByWork().forEach { put(it.workId, it.progressFraction) }
                }
            }
        } else {
            flowOf(emptyMap())
        }
        val base = combine(
            siteId?.let { blockedTerms.observeEffectiveTermsBySite(it) } ?: flowOf(emptyList()),
            tags,
            siteId?.let { history.observeWatchProgressBySite(it) } ?: flowOf(emptyList()),
            reading,
            shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        ) { blocked, cachedTags, watches, readingMap, watchLater ->
            LocalData(blocked, cachedTags, watches.associate { it.mediaId to it.progressFraction }, readingMap, watchLater)
        }
        val local = combine(base, subscribed, dictionary?.observeRevision() ?: flowOf(0L)) { data, isSubscribed, revision ->
            data.copy(isSubscribed = isSubscribed, dictRevision = revision)
        }
        return combine(settings, sort, local, network, ::build)
    }

    private fun build(settings: AppSettings, sort: FeedSort, local: LocalData, net: SiteFeedNetworkState): SiteFeedUiState {
        val descriptor = plugin?.descriptor
        val blockedEnabled = settings.blockedTermsEnabled
        val language = if (supportsLanguage && siteId != null) settings.languageFor(siteId) else ComicLanguage.ALL
        val baseRequest = requests.build(sort, language, page = 1, cursor = null)
        val availableSorts = plugin?.feedSource?.supportedSorts(baseRequest)
            ?.takeIf { it.isNotEmpty() } ?: descriptor?.feedSorts.orEmpty()
        val matchedSection = descriptor?.sections?.firstOrNull { spec ->
            (!route.section.isNullOrBlank() && spec.id == route.section) ||
                (!route.category.isNullOrBlank() && spec.category == route.category)
        }
        val items = net.rawItems.filter { item ->
            ContentFilter.isAllowed(item, local.blockedTerms, tagDictionary, local.cachedTagsByKey[item.compositeKey].orEmpty(), enabled = blockedEnabled)
        }.withLocalizedTags(tagDictionary, settings.translateTags)
        val title = requests.displayTitle(
            explicitTitle = route.title,
            serverTitle = net.serverTitle,
            sectionTitle = matchedSection?.title,
            translateTags = settings.translateTags,
            siteName = descriptor?.displayName ?: siteId?.value ?: route.siteId,
        )
        val subtitle = buildList {
            descriptor?.shortName?.let { add(it) }
            if (querySlug != null && scope != SearchScope.ALL) add(scope.displayLabel())
        }.joinToString(" · ").ifBlank { null }
        return SiteFeedUiState(
            site = descriptor,
            title = title,
            subtitle = subtitle,
            selectedSort = sort,
            availableSorts = availableSorts,
            comicLanguage = language,
            supportsLanguageFilter = supportsLanguage,
            canSubscribe = canSubscribe,
            isSubscribed = local.isSubscribed,
            effectiveMediaKind = requests.mediaKind ?: matchedSection?.mediaKind ?: descriptor?.primaryKind ?: MediaKind.VIDEO,
            items = items,
            watchProgressMap = local.watchProgressMap,
            readingProgressMap = local.readingProgressMap,
            watchLaterKeys = local.watchLaterKeys,
            isLoading = net.isLoading,
            isRefreshing = net.isRefreshing,
            isLoadingMore = net.isLoadingMore,
            authGateRequired = net.authGateRequired,
            errorMessage = net.errorMessage,
            paginationErrorMessage = net.paginationErrorMessage,
            hasMore = net.hasMore,
            currentPage = net.currentPage,
            filteredOutCount = (net.rawItems.size - items.size).coerceAtLeast(0),
            showLimitedTagBlockNotice = shouldShowLimitedTagBlockNotice(descriptor, blockedEnabled, local.blockedTerms),
        )
    }

    private data class LocalData(
        val blockedTerms: List<String>,
        val cachedTagsByKey: Map<String, List<TagRef>>,
        val watchProgressMap: Map<String, Float>,
        val readingProgressMap: Map<String, Float>,
        val watchLaterKeys: Set<String>,
        val isSubscribed: Boolean = false,
        val dictRevision: Long = 0L,
    )
}
