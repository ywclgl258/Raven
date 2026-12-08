package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.InboxDismissedDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.SeriesFollowDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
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
    private val libraryQueryDao: LibraryQueryDao?,
    private val privateLibrary: PrivateLibraryAccess?,
    private val inboxStore: SubscriptionInboxStore,
) {
    fun observeSeriesFollows(): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return flowOf(emptyList())
        return dao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    fun observeSeriesFollows(siteId: SiteId): Flow<List<SeriesFollow>> {
        val dao = seriesFollowDao ?: return flowOf(emptyList())
        return dao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, SeriesFollow::siteId, SeriesFollow::seriesId)
    }

    suspend fun followSeries(follow: SeriesFollow, chapters: List<MediaItem>) {
        validateSeriesCatalog(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        transactionRunner {
            if (dao.getOne(follow.siteId.value, follow.seriesId) != null) return@transactionRunner
            val checkedAt = clock()
            val prepared = follow.copy(
                title = follow.title.trim().ifBlank { follow.seriesId },
                createdAt = checkedAt,
                lastCheckedAt = checkedAt,
                seenChapterIds = chapters.map { it.id }.distinct(),
            )
            dao.upsert(prepared.toEntity())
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
            val existing = dao.getOne(siteId.value, seriesId) ?: return@transactionRunner false
            if (chapterId in existing.seenChapterIds) return@transactionRunner true
            dao.updateSeen(
                siteId.value,
                seriesId,
                (existing.seenChapterIds + chapterId).distinct(),
            )
            true
        }
    }

    suspend fun syncSeries(follow: SeriesFollow, chapters: List<MediaItem>): Int {
        validateSeriesCatalog(follow, chapters)
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        return transactionRunner {
            val existing = dao.getOne(follow.siteId.value, follow.seriesId) ?: return@transactionRunner 0
            if (existing.createdAt != follow.createdAt) return@transactionRunner 0
            val seen = existing.seenChapterIds.toSet()
            val newChapters = chapters.filter { it.id !in seen }.distinctBy { it.id }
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
                dao.updateSeen(
                    follow.siteId.value,
                    follow.seriesId,
                    (existing.seenChapterIds + newChapters.map { it.id }).distinct(),
                )
            }
            dao.updateLastChecked(follow.siteId.value, follow.seriesId, clock())
            newChapters.size
        }
    }

    private fun validateSeriesCatalog(follow: SeriesFollow, chapters: List<MediaItem>) {
        require(follow.seriesId.isNotBlank() && chapters.isNotEmpty()) { "章节目录为空，请稍后重试" }
        require(chapters.all { it.siteId == follow.siteId && it.kind.isGallery && it.id.isNotBlank() }) { "章节目录无效，请稍后重试" }
    }

    suspend fun setSeriesAutoDownload(siteId: SiteId, seriesId: String, autoDownload: Boolean) {
        val dao = requireNotNull(seriesFollowDao) { "seriesFollowDao is required" }
        dao.setAutoDownload(siteId.value, seriesId, autoDownload)
    }

    suspend fun updateSeriesFollowSchedule(
        siteId: SiteId,
        seriesId: String,
        lastCheckedAt: Long?,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    ) {
        if (seriesId.isBlank()) return
        if (libraryQueryDao != null) {
            libraryQueryDao.updateSeriesFollowSchedule(
                siteId = siteId.value,
                seriesId = seriesId,
                lastCheckedAt = lastCheckedAt,
                avgUpdateIntervalMs = avgUpdateIntervalMs,
                nextCheckAfterMs = nextCheckAfterMs,
            )
        } else {
            val dao = seriesFollowDao ?: return
            transactionRunner {
                val existing = dao.getOne(siteId.value, seriesId) ?: return@transactionRunner
                dao.upsert(
                    existing.copy(
                        lastCheckedAt = lastCheckedAt ?: existing.lastCheckedAt,
                        avgUpdateIntervalMs = avgUpdateIntervalMs,
                        nextCheckAfterMs = nextCheckAfterMs,
                    ),
                )
            }
        }
    }

    suspend fun unfollowSeries(siteId: SiteId, seriesId: String) {
        val dao = seriesFollowDao ?: return
        transactionRunner {
            dao.delete(siteId.value, seriesId)
            updateInboxDao.deleteBySource(InboxSourceKind.SERIES_FOLLOW, "${siteId.value}:$seriesId")
            inboxDismissedDao?.deleteBySource(
                InboxSourceKind.SERIES_FOLLOW,
                "${siteId.value}:$seriesId",
            )
        }
    }
}
