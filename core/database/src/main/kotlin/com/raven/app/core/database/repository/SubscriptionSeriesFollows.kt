package com.raven.app.core.database.repository

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/** Series-follow (按作品追更) surface for [SubscriptionRepository]. */
fun SubscriptionRepository.observeSeriesFollows(): Flow<List<SeriesFollow>> = seriesStore.observeSeriesFollows()

fun SubscriptionRepository.observeSeriesFollows(siteId: SiteId): Flow<List<SeriesFollow>> =
    seriesStore.observeSeriesFollows(siteId)

suspend fun SubscriptionRepository.followSeries(follow: SeriesFollow, chapters: List<MediaItem>) =
    seriesStore.followSeries(follow, chapters)

/**
 * Appends one completed chapter ID to the existing follow transactionally. Timestamps and
 * previously seen chapter IDs are untouched; a no-op when the follow row is absent.
 */
suspend fun SubscriptionRepository.recordSeriesChapterRead(
    siteId: SiteId,
    seriesId: String,
    chapterId: String,
): Boolean = seriesStore.recordSeriesChapterRead(siteId, seriesId, chapterId)

suspend fun SubscriptionRepository.syncSeries(follow: SeriesFollow, chapters: List<MediaItem>): SeriesSyncOutcome =
    seriesStore.syncSeries(follow, chapters)

suspend fun SubscriptionRepository.setSeriesAutoDownload(siteId: SiteId, seriesId: String, autoDownload: Boolean) =
    seriesStore.setSeriesAutoDownload(siteId, seriesId, autoDownload)

suspend fun SubscriptionRepository.updateSeriesFollowSchedule(
    siteId: SiteId,
    seriesId: String,
    lastCheckedAt: Long? = null,
    avgUpdateIntervalMs: Long?,
    nextCheckAfterMs: Long?,
) = seriesStore.updateSeriesFollowSchedule(
    siteId, seriesId, lastCheckedAt, avgUpdateIntervalMs, nextCheckAfterMs,
)

suspend fun SubscriptionRepository.unfollowSeries(siteId: SiteId, seriesId: String) =
    seriesStore.unfollowSeries(siteId, seriesId)

