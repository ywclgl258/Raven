package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.DownloadRetentionDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Each visible reader owns a registration, including during overlapping navigation transitions. */
class ActiveReaderSessions {
    private val readers = CopyOnWriteArraySet<() -> Set<String>>()

    fun register(currentKeys: () -> Set<String>): () -> Unit {
        readers.add(currentKeys)
        return { readers.remove(currentKeys) }
    }

    fun keys(): Set<String> = readers.flatMapTo(mutableSetOf()) { it() }
}

/**
 * Shares the same eligibility query between the storage preview and the maintenance worker:
 * 1. Age-based expiration (`offlineCleanup.days > 0`)
 * 2. Per-series chapter retention (`seriesRetentionMaxChapters > 0`, keeping newest N chapters)
 * 3. Immediate cleanup of finished chapters (`autoDeleteReadChapters == true`)
 *
 * Every rule strictly protects `pinnedKeep == true`, hidden sites, and currently playing/open items,
 * and always passes `sourceRoot = item.localPath.orEmpty()` when deleting so migrated roots never leak.
 */
class OfflineAutoCleanup(
    private val dao: DownloadItemDao,
    private val preferences: PreferencesRepository,
    private val downloads: DownloadCoordinator,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val activeMediaKeys: () -> Set<String> = { emptySet() },
    private val readingProgressDao: ReadingProgressDao,
    private val retentionDao: DownloadRetentionDao,
    private val deleteAction: (suspend (id: String, sourceRoot: String) -> Unit)? = null,
) {
    private val lock = Mutex()

    suspend fun preview(): List<DownloadItem> {
        val active = activeMediaKeys()
        return candidates()
            .filter { !it.pinnedKeep && "${it.siteId}:${it.mediaId}" !in active }
            .map { it.toDomain() }
    }

    /** Batch cleanup uses the live row, active media and storage root at the point of deletion. */
    suspend fun deleteManually(
        id: String,
        includePinned: Boolean,
        completedOnly: Boolean = false,
    ): Boolean = lock.withLock {
        fun eligible(item: DownloadItem): Boolean =
            (includePinned || !item.pinnedKeep) &&
                (!completedOnly || item.status == DownloadStatus.COMPLETED) &&
                !isActive(item.siteId.value, item.mediaId)

        if (deleteAction == null) return@withLock downloads.downloadRemoval.deleteIfEligible(id, ::eligible)
        val current = dao.getById(id) ?: return@withLock false
        if (!eligible(current.toDomain())) return@withLock false
        deleteAction.invoke(id, current.localPath.orEmpty())
        true
    }

    suspend fun run(): Unit = lock.withLock {
        var failedDeletes = 0
        for (candidate in candidates().take(MAX_BATCH_SIZE)) {
            if (!isStillEligible(candidate)) continue
            if (isActive(candidate.siteId, candidate.mediaId)) continue
            try {
                delete(candidate)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                failedDeletes++
            }
        }
        if (failedDeletes > 0) RavenLog.w("OfflineAutoCleanup", "Download deletion failures in this cleanup run: $failedDeletes")
    }

    private fun isActive(siteId: String, mediaId: String): Boolean = "$siteId:$mediaId" in activeMediaKeys()

    private suspend fun delete(item: DownloadItemEntity) {
        val sourceRoot = item.localPath.orEmpty()
        val customDelete = deleteAction
        if (customDelete != null) {
            customDelete(item.id, sourceRoot)
        } else {
            downloads.delete(item.id, sourceRoot = sourceRoot)
        }
    }

    private suspend fun isStillEligible(candidate: DownloadItemEntity): Boolean {
        val settings = preferences.currentSettings()
        val hidden = settings.hiddenSiteIds.map { it.value }
        if (candidate.pinnedKeep || candidate.siteId in hidden) return false

        val days = settings.offlineCleanup.days
        if (days > 0 && dao.autoCleanupCandidates(clockMs() - days * DAY_MS, hidden, candidate.id).singleOrNull() == candidate) {
            return true
        }
        val maxChapters = settings.seriesRetentionMaxChapters
        val autoDeleteRead = settings.autoDeleteReadChapters
        if (!candidate.kind.isGallery || (maxChapters <= 0 && !autoDeleteRead)) return false

        val progress = readingProgressDao.getOne(candidate.siteId, candidate.mediaId)
        val eligible = (autoDeleteRead && isFinishedSerialChapter(candidate, progress)) ||
            (maxChapters > 0 && exceedsRetention(candidate, progress, maxChapters))
        return eligible && dao.getById(candidate.id) == candidate
    }

    private suspend fun exceedsRetention(
        candidate: DownloadItemEntity,
        progress: ReadingProgressEntity?,
        keepCount: Int,
    ): Boolean {
        val seriesId = resolveSeriesId(candidate, progress) ?: return false
        return retentionDao.hasNewerDownloadsInSeries(
            candidate.siteId, seriesId, candidate.id, candidate.updatedAt, candidate.createdAt, keepCount,
        )
    }

    private suspend fun candidates(): List<DownloadItemEntity> {
        val settings = preferences.currentSettings()
        val hidden = settings.hiddenSiteIds.map { it.value }
        val hiddenSet = hidden.toSet()
        val combined = LinkedHashMap<String, DownloadItemEntity>()

        // 1. Existing age-based expiration rule
        val days = settings.offlineCleanup.days
        if (days > 0) {
            for (item in dao.autoCleanupCandidates(clockMs() - days * DAY_MS, hidden)) {
                if (!item.pinnedKeep && item.siteId !in hiddenSet) {
                    combined[item.id] = item
                }
            }
        }

        val maxChapters = settings.seriesRetentionMaxChapters.coerceAtLeast(0)
        val autoDeleteRead = settings.autoDeleteReadChapters
        if (maxChapters > 0 || autoDeleteRead) {
            val completedComics = dao.getAll().filter { entity ->
                entity.status == DownloadStatus.COMPLETED &&
                    entity.kind.isGallery &&
                    entity.siteId !in hiddenSet
            }
            val readingByKey = readingProgressDao.getAll().associateBy { "${it.siteId}:${it.mediaId}" }
            planCleanup(combined, completedComics, readingByKey, maxChapters, autoDeleteRead)?.let { return it }

            // 2. Per-series chapter retention: keep the newest N chapters per series, never deleting pinnedKeep.
            if (maxChapters > 0) {
                val groupedBySeries = LinkedHashMap<String, MutableList<DownloadItemEntity>>()
                for (entity in completedComics) {
                    val seriesId = resolveSeriesId(entity, readingByKey["${entity.siteId}:${entity.mediaId}"])
                        ?: continue
                    groupedBySeries.getOrPut("${entity.siteId}:$seriesId") { mutableListOf() }.add(entity)
                }
                for (chapters in groupedBySeries.values) {
                    if (chapters.size <= maxChapters) continue
                    val sortedNewestFirst = chapters.sortedWith(
                        compareByDescending<DownloadItemEntity> { it.updatedAt }
                            .thenByDescending { it.createdAt }
                            .thenByDescending { it.id },
                    )
                    for (excess in sortedNewestFirst.drop(maxChapters)) {
                        if (!excess.pinnedKeep) combined.putIfAbsent(excess.id, excess)
                    }
                }
            }

            // 3. Auto-delete read chapters immediately (strictly skipping pinnedKeep).
            if (autoDeleteRead && readingByKey.isNotEmpty()) {
                for (entity in completedComics) {
                    if (entity.pinnedKeep) continue
                    val progress = readingByKey["${entity.siteId}:${entity.mediaId}"]
                    if (isFinishedSerialChapter(entity, progress)) {
                        combined.putIfAbsent(entity.id, entity)
                    }
                }
            }
        }

        return combined.values.sortedBy { it.updatedAt }
    }

    /** Send only numeric data. Each series and each row have a local position for this snapshot. */
    private fun planCleanup(
        expired: Map<String, DownloadItemEntity>,
        completed: List<DownloadItemEntity>,
        progressByKey: Map<String, ReadingProgressEntity>,
        keep: Int,
        deleteFinished: Boolean,
    ): List<DownloadItemEntity>? {
        if (!RustParsers.available || completed.isEmpty()) return null
        val byAge = expired.values.toList()
        return RustParsers.request(240, {
            int(keep)
            int(byAge.size)
            byAge.forEach { long(it.updatedAt) }
            int(completed.size)
            val series = HashMap<String, Int>()
            completed.forEach { item ->
                val progress = progressByKey["${item.siteId}:${item.mediaId}"]
                val parent = if (keep > 0) resolveSeriesId(item, progress) else null
                val group = parent?.let { series.getOrPut("${item.siteId}:$it") { series.size } }
                val protected = item.pinnedKeep || item.id in expired
                val finished = deleteFinished && isFinishedSerialChapter(item, progress)
                int(group ?: -1)
                int((if (protected) 1 else 0) or (if (finished) 2 else 0))
                long(item.updatedAt)
                long(item.createdAt)
            }
        }) {
            val seen = HashSet<String>()
            indices(byAge.size + completed.size).map { position ->
                val row = if (position < byAge.size) byAge[position] else completed[position - byAge.size]
                require(!row.pinnedKeep && seen.add(row.id))
                row
            }
        }
    }

    private fun isFinishedSerialChapter(entity: DownloadItemEntity, progress: ReadingProgressEntity?): Boolean {
        if (entity.kind != DownloadKind.COMIC || progress?.completed != true) return false
        if (progress.kind != MediaKind.SERIAL_COMIC && progress.kind != MediaKind.COMIC) return false
        // Older chapter rows may have the generic comic kind but still carry a persisted parent link.
        val parentId = progress.seriesId?.takeIf { it.isNotBlank() }
        if (parentId != null) return parentId != progress.mediaId

        // Some older serial readers stored only the composite chapter identity.
        val separator = progress.mediaId.indexOf(':')
        return progress.kind == MediaKind.SERIAL_COMIC && separator in 1 until progress.mediaId.lastIndex
    }

    private fun resolveSeriesId(
        entity: DownloadItemEntity,
        progress: ReadingProgressEntity?,
    ): String? {
        val fromProgress = progress?.seriesId?.takeIf { it.isNotBlank() }
        if (fromProgress != null) return fromProgress
        val colon = entity.mediaId.indexOf(':')
        return if (entity.kind == DownloadKind.COMIC && colon > 0) {
            entity.mediaId.substring(0, colon)
        } else {
            null
        }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val MAX_BATCH_SIZE = 100
    }
}
