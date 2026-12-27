package com.raven.app.core.media.download

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Download entry point for comic and photo galleries. */
class GalleryDownloadEngine(
    private val context: Context?,
    private val galleryPageRepository: GalleryPageRepository,
    private val storageRootManager: StorageRootManager,
    private val downloadStateRepository: DownloadStateRepository,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val networkAllowedProvider: () -> Boolean = { true },
    preferOriginalProvider: suspend (MediaItem) -> Boolean = { false },
    private val serviceStarter: (() -> Unit)? = null,
    private val notificationPrivacyProvider: () -> Boolean = { false },
    private val clockMs: () -> Long = System::currentTimeMillis,
    concurrencyProvider: suspend (SiteId) -> Int = { galleryPageRepository.recommendedImageConcurrency(it) },
) {
    private val queue = GalleryDownloadQueue(downloadStateRepository, galleryPageRepository, clockMs)
    private val retry = GalleryDownloadRetry(context, queue, applicationScope, dispatchers, clockMs, { canRun }, ::resumeForegroundWorker)
    private val worker = GalleryDownloadWorker(
        context, galleryPageRepository, storageRootManager, queue, retry, dispatchers, clockMs,
        { canRun }, preferOriginalProvider, concurrencyProvider, notificationPrivacyProvider,
    )
    private val maintenance = GalleryDownloadMaintenance(queue, galleryPageRepository, storageRootManager, clockMs) { item, pages ->
        enqueue(item, selectedPages = pages, recheckSavedPages = true)
    }
    val changes: StateFlow<Long> = queue.changes

    internal fun isNotificationPrivacySensitive(): Boolean = notificationPrivacyProvider()

    val canRun: Boolean
        get() = galleryPageRepository.downloadsAllowed && networkAllowedProvider()

    fun downloadId(item: MediaItem): String = "${item.siteId.value}:${item.id}"

    suspend fun allTasks(): List<DownloadItem> = queue.allTasks()

    internal suspend fun queueSnapshot() = downloadStateRepository.galleryQueueSnapshot()

    suspend fun getTask(id: String): DownloadItem? = queue.getTask(id)

    suspend fun enqueue(
        item: MediaItem,
        selectedPages: Collection<Int>? = null,
        groupName: String = "",
        recheckSavedPages: Boolean = false,
        keepQueuedOnFailure: Boolean = false,
        preferOriginal: Boolean? = null,
    ): DownloadItem = withContext(dispatchers.io) {
        galleryPageRepository.checkDownloadsAllowed()
        storageRootManager.requireDownloadSpace()
        require(item.kind.isGallery && item.id.isNotBlank()) { "仅支持图集或写真作品下载" }
        require(selectedPages?.all { it > 0 } != false) { "页码必须大于零" }
        val selection = selectedPages?.orderedDownloadPages()
        require(selection?.isNotEmpty() != false) { "请至少选择一页" }
        val queued = queue.enqueue(
            item, downloadId(item), selection, groupName.trim(), recheckSavedPages,
            GalleryDownloadQuality.fromPreference(preferOriginal),
        )
        if (queued.status != DownloadStatus.COMPLETED && canRun) startForegroundWorker(keepQueuedOnFailure)
        queued
    }

    suspend fun pause(id: String) = withContext(dispatchers.io) { queue.pause(id) }

    suspend fun resume(id: String): Boolean = requeue(id, GalleryStep.Resume)

    suspend fun retryFailed(id: String): Boolean = requeue(id, GalleryStep.Retry)

    private suspend fun requeue(id: String, step: GalleryStep): Boolean = withContext(dispatchers.io) {
        galleryPageRepository.checkDownloadsAllowed()
        val resumed = queue.requeue(id, step)
        if (resumed && canRun) startForegroundWorker()
        resumed
    }

    suspend fun remove(id: String, sourceRoot: String = "") {
        removeIfUnchanged(id, sourceRoot, expected = null)
    }

    internal suspend fun removeIfUnchanged(id: String, sourceRoot: String, expected: DownloadItem?): Boolean =
        withContext(dispatchers.io + NonCancellable) { maintenance.remove(id, sourceRoot, expected) }

    suspend fun movePriority(id: String, delta: Int) = withContext(dispatchers.io) {
        if (delta == 0) return@withContext
        queue.editPriorities {
            if (downloadStateRepository.moveGalleryPriority(id, delta)) queue.notifyChange()
        }
    }

    suspend fun prioritize(id: String) = withContext(dispatchers.io) {
        queue.editPriorities {
            val highest = allTasks().maxOfOrNull { it.priority } ?: 0
            downloadStateRepository.updatePriority(id, highest + 1)
            queue.notifyChange()
        }
    }

    suspend fun setGroup(id: String, groupName: String) = withContext(dispatchers.io) {
        downloadStateRepository.updateGroupName(id, groupName.trim())
        queue.notifyChange()
    }

    suspend fun inspect(id: String): GalleryAudit = withContext(dispatchers.io) { maintenance.inspect(id) }

    suspend fun repair(id: String): DownloadItem = withContext(dispatchers.io) { maintenance.repair(id) }

    suspend fun waitForNetwork() = withContext(dispatchers.io) {
        if (!networkAllowedProvider()) queue.cancelActive()
    }

    suspend fun resumePending(): Boolean = withContext(dispatchers.io) {
        val pending = queueSnapshot()
        val due = pending.retries.count { retry.schedule(it) }
        if (pending.runnableCount == 0 && due == 0) true else canRun && resumeForegroundWorker()
    }

    suspend fun pauseForTimeout() = withContext(dispatchers.io + NonCancellable) {
        DownloadBatch.PAUSE_GALLERIES.select(allTasks()).forEach { task ->
            queue.pause(task.id, message = "系统后台下载时限已到，点击继续即可恢复")
        }
    }

    suspend fun hasPendingRunnable(): Boolean = queue.hasPendingRunnable()

    suspend fun <T> withWritersStopped(block: suspend () -> T): T = maintenance.withWritersStopped(block)

    suspend fun launchNext(workerScope: CoroutineScope): Job? = queue.launchNext(workerScope, { canRun }, worker::execute)

    private fun resumeForegroundWorker(): Boolean =
        withDownloadFallback("GalleryDownloadEngine", "Unable to wake gallery download service", false) {
            startForegroundWorker(keepQueuedOnFailure = true)
        }

    private fun startForegroundWorker(keepQueuedOnFailure: Boolean = false): Boolean {
        serviceStarter?.let {
            it()
            return true
        }
        val appContext = context?.applicationContext ?: return false
        return try {
            ContextCompat.startForegroundService(appContext, Intent(appContext, GalleryDownloadService::class.java))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || error !is ForegroundServiceStartNotAllowedException) {
                RavenLog.w("GalleryDownloadEngine", "Unable to start gallery download service", error)
            }
            if (!keepQueuedOnFailure) markForegroundStartBlocked()
            false
        }
    }

    private fun markForegroundStartBlocked() {
        applicationScope.launch(dispatchers.io) {
            withDownloadFallback("GalleryDownloadEngine", "Unable to update a blocked gallery queue", Unit) {
                DownloadBatch.BLOCKED_GALLERIES.select(allTasks()).forEach { task ->
                    queue.updateIf(task.id, predicate = { it.status == DownloadStatus.QUEUED }) { current ->
                        current.copy(
                            status = if (galleryPageRepository.downloadsAllowed) DownloadStatus.PAUSED else DownloadStatus.QUEUED,
                            errorMessage = "系统暂时限制后台下载，请回到下载中心点击继续",
                            updatedAt = clockMs(),
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val MAX_PAGE_WORKERS: Int = 3
    }
}
