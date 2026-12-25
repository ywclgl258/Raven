package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.latestReadingByWork
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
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
    private val sessionStore: SiteSessionStore?,
) {
    fun observe(
        settings: Flow<AppSettings>,
        key: Flow<SiteFeedKey>,
        network: Flow<SiteFeedNetworkState>,
        history: HistoryRepository,
        shelves: ShelfRepository,
        subscriptions: SubscriptionRepository,
        dictionary: TagDictionaryRepository?,
    ): Flow<SiteFeedUiState> {
        val subscribed = if (canSubscribe && querySlug != null && siteId != null) {
            subscriptions.observeIsSubscribed(siteId, querySlug, scope)
        } else {
            flowOf(false)
        }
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
        val local = combine(
            siteId?.let { history.observeWatchProgressBySite(it) } ?: flowOf(emptyList()),
            reading,
            shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
            subscribed,
            dictionary?.observeRevision() ?: flowOf(0L),
        ) { watches, readingMap, watchLater, isSubscribed, revision ->
            LocalData(watches.associate { it.mediaId to it.progressFraction }, readingMap, watchLater, isSubscribed, revision)
        }
        return combine(settings, key, local, network, ::build)
    }

    private fun build(settings: AppSettings, key: SiteFeedKey, local: LocalData, network: SiteFeedNetworkState): SiteFeedUiState {
        val (sort, language) = key
        val aligned = network.loadedKey == key && key.authEpoch == sessionStore.browseEpoch(plugin)
        val net = if (aligned) network else SiteFeedNetworkState()
        val descriptor = plugin?.descriptor
        val baseRequest = requests.build(sort, language, page = 1, cursor = null, override = key.sectionOverride)
        val availableSorts = if (requests.folder) listOf(sort) else plugin?.feedSource?.supportedSorts(baseRequest)
            ?.takeIf { it.isNotEmpty() } ?: descriptor?.feedSorts.orEmpty()
        val matchedSection = requests.resolveSection(key.sectionOverride, sort)
        val items = net.rawItems.withLocalizedTags(tagDictionary, settings.translateTags)
        val title = requests.displayTitle(
            explicitTitle = if (key.sectionOverride == null) route.title else matchedSection?.title,
            serverTitle = net.serverTitle,
            sectionTitle = matchedSection?.title,
            translateTags = settings.translateTags,
            siteName = descriptor?.displayName ?: siteId?.value ?: route.siteId,
        )
        val subtitle = buildList {
            descriptor?.takeUnless { title == it.displayName || title == it.shortName }?.let { add(it.shortName) }
            if (querySlug != null && scope != SearchScope.ALL) add(scope.displayLabel())
            matchedSection?.takeIf { it.accountList != null }?.groupTitle?.let { add(it) }
            net.serverTitle?.takeIf {
                it.isNotBlank() && it != title && it != matchedSection?.title && it != querySlug
            }?.let { add(it) }
        }.joinToString(" · ").ifBlank { null }
        return SiteFeedUiState(
            site = descriptor,
            title = title,
            subtitle = subtitle,
            refinements = requests.refinements,
            selectedSection = matchedSection?.id,
            tabs = requests.tabs,
            sortIndependent = requests.sortIndependent,
            selectedSort = sort,
            availableSorts = availableSorts,
            comicLanguage = language,
            supportsLanguageFilter = supportsLanguage,
            canSubscribe = canSubscribe,
            isSubscribed = local.isSubscribed,
            crossSiteSearchQuery = resolveSiteFeedCrossSiteQuery(scope, querySlug, route.title),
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
            connectionIssue = net.connectionIssue,
            paginationErrorMessage = net.paginationErrorMessage,
            hasMore = net.hasMore,
            currentPage = net.currentPage,
            isIncognito = settings.isIncognitoForSite(siteId),
            privateFeedEpoch = key.authEpoch.takeIf { requests.requiresAuth && items.isNotEmpty() },
            watchLaterFeed = sessionStore.watchLaterFeed(
                plugin, matchedSection, key.authEpoch,
                visibleItems = items.size,
                empty = !net.isLoading && !net.authGateRequired && net.errorMessage == null &&
                    isEmptyAccountList(items.size, net.currentPage, net.hasMore, route.includeTags.isNotEmpty() || querySlug != null),
            ),
        )
    }

    private data class LocalData(
        val watchProgressMap: Map<String, Float>,
        val readingProgressMap: Map<String, Float>,
        val watchLaterKeys: Set<String>,
        val isSubscribed: Boolean = false,
        val dictRevision: Long = 0L,
    )
}

internal fun resolveSiteFeedCrossSiteQuery(
    scope: SearchScope,
    querySlug: String?,
    explicitTitle: String?,
): String? {
    val slug = querySlug?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (scope == SearchScope.AUTHOR) {
        return explicitTitle?.trim()?.takeIf { it.isNotEmpty() } ?: slug
    }
    return slug
}
