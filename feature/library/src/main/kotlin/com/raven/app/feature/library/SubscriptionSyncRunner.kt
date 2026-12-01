package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Result summary of checking a single tag subscription or saved search source.
 */
data class SourceCheckOutcome(
    val sourceId: String = "",
    val newlyDiscovered: Int = 0,
    val establishedBaseline: Boolean = false,
    val failed: Boolean = false,
    val skipped: Boolean = false,
)

/**
 * Aggregated result of a full subscription + saved-search refresh pass.
 */
data class SubscriptionSyncSummary(
    val totalSources: Int = 0,
    val newlyDiscoveredCount: Int = 0,
    val baselinedSourceCount: Int = 0,
    val failedSourceCount: Int = 0,
    val skippedSourceCount: Int = 0,
) {
    fun toStatusMessage(): String = buildString {
        val checkedSources = (totalSources - skippedSourceCount).coerceAtLeast(0)
        when {
            totalSources == 0 -> return "暂无可检查的订阅或追更作品"
            checkedSources == 0 && skippedSourceCount > 0 ->
                return "所有 $skippedSourceCount 个来源均未到预测更新窗口，已智能跳过"
            failedSourceCount == checkedSources && checkedSources > 0 ->
                return "检查失败，$failedSourceCount 个来源均未更新，请稍后重试"
            newlyDiscoveredCount > 0 -> append("发现 $newlyDiscoveredCount 条新内容")
            baselinedSourceCount > 0 -> append("已为 $baselinedSourceCount 个来源建立首次基线")
            else -> append("检查完成，暂无新内容")
        }
        if (newlyDiscoveredCount > 0 && baselinedSourceCount > 0) {
            append("，另有 $baselinedSourceCount 个来源建立基线")
        }
        if (skippedSourceCount > 0) {
            append("（智能跳过 $skippedSourceCount 个未到窗口期来源）")
        }
        if (failedSourceCount > 0) {
            append("（$failedSourceCount 个来源刷新失败）")
        }
    }
}

private const val SMART_MIN_CHECK_INTERVAL_MS: Long = 6L * 3_600_000L
private const val SMART_DEFAULT_CHECK_INTERVAL_MS: Long = 12L * 3_600_000L
private const val SMART_MAX_CHECK_INTERVAL_MS: Long = 14L * 86_400_000L

/**
 * Komikku-style adaptive update cadence estimator.
 *
 * Returns `(nextAvgUpdateIntervalMs, nextCheckAfterMs)`:
 * - When new content is discovered, blends the observed interval into an exponential moving average
 *   and schedules the next background check slightly early (85% of the average interval).
 * - When no new content is found, gently backs off up to [SMART_MAX_CHECK_INTERVAL_MS] to avoid
 *   unnecessary polling and 429 rate-limiting across 25 sites.
 */
internal fun computeSmartUpdateSchedule(
    previousLastCheckedAt: Long?,
    previousAvgIntervalMs: Long?,
    discoveredCount: Int,
    nowMs: Long,
): Pair<Long?, Long> {
    if (discoveredCount > 0) {
        val observed = if (previousLastCheckedAt != null && nowMs > previousLastCheckedAt) {
            (nowMs - previousLastCheckedAt).coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        } else {
            previousAvgIntervalMs?.coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
                ?: SMART_DEFAULT_CHECK_INTERVAL_MS
        }
        val nextAvg = if (previousAvgIntervalMs != null && previousAvgIntervalMs > 0L) {
            ((previousAvgIntervalMs * 2L + observed) / 3L)
                .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        } else {
            observed
        }
        val nextDelay = ((nextAvg * 85L) / 100L)
            .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        return nextAvg to (nowMs + nextDelay)
    }

    val baseInterval = previousAvgIntervalMs
        ?.takeIf { it > 0L }
        ?.coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        ?: SMART_DEFAULT_CHECK_INTERVAL_MS
    val backedOff = ((baseInterval * 125L) / 100L)
        .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
    return previousAvgIntervalMs to (nowMs + backedOff)
}

internal fun shouldSkipTagSubscription(
    sub: TagSubscription,
    hasUnread: Boolean,
    nowMs: Long,
    forceRefresh: Boolean,
): Boolean {
    if (forceRefresh) return false
    // Never skip a brand-new subscription that has not established its persistent baseline yet.
    if (sub.lastCheckedAt == null) return false
    if (hasUnread) return true
    val nextAfter = sub.nextCheckAfterMs
    if (nextAfter != null && nowMs < nextAfter) return true
    return false
}

