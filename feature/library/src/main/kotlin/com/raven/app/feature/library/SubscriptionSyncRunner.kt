package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.raven.app.core.database.repository.observeSavedSearches
import com.raven.app.core.database.repository.observeSeriesFollows

/**
 * Reusable bounded-concurrency runner (three concurrent checks) for refreshing [TagSubscription] and
 * [SavedSearch] updates into [SubscriptionRepository], shared by [SubscriptionsViewModel] and
 * `:app` background maintenance workers.
 */
open class SubscriptionSyncRunner(
    internal val subscriptionRepository: SubscriptionRepository,
    internal val preferencesRepository: PreferencesRepository,
    internal val siteRegistry: SiteRegistry,
    internal val dispatchers: AppDispatchers,
    internal val clockMs: () -> Long = System::currentTimeMillis,
    internal val seriesFollowRunner: SeriesFollowSyncRunner = SeriesFollowSyncRunner(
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
        val unreadBySourceKind: Map<InboxSourceKind, Set<String>> = if (forceRefresh) {
            emptyMap()
        } else {
            subscriptionRepository.observeUnreadInbox().first()
                .groupBy({ it.sourceKind }, { it.sourceId })
                .mapValues { (_, ids) -> ids.toHashSet() }
        }
        val unreadTagSources = unreadBySourceKind[InboxSourceKind.TAG_SUBSCRIPTION].orEmpty()
        val unreadSeriesSources = unreadBySourceKind[InboxSourceKind.SERIES_FOLLOW].orEmpty()
        val checks = buildList<Pair<String, suspend () -> SourceCheckOutcome>> {
            allSubs.forEach { sub ->
                val sourceId = subscriptionSourceId(sub)
                add(sourceId to {
                    if (shouldSkipTagSubscription(sub, sourceId in unreadTagSources, clockMs(), forceRefresh)) {
                        SourceCheckOutcome(sourceId = sourceId, skipped = true)
                    } else {
                        checkTag(sub, settings)
                    }
                })
            }
            allSaved.forEach { saved ->
                add(saved.id to {
                    seriesFollowRunner.checks.run(InboxSourceKind.SAVED_SEARCH, saved.id, saved.siteIds) { current ->
                        refreshSavedSearch(saved, settings, current)
                    }
                })
            }
            allSeries.forEach { follow ->
                val inboxSourceId = "${follow.siteId.value}:${follow.seriesId}"
                add(SeriesFollowSyncRunner.sourceId(follow) to {
                    seriesFollowRunner.syncFollow(follow, forceRefresh, inboxSourceId in unreadSeriesSources)
                })
            }
        }
        val outcomes = checks.mapSubscriptionChecks { (sourceId, check) ->
            onSourceStarted(sourceId)
            check().also { onSourceFinished(sourceId, it) }
        }

        SubscriptionSyncSummary(
            totalSources = totalSources,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            baselinedSourceCount = outcomes.count { it.establishedBaseline },
            failedSourceCount = outcomes.count { it.failed },
            skippedSourceCount = outcomes.count { it.skipped },
            incompleteSourceCount = outcomes.count { it.incompleteCatalog },
        )
    }

    suspend fun syncSingleTag(sub: TagSubscription): SourceCheckOutcome = withContext(dispatchers.io) {
        val settings = preferencesRepository.currentSettings()
        checkTag(sub, settings)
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
        val unreadTagSources = if (forceRefresh) {
            emptySet()
        } else {
            subscriptionRepository.observeUnreadInbox().first()
                .asSequence()
                .filter { it.sourceKind == InboxSourceKind.TAG_SUBSCRIPTION }
                .map { it.sourceId }
                .toHashSet()
        }
        val outcomes = subs.mapSubscriptionChecks { sub ->
            val sourceId = subscriptionSourceId(sub)
            onSourceStarted(sourceId)
            val outcome = if (shouldSkipTagSubscription(sub, sourceId in unreadTagSources, clockMs(), forceRefresh)) {
                SourceCheckOutcome(sourceId = sourceId, skipped = true)
            } else {
                checkTag(sub, settings)
            }
            onSourceFinished(sourceId, outcome)
            outcome
        }

        SubscriptionSyncSummary(
            totalSources = subs.size,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            baselinedSourceCount = outcomes.count { it.establishedBaseline },
            failedSourceCount = outcomes.count { it.failed },
            skippedSourceCount = outcomes.count { it.skipped },
            incompleteSourceCount = outcomes.count { it.incompleteCatalog },
        )
    }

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
