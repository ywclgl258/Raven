package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.domain.seriesCatalogDelta
import com.raven.app.core.database.domain.seriesSchedule
import com.raven.app.core.database.domain.uniqueChapterIds
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class SubscriptionSeriesFollowStore(
    private val seriesFollowDao: SeriesFollowDao?,
    private val updateInboxDao: UpdateInboxDao,
    private val inboxDismissedDao: InboxDismissedDao?,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long,
    private val privateLibrary: PrivateLibraryAccess?,
    private val inboxStore: SubscriptionInboxStore,
) {
    fun observeSeriesFollows(): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return flowOf(emptyList())
        return transactionRunner.read(Select.Series, native = { series(it) }) {
            dao.observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    fun observeSeriesFollows(siteId: SiteId): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return flowOf(emptyList())
        return transactionRunner.read(Select.SiteSeries, siteId.value, native = { series(it) }) {
            dao.observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    private suspend fun SeriesFollowDao.find(site: String, id: String) =
        transactionRunner.read(Select.Follow, site, id, native = { follow(it) }) { getOne(site, id) }

    private suspend fun SeriesFollowDao.save(row: SeriesFollowEntity) {
        transactionRunner.write(Change.SaveFollow, *row.arguments()) ?: upsert(row)
    }

    suspend fun followSeries(follow: SeriesFollow, chapters: List<MediaItem>) {
        validateSeriesCatalog(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        transactionRunner {
            if (dao.find(follow.siteId.value, follow.seriesId) != null) return@transactionRunner
            val checkedAt = clock()
            val prepared = follow.copy(
                title = follow.title.trim().ifBlank { follow.seriesId },
                createdAt = checkedAt,
                lastCheckedAt = checkedAt,
                seenChapterIds = uniqueChapterIds(chapters.map { it.id }),
            )
            dao.save(prepared.toEntity())
        }
    }

    /**
     * Appends one completed chapter ID to the existing follow transactionally. Timestamps and
     * previously seen chapter IDs are untouched; a no-op when the follow row is absent.
     */
    suspend fun recordSeriesChapterRead(siteId: SiteId, seriesId: String, chapterId: String): Boolean {
        require(seriesId.isNotBlank() && chapterId.isNotBlank()) { "章节标识为空，无法记录已读" }
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        return transactionRunner {
            val existing = dao.find(siteId.value, seriesId) ?: return@transactionRunner false
            if (chapterId in existing.seenChapterIds) return@transactionRunner true
            val ids = uniqueChapterIds(existing.seenChapterIds + chapterId)
            transactionRunner.write(Change.MarkSeen, siteId.value, seriesId, RavenTypeConverters().fromStringList(ids))
                ?: dao.updateSeen(siteId.value, seriesId, ids)
            true
        }
    }

    /**
     * Applies one catalogue answer to the follow that exists right now.
     *
     * The stored row is re-read and its creation time re-checked inside the same transaction, then
     * the catalogue is judged against that row's own seen chapters. A chapter read or a follow
     * cancelled while the request was in flight therefore cannot be overwritten by a stale answer,
     * and an incomplete answer writes nothing at all (no inbox entry, no baseline, no schedule).
     */
    suspend fun syncSeries(follow: SeriesFollow, chapters: List<MediaItem>): SeriesSyncOutcome {
        // An empty answer is a legitimate (untrustworthy) observation, not a malformed catalogue.
        validateSeriesCatalogShape(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        return transactionRunner {
            val existing = dao.find(follow.siteId.value, follow.seriesId)
                ?: return@transactionRunner SeriesSyncOutcome.Rejected
            if (existing.createdAt != follow.createdAt) return@transactionRunner SeriesSyncOutcome.Rejected
            val delta = seriesCatalogDelta(existing.seenChapterIds, chapters)
            when (delta.integrity) {
                SeriesCatalogIntegrity.EMPTY, SeriesCatalogIntegrity.TRUNCATED ->
                    SeriesSyncOutcome.CatalogIncomplete
                SeriesCatalogIntegrity.REORDERED -> SeriesSyncOutcome.Reordered
                SeriesCatalogIntegrity.COMPLETE -> {
                    val newChapters = delta.added
                    if (newChapters.isNotEmpty()) {
                        val sourceId = "${follow.siteId.value}:${follow.seriesId}"
                        val items = newChapters.map { ch ->
                            UpdateInboxItem(
                                id = "SERIES_FOLLOW:$sourceId:${ch.compositeKey}",
                                sourceKind = InboxSourceKind.SERIES_FOLLOW,
                                sourceId = sourceId,
                                sourceLabel = follow.title.ifBlank { existing.title },
                                item = ch,
                                discoveredAt = clock(),
                                isRead = false,
                            )
                        }
                        inboxStore.upsertInboxItems(items)
                    }
                    val now = clock()
                    val (nextAvg, nextAfter) = seriesSchedule(
                        previousLastCheckedAt = existing.lastCheckedAt,
                        previousAvgIntervalMs = existing.avgUpdateIntervalMs,
                        discoveredCount = newChapters.size,
                        nowMs = now,
                    )
                    dao.save(
                        existing.copy(
                            seenChapterIds = delta.baseline,
                            lastCheckedAt = now,
                            avgUpdateIntervalMs = nextAvg,
                            nextCheckAfterMs = nextAfter,
                        ),
                    )
                    SeriesSyncOutcome.Applied(newChapters.size)
                }
            }
        }
    }


    private fun validateSeriesCatalog(follow: SeriesFollow, chapters: List<MediaItem>) {
        require(follow.seriesId.isNotBlank() && chapters.isNotEmpty()) { "章节目录为空，请稍后重试" }
        validateSeriesCatalogShape(follow, chapters)
    }

    private fun validateSeriesCatalogShape(follow: SeriesFollow, chapters: List<MediaItem>) {
        require(chapters.all { it.siteId == follow.siteId && it.kind.isGallery && it.id.isNotBlank() }) { "章节目录无效，请稍后重试" }
    }

    suspend fun setSeriesAutoDownload(siteId: SiteId, seriesId: String, autoDownload: Boolean) {
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        transactionRunner.write(Change.AutoDownload, siteId.value, seriesId, autoDownload)
            ?: dao.setAutoDownload(siteId.value, seriesId, autoDownload)
    }

    /** Creation time of the follow that exists right now, or null when it is gone. */
    suspend fun seriesFollowCreatedAt(siteId: SiteId, seriesId: String): Long? =
        seriesFollowDao?.find(siteId.value, seriesId)?.createdAt

    suspend fun unfollowSeries(siteId: SiteId, seriesId: String) {
        val dao = seriesFollowDao ?: return
        transactionRunner {
            transactionRunner.write(Change.RemoveFollow, siteId.value, seriesId) ?: dao.delete(siteId.value, seriesId)
            transactionRunner.removeSubscriptionInbox(
                updateInboxDao, inboxDismissedDao, InboxSourceKind.SERIES_FOLLOW, "${siteId.value}:$seriesId",
            )
        }
    }
}