/**
 * Reusable bounded-concurrency runner (`Semaphore(3)`) for refreshing [TagSubscription] and
 * [SavedSearch] updates into [SubscriptionRepository], shared by [SubscriptionsViewModel] and
 * `:app` background maintenance workers.
 */
open class SubscriptionSyncRunner(
    private val subscriptionRepository: SubscriptionRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val preferencesRepository: PreferencesRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val seriesFollowRunner: SeriesFollowSyncRunner = SeriesFollowSyncRunner(
        subscriptionRepository = subscriptionRepository,
        siteRegistry = siteRegistry,
        dispatchers = dispatchers,
        clockMs = clockMs,
    ),
) {
    /** Retained for backward-compatible callers; baselines are now persisted via `lastCheckedAt`. */
    fun clearSourceBaseline(@Suppress("UNUSED_PARAMETER") sourceId: String) = Unit

    open suspend fun syncAll(
        includeTags: Boolean = true,
        includeSavedSearches: Boolean = true,
        includeSeries: Boolean = false,
        siteFilter: SiteId? = null,
        onSourceStarted: (String) -> Unit = {},
        onSourceFinished: (String, SourceCheckOutcome) -> Unit = { _, _ -> },
        forceRefresh: Boolean = false,
    ): SubscriptionSyncSummary = withContext(dispatchers.io) {
        val allSubs = if (includeTags) {
            subscriptionRepository.observeAllSubscriptions().first()
                .filter { siteFilter == null || it.siteId == siteFilter }
        } else {
            emptyList()
        }
        val allSaved = if (includeSavedSearches) {
            subscriptionRepository.observeSavedSearches().first()
                .filter { search -> siteFilter == null || siteFilter in search.siteIds }
        } else {
            emptyList()
        }

        val allSeries = if (includeSeries) {
            subscriptionRepository.observeSeriesFollows().first()
                .filter { siteFilter == null || it.siteId == siteFilter }
        } else {
            emptyList()
        }
        val totalSources = allSubs.size + allSaved.size + allSeries.size
        if (totalSources == 0) {
            return@withContext SubscriptionSyncSummary()
        }

        val settings = preferencesRepository.currentSettings()
        val blockedBySite = blockedTermsRepository.observeAllGrouped().first()
        val cachedTags = mediaTagCacheRepository?.observeAllTags()?.first().orEmpty()
        val unreadBySourceKind: Map<InboxSourceKind, Set<String>> = if (forceRefresh) {
            emptyMap()
        } else {
            subscriptionRepository.observeUnreadInbox().first()
                .groupBy({ it.sourceKind }, { it.sourceId })
                .mapValues { (_, ids) -> ids.toHashSet() }
        }
        val unreadTagSources = unreadBySourceKind[InboxSourceKind.TAG_SUBSCRIPTION].orEmpty()
        val unreadSeriesSources = unreadBySourceKind[InboxSourceKind.SERIES_FOLLOW].orEmpty()
        val semaphore = Semaphore(MAX_CONCURRENT_CHECKS)

        val outcomes = coroutineScope {
            val tagJobs = allSubs.map { sub ->
                val sourceId = subscriptionSourceId(sub)
                val hasUnread = sourceId in unreadTagSources
                async(dispatchers.io) {
                    semaphore.withPermit {
                        onSourceStarted(sourceId)
                        val outcome = if (shouldSkipTagSubscription(sub, hasUnread, clockMs(), forceRefresh)) {
                            SourceCheckOutcome(sourceId = sourceId, skipped = true)
                        } else {
                            refreshTagSubscription(sub, settings, blockedBySite, cachedTags)
                        }
                        onSourceFinished(sourceId, outcome)
                        outcome
                    }
                }
            }
            val savedJobs = allSaved.map { saved ->
                val sourceId = saved.id
                async(dispatchers.io) {
                    semaphore.withPermit {
                        onSourceStarted(sourceId)
                        val outcome = refreshSavedSearch(saved, settings, blockedBySite, cachedTags)
                        onSourceFinished(sourceId, outcome)
                        outcome
                    }
                }
            }
            val seriesJobs = allSeries.map { follow ->
                val sourceId = SeriesFollowSyncRunner.sourceId(follow)
                val inboxSourceId = "${follow.siteId.value}:${follow.seriesId}"
                val hasUnread = inboxSourceId in unreadSeriesSources
                async(dispatchers.io) {
                    semaphore.withPermit {
                        onSourceStarted(sourceId)
                        val outcome = seriesFollowRunner.syncFollow(
                            follow = follow,
                            forceRefresh = forceRefresh,
                            hasUnread = hasUnread,
                        )
                        onSourceFinished(sourceId, outcome)
                        outcome
                    }
                }
            }
            (tagJobs + savedJobs + seriesJobs).awaitAll()
        }

        SubscriptionSyncSummary(
            totalSources = totalSources,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            baselinedSourceCount = outcomes.count { it.establishedBaseline },
            failedSourceCount = outcomes.count { it.failed },
            skippedSourceCount = outcomes.count { it.skipped },
        )
    }

    suspend fun syncSingleTag(sub: TagSubscription): SourceCheckOutcome = withContext(dispatchers.io) {
        val settings = preferencesRepository.currentSettings()
        val blockedBySite = blockedTermsRepository.observeAllGrouped().first()
        val cachedTags = mediaTagCacheRepository?.observeAllTags()?.first().orEmpty()
        refreshTagSubscription(sub, settings, blockedBySite, cachedTags)
    }

    /**
     * Checks a specific logical subscription group (multiple per-site rows sharing slug + scope)
     * with the same bounded concurrency and persisted baseline state as [syncAll].
     */
    suspend fun syncTags(
        subs: List<TagSubscription>,
        onSourceStarted: (String) -> Unit = {},
        onSourceFinished: (String, SourceCheckOutcome) -> Unit = { _, _ -> },
        forceRefresh: Boolean = true,
    ): SubscriptionSyncSummary = withContext(dispatchers.io) {
        if (subs.isEmpty()) return@withContext SubscriptionSyncSummary()

        val settings = preferencesRepository.currentSettings()
        val blockedBySite = blockedTermsRepository.observeAllGrouped().first()
        val cachedTags = mediaTagCacheRepository?.observeAllTags()?.first().orEmpty()
        val unreadTagSources = if (forceRefresh) {
            emptySet()
        } else {
            subscriptionRepository.observeUnreadInbox().first()
                .asSequence()
                .filter { it.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION }
                .map { it.sourceId }
                .toHashSet()
        }
        val semaphore = Semaphore(MAX_CONCURRENT_CHECKS)

        val outcomes = coroutineScope {
            subs.map { sub ->
                val sourceId = subscriptionSourceId(sub)
                async(dispatchers.io) {
                    semaphore.withPermit {
                        onSourceStarted(sourceId)
                        val outcome = if (shouldSkipTagSubscription(sub, sourceId in unreadTagSources, clockMs(), forceRefresh)) {
                            SourceCheckOutcome(sourceId = sourceId, skipped = true)
                        } else {
                            refreshTagSubscription(sub, settings, blockedBySite, cachedTags)
                        }
                        onSourceFinished(sourceId, outcome)
                        outcome
                    }
                }
            }.awaitAll()
        }

        SubscriptionSyncSummary(
            totalSources = subs.size,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            baselinedSourceCount = outcomes.count { it.establishedBaseline },
            failedSourceCount = outcomes.count { it.failed },
            skippedSourceCount = outcomes.count { it.skipped },
        )
    }

    private suspend fun refreshTagSubscription(
        sub: TagSubscription,
        settings: AppSettings,
        blockedBySite: Map<SiteId, List<String>>,
        cachedTagsByKey: Map<String, List<TagRef>>,
    ): SourceCheckOutcome {
        val sourceId = subscriptionSourceId(sub)
        val plugin = siteRegistry.get(sub.siteId) ?: return SourceCheckOutcome(sourceId = sourceId, failed = true)
        return try {
            val existing = subscriptionRepository
                .observeInboxBySource(InboxSourceKind.TAG_SUBSCRIPTION, sourceId)
                .first()
            val dismissedKeys = subscriptionRepository.dismissedInboxKeys(InboxSourceKind.TAG_SUBSCRIPTION, sourceId)
            // Persistent baseline check: once lastCheckedAt is recorded, empty initial responses survive restarts.
            val isBaseline = sub.lastCheckedAt == null && existing.isEmpty() && dismissedKeys.isEmpty()
            val knownKeys = existing.mapTo(mutableSetOf()) { it.item.compositeKey }
            // Items the user removed stay gone; without this the next sync re-reports them as new.
            knownKeys += dismissedKeys

            val rawItems = fetchTagItems(plugin, sub, settings)
            val allowed = filterBlocked(rawItems, blockedBySite, cachedTagsByKey)
            val now = clockMs()

            if (isBaseline) {
                val baselineEntries = allowed
                    .filter { it.compositeKey !in knownKeys }
                    .mapIndexed { idx, media ->
                    UpdateInboxItem(
                        id = inboxEntryId(InboxSourceKind.TAG_SUBSCRIPTION, sourceId, media.compositeKey),
                        sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                        sourceId = sourceId,
                        sourceLabel = sub.label,
                        item = media,
                        discoveredAt = (now - idx).coerceAtLeast(0L),
                        isRead = true,
                    )
                }
                if (baselineEntries.isNotEmpty()) {
                    subscriptionRepository.upsertInboxItems(baselineEntries)
                }
                val (nextAvg, nextAfter) = computeSmartUpdateSchedule(
                    previousLastCheckedAt = null,
                    previousAvgIntervalMs = sub.avgUpdateIntervalMs,
                    discoveredCount = 0,
                    nowMs = now,
                )
                subscriptionRepository.updateTagSubscriptionSchedule(
                    siteId = sub.siteId,
                    slug = sub.slug,
                    scope = sub.scope,
                    lastCheckedAt = now,
                    avgUpdateIntervalMs = nextAvg,
                    nextCheckAfterMs = nextAfter,
                )
                SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = 0, establishedBaseline = true)
            } else {
                val newlyFound = allowed.filter { it.compositeKey !in knownKeys }
                if (newlyFound.isNotEmpty()) {
                    val entries = newlyFound.mapIndexed { idx, media ->
                        UpdateInboxItem(
                            id = inboxEntryId(InboxSourceKind.TAG_SUBSCRIPTION, sourceId, media.compositeKey),
                            sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                            sourceId = sourceId,
                            sourceLabel = sub.label,
                            item = media,
                            discoveredAt = (now - idx).coerceAtLeast(0L),
                            isRead = false,
                        )
                    }
                    subscriptionRepository.upsertInboxItems(entries)
                }
                val (nextAvg, nextAfter) = computeSmartUpdateSchedule(
                    previousLastCheckedAt = sub.lastCheckedAt,
                    previousAvgIntervalMs = sub.avgUpdateIntervalMs,
                    discoveredCount = newlyFound.size,
                    nowMs = now,
                )
                subscriptionRepository.updateTagSubscriptionSchedule(
                    siteId = sub.siteId,
                    slug = sub.slug,
                    scope = sub.scope,
                    lastCheckedAt = now,
                    avgUpdateIntervalMs = nextAvg,
                    nextCheckAfterMs = nextAfter,
                )
                SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = newlyFound.size)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            SourceCheckOutcome(sourceId = sourceId, failed = true)
        }
    }

    private suspend fun refreshSavedSearch(
        saved: SavedSearch,
        settings: AppSettings,
        blockedBySite: Map<SiteId, List<String>>,
        cachedTagsByKey: Map<String, List<TagRef>>,
    ): SourceCheckOutcome {
        val sourceId = saved.id
        return try {
            val existing = subscriptionRepository
                .observeInboxBySource(InboxSourceKind.SAVED_SEARCH, sourceId)
                .first()
            val dismissedKeys = subscriptionRepository.dismissedInboxKeys(InboxSourceKind.SAVED_SEARCH, sourceId)
            val isBaseline = saved.lastCheckedAt == null &&
                existing.isEmpty() &&
                dismissedKeys.isEmpty()
            val knownKeys = existing.mapTo(mutableSetOf()) { it.item.compositeKey }
            knownKeys += dismissedKeys

            val collected = linkedMapOf<String, MediaItem>()
            var anySucceeded = false

            for (siteId in saved.siteIds) {
                val plugin = siteRegistry.get(siteId) ?: continue
                try {
                    val request = FeedRequest(
                        siteId = siteId,
                        query = saved.query.takeIf { it.isNotBlank() },
                        scope = saved.scope,
                        mediaKind = saved.mediaKind,
                        sort = saved.sort,
                        language = saved.filters.siteLanguages[siteId]
                            ?: saved.language.takeUnless { it == ComicLanguage.ALL }
                            ?: settings.languageFor(siteId),
                        advancedFilters = saved.filters,
                        page = 1,
                    )
                    val items = executePluginQuery(plugin, request)
                    anySucceeded = true
                    for (media in items) {
                        collected.putIfAbsent(media.compositeKey, media)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: Exception) {
                    RavenLog.w("SubscriptionSync", "Saved search failed for one site (${error.javaClass.simpleName})")
                }
            }

            if (!anySucceeded) {
                return SourceCheckOutcome(sourceId = sourceId, failed = true)
            }

            val allowed = filterBlocked(collected.values.toList(), blockedBySite, cachedTagsByKey)
            val now = clockMs()

            if (isBaseline) {
                val baselineEntries = allowed
                    .filter { it.compositeKey !in knownKeys }
                    .mapIndexed { idx, media ->
                    UpdateInboxItem(
                        id = inboxEntryId(InboxSourceKind.SAVED_SEARCH, sourceId, media.compositeKey),
                        sourceKind = InboxSourceKind.SAVED_SEARCH,
                        sourceId = sourceId,
                        sourceLabel = saved.name,
                        item = media,
                        discoveredAt = (now - idx).coerceAtLeast(0L),
                        isRead = true,
                    )
                }
                if (baselineEntries.isNotEmpty()) {
                    subscriptionRepository.upsertInboxItems(baselineEntries)
                }
                subscriptionRepository.updateLastCheckedAt(saved.id, now)
                SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = 0, establishedBaseline = true)
            } else {
                val newlyFound = allowed.filter { it.compositeKey !in knownKeys }
                if (newlyFound.isNotEmpty()) {
                    val entries = newlyFound.mapIndexed { idx, media ->
                        UpdateInboxItem(
                            id = inboxEntryId(InboxSourceKind.SAVED_SEARCH, sourceId, media.compositeKey),
                            sourceKind = InboxSourceKind.SAVED_SEARCH,
                            sourceId = sourceId,
                            sourceLabel = saved.name,
                            item = media,
                            discoveredAt = (now - idx).coerceAtLeast(0L),
                            isRead = false,
                        )
                    }
                    subscriptionRepository.upsertInboxItems(entries)
                }
                subscriptionRepository.updateLastCheckedAt(saved.id, now)
                SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = newlyFound.size)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            SourceCheckOutcome(sourceId = sourceId, failed = true)
        }
    }

    private suspend fun fetchTagItems(
        plugin: SitePlugin,
        sub: TagSubscription,
        settings: AppSettings,
    ): List<MediaItem> {
        val resolvedFeed = plugin.linkResolver
            ?.takeIf { sub.url.isNotBlank() && it.canHandle(sub.url) }
            ?.resolve(sub.url) as? ResolvedLink.Feed
        val request = resolvedFeed?.request ?: FeedRequest(
            siteId = sub.siteId,
            query = sub.slug,
            scope = sub.scope,
            sort = FeedSort.NEWEST,
            language = settings.languageFor(sub.siteId),
            page = 1,
        )
        return executePluginQuery(plugin, request)
    }

    private suspend fun executePluginQuery(
        plugin: SitePlugin,
        request: FeedRequest,
    ): List<MediaItem> {
        val page = when {
            !request.query.isNullOrBlank() && plugin.searchSource != null ->
                requireNotNull(plugin.searchSource).search(request)
            plugin.feedSource != null ->
                requireNotNull(plugin.feedSource).loadFeed(request)
            plugin.searchSource != null ->
                requireNotNull(plugin.searchSource).search(request)
            else -> return emptyList()
        }
        return page.items.distinctBy { it.compositeKey }
    }

    private fun filterBlocked(
        items: List<MediaItem>,
        blockedBySite: Map<SiteId, List<String>>,
        cachedTagsByKey: Map<String, List<TagRef>>,
    ): List<MediaItem> = ContentFilter.filterAllowed(
        items = items,
        blockedTermsBySite = blockedBySite,
        tagDictionary = tagDictionary,
        extraTagsByMediaKey = cachedTagsByKey,
    )

    companion object {
        const val MAX_CONCURRENT_CHECKS: Int = 3

        fun subscriptionSourceId(sub: TagSubscription): String =
            "${sub.siteId.value}:${sub.scope.name}:${sub.slug}"

        fun inboxEntryId(
            sourceKind: InboxSourceKind,
            sourceId: String,
            itemCompositeKey: String,
        ): String = "${sourceKind.name}:$sourceId:$itemCompositeKey"
    }
}
