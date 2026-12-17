package com.raven.app.feature.library

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.computeSmartUpdateSchedule
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.raven.app.core.database.repository.recordSavedSearchResults

internal suspend fun SubscriptionSyncRunner.checkTag(
    sub: TagSubscription,
    settings: AppSettings,
): SourceCheckOutcome = seriesFollowRunner.checks.run(
    InboxSourceKind.TAG_SUBSCRIPTION,
    SubscriptionSyncRunner.subscriptionSourceId(sub),
) {
    refreshTagSubscription(sub, settings)
}

internal suspend fun SubscriptionSyncRunner.refreshTagSubscription(
    sub: TagSubscription,
    settings: AppSettings,
): SourceCheckOutcome {
    val sourceId = SubscriptionSyncRunner.subscriptionSourceId(sub)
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

        val items = fetchTagItems(plugin, sub, settings)
        val now = clockMs()

        if (isBaseline) {
            val baselineEntries = items
                .filter { it.compositeKey !in knownKeys }
                .mapIndexed { idx, media ->
                UpdateInboxItem(
                    id = SubscriptionSyncRunner.inboxEntryId(InboxSourceKind.TAG_SUBSCRIPTION, sourceId, media.compositeKey),
                    sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                    sourceId = sourceId,
                    sourceLabel = subscriptionDisplayLabel(sub),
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
            val newlyFound = items.filter { it.compositeKey !in knownKeys }
            if (newlyFound.isNotEmpty()) {
                val entries = newlyFound.mapIndexed { idx, media ->
                    UpdateInboxItem(
                        id = SubscriptionSyncRunner.inboxEntryId(InboxSourceKind.TAG_SUBSCRIPTION, sourceId, media.compositeKey),
                        sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                        sourceId = sourceId,
                        sourceLabel = subscriptionDisplayLabel(sub),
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

internal suspend fun SubscriptionSyncRunner.refreshSavedSearch(
    saved: SavedSearch,
    settings: AppSettings,
): SourceCheckOutcome {
    val sourceId = saved.id
    return try {
        val queryTerms = parseSearchTagExclusions(saved.query)
        val singlePlugin = saved.siteIds.singleOrNull()?.let(siteRegistry::get)
        val hasExclusions = saved.filters.excludeTags.isNotEmpty() || queryTerms.excludeTags.isNotEmpty()
        val nativeSearch = singlePlugin?.searchSource?.takeIf { hasExclusions && it.supportsExcludeTags(saved.scope) }
        val filters = when {
            nativeSearch == null && saved.filters.excludeTags.isNotEmpty() ->
                saved.filters.copy(excludeTags = emptyList())
            nativeSearch != null && queryTerms.excludeTags.isNotEmpty() ->
                saved.filters.copy(excludeTags = (saved.filters.excludeTags + queryTerms.excludeTags).distinct())
            else -> saved.filters
        }
        val query = queryTerms.query.takeIf(String::isNotBlank)
        if (nativeSearch == null && query == null && filters.isEmpty && (hasExclusions || saved.query.isNotBlank())) {
            return SourceCheckOutcome(sourceId = sourceId, skipped = true)
        }
        val collected = linkedMapOf<String, MediaItem>()
        val succeeded = mutableSetOf<SiteId>()
        for (siteId in saved.siteIds) {
            val plugin = singlePlugin ?: siteRegistry.get(siteId) ?: continue
            try {
                val request = FeedRequest(
                    siteId = siteId,
                    query = query,
                    scope = saved.scope,
                    mediaKind = saved.mediaKind,
                    sort = saved.sort,
                    language = saved.filters.siteLanguages[siteId]
                        ?: saved.language.takeUnless { it == ComicLanguage.ALL }
                        ?: settings.languageFor(siteId),
                    advancedFilters = filters,
                    page = 1,
                )
                val search = nativeSearch ?: plugin.searchSource?.takeIf { !filters.isEmpty }
                val items = search?.search(request)?.items ?: executePluginQuery(plugin, request)
                succeeded += siteId
                for (media in items) {
                    collected.putIfAbsent(media.compositeKey, media)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                RavenLog.w("SubscriptionSync", "Saved search failed for one site (${error.javaClass.simpleName})")
            }
        }

        if (succeeded.isEmpty()) {
            return SourceCheckOutcome(sourceId = sourceId, failed = true)
        }

        val (newCount, established) = subscriptionRepository.recordSavedSearchResults(
            saved, succeeded, collected.values.toList(), clockMs(),
        )
        SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = newCount, establishedBaseline = established)
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        SourceCheckOutcome(sourceId = sourceId, failed = true)
    }
}

internal suspend fun SubscriptionSyncRunner.fetchTagItems(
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

internal suspend fun SubscriptionSyncRunner.executePluginQuery(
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
