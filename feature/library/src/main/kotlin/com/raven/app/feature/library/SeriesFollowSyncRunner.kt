package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.classifySeriesCatalog
import com.raven.app.core.network.SiteHttpClient
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.database.repository.syncSeries
import com.raven.app.core.database.repository.updateSeriesFollowSchedule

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
        return checks.run(InboxSourceKind.SERIES_FOLLOW, sid) {
            cataloguePermits.withPermit { checkFollow(follow, sid) }
        }
    }

    private suspend fun checkFollow(follow: SeriesFollow, sourceId: String): SourceCheckOutcome {
        val plugin = siteRegistry.get(follow.siteId)
            ?: return SourceCheckOutcome(sourceId = sourceId, failed = true)
        val source = plugin.seriesSource
            ?: return SourceCheckOutcome(sourceId = sourceId, failed = true)
        return try {
            val chapters = source.loadChapters(follow.seriesId)
            val sourceKey = seriesFollowSourceKey(follow.siteId.value, follow.seriesId)
            // An empty or truncated catalogue is never a "no updates" answer: keep the baseline,
            // the seen chapter IDs and the reading progress intact and retry on the next check.
            when (classifySeriesCatalog(follow.seenChapterIds, chapters)) {
                SeriesCatalogIntegrity.EMPTY, SeriesCatalogIntegrity.TRUNCATED -> {
                    catalogStatus.markIncomplete(sourceKey, follow.createdAt)
                    return SourceCheckOutcome(sourceId = sourceId, incompleteCatalog = true)
                }
                SeriesCatalogIntegrity.REORDERED -> {
                    // Same chapters in a new order: the catalogue is trustworthy, but nothing
                    // changed, so the sync baseline (lastCheckedAt/nextCheck) is not advanced.
                    catalogStatus.clear(sourceKey, follow.createdAt)
                    return SourceCheckOutcome(sourceId = sourceId)
                }
                SeriesCatalogIntegrity.COMPLETE -> Unit
            }
            val discovered = subscriptionRepository.syncSeries(follow, chapters)
            val now = clockMs()
            val (nextAvg, nextAfter) = computeSmartUpdateSchedule(
                previousLastCheckedAt = follow.lastCheckedAt,
                previousAvgIntervalMs = follow.avgUpdateIntervalMs,
                discoveredCount = discovered,
                nowMs = now,
            )
            subscriptionRepository.updateSeriesFollowSchedule(
                siteId = follow.siteId,
                seriesId = follow.seriesId,
                lastCheckedAt = now,
                avgUpdateIntervalMs = nextAvg,
                nextCheckAfterMs = nextAfter,
            )
            // Clear only once the baseline really advanced, so a schedule write failure keeps
            // showing "本次目录不完整" instead of hiding a follow that never got re-based.
            catalogStatus.clear(sourceKey, follow.createdAt)
            SourceCheckOutcome(
                sourceId = sourceId,
                newlyDiscovered = discovered,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            RavenLog.w(TAG, "Series catalogue check failed (" + error.javaClass.simpleName + ")")
            SourceCheckOutcome(sourceId = sourceId, failed = true)
        }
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
