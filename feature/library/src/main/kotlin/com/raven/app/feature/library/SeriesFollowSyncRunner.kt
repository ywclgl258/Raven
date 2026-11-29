package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.network.SiteHttpClient
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Aggregated result of one background series-follow catalogue pass. */
data class SeriesFollowSyncSummary(
    val totalSources: Int = 0,
    val newlyDiscoveredCount: Int = 0,
    val failedSourceCount: Int = 0,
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
) {
    private val cataloguePermits = Semaphore(2)

    suspend fun syncAll(): SeriesFollowSyncSummary = withContext(dispatchers.io) {
        val follows = subscriptionRepository.observeSeriesFollows().first()
        val outcomes = coroutineScope {
            follows.map { follow -> async { syncFollow(follow) } }.awaitAll()
        }

        SeriesFollowSyncSummary(
            totalSources = follows.size,
            newlyDiscoveredCount = outcomes.sumOf { it.newlyDiscovered },
            failedSourceCount = outcomes.count { it.failed },
        )
    }

    internal suspend fun syncFollow(follow: SeriesFollow): SourceCheckOutcome =
        cataloguePermits.withPermit { checkFollow(follow, sourceId(follow)) }

    private suspend fun checkFollow(follow: SeriesFollow, sourceId: String): SourceCheckOutcome {
        val plugin = siteRegistry.get(follow.siteId)
            ?: return SourceCheckOutcome(sourceId = sourceId, failed = true)
        val source = plugin.seriesSource
            ?: return SourceCheckOutcome(sourceId = sourceId, failed = true)
        return try {
            val chapters = source.loadChapters(follow.seriesId)
            SourceCheckOutcome(
                sourceId = sourceId,
                newlyDiscovered = subscriptionRepository.syncSeries(follow, chapters),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            SourceCheckOutcome(sourceId = sourceId, failed = true)
        }
    }

    companion object {
        internal fun sourceId(follow: SeriesFollow): String =
            "series:${follow.siteId.value}:${follow.seriesId}"
    }
}
