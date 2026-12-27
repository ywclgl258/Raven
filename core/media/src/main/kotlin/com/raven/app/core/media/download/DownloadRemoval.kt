package com.raven.app.core.media.download

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext

/** Prevents stale scans or stream refreshes from resurrecting a deleted download record. */
class DeletionGenerationGuard {
    private val generations = ConcurrentHashMap<String, Long>()
    private val inFlightRemovals = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val globalRemovalGeneration = AtomicLong(0L)

    fun globalGeneration(): Long = globalRemovalGeneration.get()

    fun currentGeneration(id: String): Long = generations[id] ?: 0L

    /** Immutable snapshot of per-id generations, so a long scan can detect deletes started after it. */
    fun snapshotGenerations(): Map<String, Long> = generations.toMap().withDefault { 0L }

    fun isRemoving(id: String): Boolean = inFlightRemovals.containsKey(id)

    fun removalDeferred(id: String): CompletableDeferred<Unit>? = inFlightRemovals[id]

    /** Registers a removal token or returns null when a removal is already in flight for [id]. */
    fun beginRemoval(id: String): CompletableDeferred<Unit>? {
        val deferred = CompletableDeferred<Unit>()
        if (inFlightRemovals.putIfAbsent(id, deferred) != null) return null
        generations.compute(id) { _, current -> (current ?: 0L) + 1L }
        globalRemovalGeneration.incrementAndGet()
        return deferred
    }

    fun completeRemoval(id: String, deferred: CompletableDeferred<Unit>, failure: Throwable? = null) {
        if (!inFlightRemovals.remove(id, deferred)) return
        if (failure == null) deferred.complete(Unit) else deferred.completeExceptionally(failure)
    }

    fun isStale(id: String, expectedGeneration: Long?): Boolean {
        if (expectedGeneration == null) return false
        return isRemoving(id) || expectedGeneration != currentGeneration(id)
    }
}

internal class DownloadRemoval(
    private val downloadStateRepository: DownloadStateRepository,
    private val videoDownloadEngine: VideoDownloadEngine,
    private val galleryDownloadEngine: GalleryDownloadEngine,
    private val fileDownloadEngine: com.raven.app.core.media.download.file.FileDownloadEngine,
    private val dispatchers: AppDispatchers,
) {
    /**
     * Tracks in-flight gallery deletions so a disk scan snapshot captured before the delete cannot
     * write the deleted book's record back into Room.
     */
    val galleryGuard = DeletionGenerationGuard()

    suspend fun delete(id: String, sourceRoot: String) = withContext<Unit>(dispatchers.io) {
        deleteResolved(id, downloadStateRepository.getById(id), sourceRoot)
    }

    suspend fun deleteIfEligible(id: String, canDelete: (DownloadItem) -> Boolean): Boolean =
        withContext(dispatchers.io) {
            val item = downloadStateRepository.getById(id) ?: return@withContext false
            if (!canDelete(item)) return@withContext false
            deleteResolved(id, item, item.localPath.orEmpty(), expected = item)
        }

    private suspend fun deleteResolved(
        id: String,
        item: DownloadItem?,
        sourceRoot: String,
        expected: DownloadItem? = null,
    ): Boolean {
        // Recheck under the queue lock because enqueue can reuse the same id.
        if (item?.kind?.offlineMedia == true) {
            return fileDownloadEngine.deleteIfEligible(id, sourceRoot) { expected == null || it == expected }
        }
        val isVideo = item?.kind == DownloadKind.VIDEO
        // An unknown row is guarded too: a concurrent scan must not resurrect a deleted book.
        val removal = if (isVideo) null else galleryGuard.beginRemoval(id) ?: return false
        try {
            when {
                item == null -> videoDownloadEngine.remove(id, sourceRoot)
                isVideo -> videoDownloadEngine.remove(id, sourceRoot.ifBlank { item.localPath.orEmpty() })
                else -> return galleryDownloadEngine.removeIfUnchanged(id, sourceRoot, expected)
            }
            return true
        } finally {
            if (removal != null) galleryGuard.completeRemoval(id, removal)
        }
    }
}
