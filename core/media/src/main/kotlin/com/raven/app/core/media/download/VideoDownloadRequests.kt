@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Submits idempotent Media3 adds and projects requests that have yet to be acknowledged. */
internal class VideoDownloadRequests(
    private val context: Context,
    private val manager: () -> DownloadManager,
    private val storage: StorageRootManager,
    private val metadata: VideoDownloadMetadata,
    private val projection: VideoDownloadProjection,
    private val generationGuard: DeletionGenerationGuard,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long,
) {
    private val submittedIds = ConcurrentHashMap.newKeySet<String>()

    fun isSubmitted(id: String): Boolean = id in submittedIds

    fun acknowledge(id: String) {
        submittedIds.remove(id)
    }

    fun enqueue(
        item: MediaItem,
        stream: VideoStream,
        groupName: String,
        priority: Int,
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String {
        val meta = VideoDownloadMeta(
            siteId = item.siteId,
            mediaId = item.id,
            title = item.title,
            url = item.url,
            coverUrl = item.coverUrl,
            durationSeconds = item.durationSeconds,
            quality = videoDownloadQualityKey(stream),
            groupName = groupName.trim(),
            priority = priority,
            createdAt = clockMs(),
            headers = stream.headers,
            isSiteDownload = stream.isSiteDownload,
            tags = item.tags,
            authors = authors.ifEmpty { listOfNotNull(item.author) },
            description = description,
        )
        return submit(meta, stream, expectedGeneration = null)
    }

    fun submit(meta: VideoDownloadMeta, stream: VideoStream, expectedGeneration: Long?): String = synchronized(generationGuard) {
        storage.checkDownloadsAllowed()
        storage.requireDownloadSpace()
        val id = PlayerSessionController.cacheKey(meta.siteId, meta.mediaId, meta.quality)
        if (generationGuard.isStale(id, expectedGeneration)) return@synchronized id

        val removal = generationGuard.removalDeferred(id)
        if (removal != null) {
            scope.launch(dispatchers.main) {
                removal.join()
                if (!removal.isCancelled && !generationGuard.isStale(id, expectedGeneration)) {
                    withDownloadFallback("VideoDownloadEngine", "Unable to submit a video after deletion", Unit) {
                        submit(meta, stream, expectedGeneration)
                    }
                }
            }
            return@synchronized id
        }
        val generation = generationGuard.currentGeneration(id)
        val request = metadata.createRequest(id, meta, stream)
        if (!submittedIds.add(id)) return@synchronized id
        try {
            val existing = manager().downloadIndex.getDownload(id)
            if (existing?.state in ALREADY_QUEUED) {
                acknowledge(id)
                return@synchronized id
            }
            DownloadService.sendAddDownload(
                context, VideoDownloadService::class.java, request, VideoDownloadEngine.STOP_REASON_WAITING_TURN, false,
            )
            scope.launch(dispatchers.io) {
                withDownloadFallback("VideoDownloadEngine", "Unable to project a queued video", Unit) {
                    projection.projectQueued(id, meta.copy(isSiteDownload = stream.isSiteDownload), generation) { isSubmitted(id) }
                }
            }
        } catch (failure: Exception) {
            acknowledge(id)
            throw failure
        }
        id
    }

    private companion object {
        val ALREADY_QUEUED = setOf(Download.STATE_QUEUED, Download.STATE_STOPPED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING)
    }
}
