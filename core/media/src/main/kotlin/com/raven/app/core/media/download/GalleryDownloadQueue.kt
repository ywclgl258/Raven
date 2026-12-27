package com.raven.app.core.media.download

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val ACTIVE_GALLERY_DOWNLOAD_STATUSES = setOf(
    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.RETRY_WAIT,
)

/** Owns gallery task mutations and the exclusive claim of a gallery writer. */
internal class GalleryDownloadQueue(
    private val repository: DownloadStateRepository,
    private val pages: GalleryPageRepository,
    private val clockMs: () -> Long,
) {
    private val mutationLock = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val retryTimers = ConcurrentHashMap<String, Job>()
    private val removingIds = mutableSetOf<String>()
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()

    suspend fun allTasks(): List<DownloadItem> = repository.galleryTasks()

    suspend fun getTask(id: String): DownloadItem? = repository.getById(id)?.takeIf { it.kind.isGallery }

    suspend fun enqueue(
        item: MediaItem,
        id: String,
        selection: List<Int>?,
        groupName: String,
        recheckSavedPages: Boolean,
        requestedQuality: GalleryDownloadQuality?,
    ): DownloadItem = mutationLock.withLock {
        pages.checkDownloadsAllowed()
        check(id !in removingIds) { "正在删除此图集，请稍后重试" }
        val previous = getTask(id)
        val previousQuality = GalleryDownloadQuality.fromValue(previous?.quality)
        check(previous == null || requestedQuality == null || requestedQuality == previousQuality) {
            "此图集已有使用其他画质的下载任务，请先删除该任务再更改画质"
        }
        if (previous != null && (previous.status in ACTIVE_GALLERY_DOWNLOAD_STATUSES || activeJobs.containsKey(id))) {
            val existingSelection = previous.selectedPages.takeIf { it.isNotEmpty() }
            check(previous.status in ACTIVE_GALLERY_DOWNLOAD_STATUSES && selection == existingSelection) {
                "当前图集已有不同页码范围的下载任务，请先暂停再修改"
            }
            return@withLock previous
        }
        if (!recheckSavedPages && selection == null && previous?.status == DownloadStatus.COMPLETED &&
            previous.selectedPages.isEmpty() && pages.isDownloaded(item.siteId, item.id, quality = previousQuality)
        ) return@withLock previous

        val quality = if (previous == null) pages.resolveNewDownloadQuality(item, requestedQuality) else previousQuality
        retryTimers.remove(id)?.cancel()
        val next = queuedGalleryDownload(item, id, selection.orEmpty(), groupName, quality, previous, pages.downloadLayout(), clockMs())
        save(next, replaceGroup = groupName.isNotEmpty())
    }

    suspend fun pause(id: String, message: String? = null) {
        val job = mutationLock.withLock {
            if (id in removingIds) return
            retryTimers.remove(id)?.cancel()
            transitionLocked(id, GalleryStep.Pause(message))
            activeJobs[id]?.also { it.cancel() }
        }
        job?.join()
    }

    suspend fun requeue(id: String, step: GalleryStep): Boolean = mutationLock.withLock {
        val changed = transitionLocked(id, step) != null
        if (changed) {
            val current = currentCoroutineContext()[Job]
            retryTimers.remove(id)?.takeUnless { it === current }?.cancel()
        }
        changed
    }

    suspend fun <T> editPriorities(block: suspend () -> T): T = mutationLock.withLock { block() }

    fun isActive(id: String): Boolean = activeJobs[id]?.isActive == true

    suspend fun cancelActive() {
        activeJobs.values.toList().forEach { it.cancelAndJoin() }
    }

    suspend fun stopWriters() {
        val running = mutationLock.withLock { activeJobs.toMap() }
        for ((id, job) in running) {
            job.cancelAndJoin()
            transition(id, GalleryStep.Interrupted)
        }
    }

    suspend fun remove(
        id: String,
        expected: DownloadItem?,
        removeFiles: suspend (DownloadItem) -> Unit,
    ): Boolean {
        val (task, job) = mutationLock.withLock {
            val current = getTask(id) ?: return false
            if (expected != null && current != expected) return false
            if (!removingIds.add(id)) return false
            retryTimers.remove(id)?.cancel()
            current to activeJobs[id]
        }
        try {
            job?.cancelAndJoin()
            removeFiles(task)
            repository.delete(id)
            notifyChange()
            return true
        } finally {
            mutationLock.withLock { removingIds.remove(id) }
        }
    }

    suspend fun hasPendingRunnable(): Boolean = mutationLock.withLock {
        repository.galleryQueueSnapshot(removingIds).runnableCount > 0
    }

    suspend fun launchNext(
        workerScope: CoroutineScope,
        canRun: () -> Boolean,
        run: suspend (DownloadItem, StorageLayout) -> Unit,
    ): Job? {
        if (!canRun() || activeJobs.isNotEmpty()) return null
        val job = mutationLock.withLock {
            if (!canRun() || activeJobs.isNotEmpty()) return null
            val candidate = repository.galleryQueueSnapshot(removingIds).next ?: return null
            check(candidate.isRunnableGalleryTask) { "只能接管等待中或中断的图集任务" }
            val layout = pages.downloadLayout()
            val started = checkNotNull(candidate.galleryChange(GalleryStep.Claim, clockMs()).task).copy(
                storageLocation = layout.location,
                localPath = layout.root.absolutePath,
            )
            save(started)
            val claimed = workerScope.launch(start = CoroutineStart.LAZY) { run(started, layout) }
            activeJobs[started.id] = claimed
            claimed.invokeOnCompletion { activeJobs.remove(started.id, claimed) }
            claimed
        }
        job.start()
        return job
    }

    suspend fun isClaimed(id: String, job: Job?, canRun: () -> Boolean): Boolean = mutationLock.withLock {
        canRun() && id !in removingIds && activeJobs[id] === job && getTask(id)?.status == DownloadStatus.DOWNLOADING
    }

    suspend fun registerRetryTimer(id: String, targetRetryAt: Long, job: Job): Boolean = mutationLock.withLock {
        val task = getTask(id)
        if (id in removingIds || task?.status != DownloadStatus.RETRY_WAIT || task.retryAtEpochMs != targetRetryAt) {
            return@withLock false
        }
        if (retryTimers.putIfAbsent(id, job) != null) return@withLock false
        job.invokeOnCompletion { retryTimers.remove(id, job) }
        true
    }

    suspend fun transition(id: String, event: GalleryStep): GalleryChange? =
        mutationLock.withLock { transitionLocked(id, event) }

    private suspend fun transitionLocked(id: String, event: GalleryStep): GalleryChange? {
        if (id in removingIds) return null
        val current = getTask(id) ?: return null
        val change = current.galleryChange(event, clockMs())
        if (event is GalleryStep.Commit && current.status == DownloadStatus.DOWNLOADING) {
            check(change.task != null) { "图集下载尚未完整保存" }
        }
        val next = change.task ?: return null
        if (next != current) save(next)
        return change
    }

    suspend fun updateDownloading(id: String, transform: (DownloadItem) -> DownloadItem): Boolean =
        updateIf(id, { it.status == DownloadStatus.DOWNLOADING }, transform)

    suspend fun updateIf(id: String, predicate: (DownloadItem) -> Boolean, transform: (DownloadItem) -> DownloadItem): Boolean =
        mutationLock.withLock { updateLocked(id, predicate, transform) }

    private suspend fun updateLocked(
        id: String,
        predicate: (DownloadItem) -> Boolean,
        transform: (DownloadItem) -> DownloadItem,
    ): Boolean {
        if (id in removingIds) return false
        val current = getTask(id) ?: return false
        if (!predicate(current)) return false
        val next = transform(current)
        if (next != current) save(next)
        return true
    }

    suspend fun save(task: DownloadItem, replaceGroup: Boolean = false): DownloadItem =
        repository.upsert(task, replaceGroup = replaceGroup).also { notifyChange() }

    fun notifyChange() {
        _changes.update { it + 1 }
    }
}

internal val DownloadItem.isRunnableGalleryTask: Boolean
    get() = kind.isGallery && (status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING)
