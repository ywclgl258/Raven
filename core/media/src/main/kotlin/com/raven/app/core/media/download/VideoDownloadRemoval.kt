@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.storage.StorageRootManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.raven.app.core.media.storage.removeVideoSidecar

/** Completes a deletion after Media3 removes its request and after local stores are cleaned. */
internal class VideoDownloadRemoval(
    private val context: Context,
    private val manager: () -> DownloadManager,
    private val repository: DownloadStateRepository,
    private val storage: StorageRootManager,
    private val caches: DownloadCaches,
    private val requests: VideoDownloadRequests,
    private val retry: VideoDownloadRetry,
    private val generationGuard: DeletionGenerationGuard,
    private val mutationLock: Mutex,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    suspend fun remove(id: String, sourceRoot: String) = requestRemoval(id, sourceRoot).await()

    private fun requestRemoval(id: String, sourceRoot: String): CompletableDeferred<Unit> {
        val removal = synchronized(generationGuard) {
            generationGuard.removalDeferred(id)?.let { return it }
            checkNotNull(generationGuard.beginRemoval(id))
        }
        retry.clear(id)
        launchRemoval(id, removal) {
            val knownRoot = sourceRoot.ifBlank { repository.getById(id)?.localPath.orEmpty() }
            if (knownRoot.isNotBlank()) storage.resolveSourceLayout(knownRoot)
            val existing = manager().downloadIndex.getDownload(id)
            if (!requests.isSubmitted(id) && existing == null) {
                cleanRemovedFiles(id, removal)
            } else {
                requestMedia3Removal(id)
            }
        }
        return removal
    }

    private suspend fun requestMedia3Removal(id: String) {
        try {
            // Deliver a pending add through the service before removing it.
            DownloadService.sendRemoveDownload(context, VideoDownloadService::class.java, id, false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // When Android disallows a service start, the in-process manager can remove the request.
            withContext(dispatchers.main) { manager().removeDownload(id) }
        }
    }

    fun onDownloadRemoved(id: String) {
        val removal = synchronized(generationGuard) {
            generationGuard.removalDeferred(id) ?: generationGuard.beginRemoval(id)
        } ?: return
        launchRemoval(id, removal) { cleanRemovedFiles(id, removal) }
    }

    private suspend fun cleanRemovedFiles(id: String, completion: CompletableDeferred<Unit>) = mutationLock.withLock {
        if (generationGuard.removalDeferred(id) !== completion) return@withLock
        // Media3 emits onDownloadRemoved even if its index delete failed.
        check(manager().downloadIndex.getDownload(id) == null) { "无法删除视频下载索引，请重试" }
        caches.removeDownload(id)
        val parts = id.split(':')
        val siteId = parseVideoDownloadSiteId(id)
        if (parts.size >= 3 && siteId != null) {
            val mediaId = parts.subList(1, parts.lastIndex).joinToString(":")
            storage.removeVideoSidecar(siteId, mediaId, parts.last())
        }
        repository.delete(id)
        generationGuard.completeRemoval(id, completion)
    }

    private fun launchRemoval(id: String, completion: CompletableDeferred<Unit>, action: suspend () -> Unit) {
        scope.launch(dispatchers.io) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                RavenLog.w("VideoDownloadEngine", "Unable to finish video deletion", failure)
                generationGuard.completeRemoval(id, completion, failure)
            }
        }.invokeOnCompletion { failure ->
            if (failure != null) generationGuard.completeRemoval(id, completion, failure)
        }
    }
}
