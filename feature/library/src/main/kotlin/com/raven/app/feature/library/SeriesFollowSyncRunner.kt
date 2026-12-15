package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteException
import com.raven.app.core.network.SiteHttpClient
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.database.repository.SeriesSyncOutcome
import com.raven.app.core.database.repository.seriesFollowCreatedAt
import com.raven.app.core.database.repository.syncSeries

/** Aggregated result of one background series-follow catalogue pass. */
data class SeriesFollowSyncSummary(
    val totalSources: Int = 0,
    val newlyDiscoveredCount: Int = 0,
    val failedSourceCount: Int = 0,
    val skippedSourceCount: Int = 0,
    /** Follows whose catalogue came back empty or truncated; their baseline was left untouched. */
    val incompleteSourceCount: Int = 0,
)

/**
 * Bounded-concurrency runner for `series_follows` catalogue checks.
 *
 * At most two catalogue checks run across foreground and background refreshes. Site requests
 * retain the host pacing of [SiteHttpClient], including when a plugin switches mirrors.
 */
class SeriesFollowSyncRunner(
    private val subscriptionRepository: SubscriptionRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val catalogStatus: SeriesCatalogStatus = SeriesCatalogStatus(),
) {
    internal val checks = SubscriptionChecks()
    private val cataloguePermits = Semaphore(2)

    suspend fun syncAll(forceRefresh: Boolean = false): SeriesFollowSyncSummary = withContext(dispatchers.io) {
        val follows = subscriptionRepository.observeSeriesFollows().first()
        val unreadSeriesSourceIds = if (forceRefresh) {
            emptySet()
        } else {
            subscriptionRepository.observeUnreadInbox().first()
                .asSequence()
                .filter { it.sourceKind == InboxSourceKind.SERIES_FOLLOW }
                .map { it.sourceId }
                .toHashSet()
        }
        val outcomes = follows.mapSubscriptionChecks { follow ->
            val inboxSourceId = "${follow.siteId.value}:${follow.seriesId}"
            syncFollow(follow, forceRefresh = forceRefresh, hasUnread = inboxSourceId in unreadSeriesSourceIds)
        }

        SeriesFollowSyncSummary(
            totalSources = follows.size,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            failedSourceCount = outcomes.count { it.failed },
            skippedSourceCount = outcomes.count { it.skipped },
            incompleteSourceCount = outcomes.count { it.incompleteCatalog },
        )
    }

    internal suspend fun syncFollow(
        follow: SeriesFollow,
        forceRefresh: Boolean = false,
        hasUnread: Boolean = false,
    ): SourceCheckOutcome {
        val sid = sourceId(follow)
        val now = clockMs()
        if (shouldSkipSeriesFollow(follow = follow, hasUnread = hasUnread, nowMs = now, forceRefresh = forceRefresh)) {
            return SourceCheckOutcome(sourceId = sid, skipped = true)
        }
        // The generation is part of the key: a check for a cancelled follow must not be shared
        // with (or reported as) the follow a user just re-added.
        return checks.run(InboxSourceKind.SERIES_FOLLOW, "$sid#${follow.createdAt}") {
            cataloguePermits.withPermit { checkFollow(follow, sid) }
        }
    }

    private suspend fun checkFollow(follow: SeriesFollow, sourceId: String): SourceCheckOutcome {
        val sourceKey = seriesFollowSourceKey(follow.siteId.value, follow.seriesId)
        val plugin = siteRegistry.get(follow.siteId)
            ?: return failureOutcome(follow, sourceKey, sourceId)
        val source = plugin.seriesSource
            ?: return failureOutcome(follow, sourceKey, sourceId)
        return try {
            val chapters = source.loadChapters(follow.seriesId)
            // The store re-reads the follow and judges the catalogue against that row inside one
            // transaction, so a chapter read or a cancel/re-follow during the request wins.
            when (val result = subscriptionRepository.syncSeries(follow, chapters)) {
                is SeriesSyncOutcome.Applied -> {
                    catalogStatus.clear(sourceKey, follow.createdAt)
                    SourceCheckOutcome(sourceId = sourceId, newlyDiscovered = result.newlyDiscovered)
                }
                SeriesSyncOutcome.Reordered -> {
                    // Trustworthy list, same chapters in a new order: nothing to write.
                    catalogStatus.clear(sourceKey, follow.createdAt)
                    SourceCheckOutcome(sourceId = sourceId)
                }
                SeriesSyncOutcome.CatalogIncomplete -> {
                    catalogStatus.markIncomplete(sourceKey, follow.createdAt)
                    SourceCheckOutcome(sourceId = sourceId, incompleteCatalog = true)
                }
                SeriesSyncOutcome.Rejected -> {
                    // The follow was removed or re-created while this answer was in flight.
                    catalogStatus.clear(sourceKey, follow.createdAt)
                    SourceCheckOutcome(sourceId = sourceId)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            // A late answer for a follow that was cancelled or re-added must not touch the new
            // follow's mark, summary or inbox.
            if (!isSameGeneration(follow)) return SourceCheckOutcome(sourceId = sourceId)
            // A site that admits its catalogue is incomplete is not a plain failure: keep the
            // baseline and let the next check retry it.
            if (error is SiteException.TruncatedCatalog) {
                catalogStatus.markIncomplete(sourceKey, follow.createdAt)
                return SourceCheckOutcome(sourceId = sourceId, incompleteCatalog = true)
            }
            RavenLog.w(TAG, "Series catalogue check failed (" + error.javaClass.simpleName + ")")
            // Any other failure clears this generation's stale "incomplete" hint: it describes a
            // catalogue problem, not an unknown network state.
            catalogStatus.clear(sourceKey, follow.createdAt)
            SourceCheckOutcome(sourceId = sourceId, failed = true)
        }
    }

    /** A follow that no longer exists with this creation time belongs to another generation. */
    private suspend fun isSameGeneration(follow: SeriesFollow): Boolean =
        subscriptionRepository.seriesFollowCreatedAt(follow.siteId, follow.seriesId) == follow.createdAt

    /**
     * A missing plugin/source fails the generation that asked for it. A late check for a follow that
     * was cancelled or re-added reports nothing: it neither fails the new generation's summary nor
     * clears the hint that generation earned.
     */
    private suspend fun failureOutcome(
        follow: SeriesFollow,
        sourceKey: String,
        sourceId: String,
    ): SourceCheckOutcome {
        if (!isSameGeneration(follow)) return SourceCheckOutcome(sourceId = sourceId)
        catalogStatus.clear(sourceKey, follow.createdAt)
        return SourceCheckOutcome(sourceId = sourceId, failed = true)
    }

    companion object {
        private const val TAG = "SeriesFollowSync"

        internal fun sourceId(follow: SeriesFollow): String =
            "series:${follow.siteId.value}:${follow.seriesId}"

        /**
         * Komikku-style smart skip for background series checks:
         * skips when the series already has unread chapters, looks completed/ended, or is before
         * its predicted [SeriesFollow.nextCheckAfterMs] window. Manual refreshes bypass this.
         */
        internal fun shouldSkipSeriesFollow(
            follow: SeriesFollow,
            hasUnread: Boolean,
            nowMs: Long,
            forceRefresh: Boolean,
        ): Boolean {
            if (forceRefresh) return false
            if (hasUnread) return true
            if (isCompletedSeriesTitle(follow.title)) return true
            val nextAfter = follow.nextCheckAfterMs
            if (nextAfter != null && nowMs < nextAfter) return true
            return false
        }

        private fun isCompletedSeriesTitle(title: String): Boolean {
            val normalized = title.trim().lowercase()
            return normalized.contains("已完结") ||
                normalized.contains("[完结]") ||
                normalized.contains("【完结】") ||
                normalized.contains("(完)") ||
                normalized.contains("（完）") ||
                normalized.contains("[completed]")
        }
    }
}
