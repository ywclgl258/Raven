package com.raven.app.core.media.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Serial page-by-page comic/photo download engine backed by [DownloadStateRepository] (Room) and
 * [GalleryPageRepository] atomic `.part` + `book.json` / `complete` disk storage.
 *
 * Supports selective page ranges, priority/group management, typed [DownloadErrorCategory] +
 * `Retry-After` `RETRY_WAIT` scheduling, integrity audit, and targeted repair of missing/corrupt pages.
 */
class GalleryDownloadEngine(
    private val context: Context?,
    private val galleryPageRepository: GalleryPageRepository,
    private val storageRootManager: StorageRootManager,
    private val downloadStateRepository: DownloadStateRepository,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val networkAllowedProvider: () -> Boolean = { true },
    private val preferOriginalProvider: suspend (MediaItem) -> Boolean = { false },
    private val serviceStarter: (() -> Unit)? = null,
    private val notificationPrivacyProvider: () -> Boolean = { false },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val concurrencyProvider: suspend (SiteId) -> Int = { siteId ->
        galleryPageRepository.recommendedImageConcurrency(siteId)
    },
) {
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val retryTimerJobs = ConcurrentHashMap<String, Job>()
    private val maintenanceLock = Mutex()
    private val stateMutationLock = Mutex()
    private val removingIds = mutableSetOf<String>()

    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    internal fun isNotificationPrivacySensitive(): Boolean = notificationPrivacyProvider()

    val canRun: Boolean
        get() = galleryPageRepository.downloadsAllowed && networkAllowedProvider()

    fun downloadId(item: MediaItem): String = "${item.siteId.value}:${item.id}"

    suspend fun allTasks(): List<DownloadItem> =
        downloadStateRepository.observeAll().first().filter { it.kind != DownloadKind.VIDEO }

    suspend fun getTask(id: String): DownloadItem? =
        downloadStateRepository.getById(id)?.takeIf { it.kind != DownloadKind.VIDEO }

    suspend fun enqueue(
        item: MediaItem,
        selectedPages: Collection<Int>? = null,
        groupName: String = "",
        recheckSavedPages: Boolean = false,
        keepQueuedOnFailure: Boolean = false,
        preferOriginal: Boolean? = null,
    ): DownloadItem = withContext(dispatchers.io) {
        galleryPageRepository.checkDownloadsAllowed()
        require(item.kind.isGallery && item.id.isNotBlank()) { "仅支持图集或写真作品下载" }
        val normalizedPages = selectedPages?.map { page ->
            require(page > 0) { "页码必须大于零" }
            page
        }?.distinct()?.sorted()
        require(normalizedPages == null || normalizedPages.isNotEmpty()) { "请至少选择一页" }

        val id = downloadId(item)
        val kind = if (item.kind == MediaKind.PHOTO) DownloadKind.PHOTO else DownloadKind.COMIC
        val requestedQuality = GalleryDownloadQuality.fromPreference(preferOriginal)

        val queuedItem = stateMutationLock.withLock {
            galleryPageRepository.checkDownloadsAllowed()
            check(id !in removingIds) { "正在删除此图集，请稍后重试" }
            val previous = getTask(id)
            val previousQuality = GalleryDownloadQuality.fromValue(previous?.quality)
            check(previous == null || requestedQuality == null || requestedQuality == previousQuality) {
                "此图集已有使用其他画质的下载任务，请先删除该任务再更改画质"
            }
            if (previous != null && (previous.status in ACTIVE_STATUSES || activeJobs.containsKey(id))) {
                val existingSelection = previous.selectedPages.takeIf { it.isNotEmpty() }
                check(previous.status in ACTIVE_STATUSES && normalizedPages == existingSelection) {
                    "当前图集已有不同页码范围的下载任务，请先暂停再修改"
                }
                return@withLock previous
            }
            if (!recheckSavedPages &&
                normalizedPages == null &&
                previous?.status == DownloadStatus.COMPLETED &&
                previous.selectedPages.isEmpty() &&
                galleryPageRepository.isDownloaded(item.siteId, item.id, quality = previousQuality)
            ) {
                return@withLock previous
            }
            val quality = if (previous == null) {
                galleryPageRepository.resolveNewDownloadQuality(item, requestedQuality)
            } else {
                previousQuality
            }

            retryTimerJobs.remove(id)?.cancel()
            val now = clockMs()
            val requestedGroup = groupName.trim()
            val next = DownloadItem(
                id = id,
                siteId = item.siteId,
                mediaId = item.id,
                url = item.url,
                title = item.title,
                coverUrl = item.coverUrl,
                kind = kind,
                status = DownloadStatus.QUEUED,
                quality = quality?.value,
                groupName = requestedGroup,
                progressFraction = previous?.progressFraction ?: 0f,
                completedUnits = previous?.completedUnits ?: 0,
                totalUnits = previous?.totalUnits ?: (item.pageCount ?: 0),
                downloadedBytes = previous?.downloadedBytes ?: 0L,
                totalBytes = previous?.totalBytes,
                selectedPages = normalizedPages.orEmpty(),
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                priority = previous?.priority ?: 0,
                storageLocation = storageRootManager.activeLocation(),
                localPath = storageRootManager.layout().root.absolutePath,
                createdAt = previous?.createdAt ?: now,
                updatedAt = now,
            )
            val queued = downloadStateRepository.upsert(next, replaceGroup = requestedGroup.isNotEmpty())
            _changes.update { it + 1 }
            queued
        }

        if (queuedItem.status != DownloadStatus.COMPLETED && canRun) {
            startForegroundWorker(keepQueuedOnFailure = keepQueuedOnFailure)
        }
        queuedItem
    }

    suspend fun pause(id: String) = withContext(dispatchers.io) {
        pauseTask(id)
    }

    private suspend fun pauseTask(id: String, message: String? = null) {
        val job = stateMutationLock.withLock {
            if (id in removingIds) return
            retryTimerJobs.remove(id)?.cancel()
            updateIfLocked(id, predicate = { it.status in ACTIVE_STATUSES }) { task ->
                task.copy(
                    status = DownloadStatus.PAUSED,
                    errorCategory = null,
                    errorMessage = message,
                    retryAtEpochMs = null,
                    updatedAt = clockMs(),
                )
            }
            activeJobs[id]?.also { it.cancel() }
        }
        job?.join()
    }

    suspend fun resume(id: String): Boolean = withContext(dispatchers.io) {
        galleryPageRepository.checkDownloadsAllowed()
        val resumed = updateIf(id, predicate = { it.status in RESUMABLE_STATUSES }) { task ->
            task.copy(
                status = DownloadStatus.QUEUED,
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                updatedAt = clockMs(),
            )
        }
        if (resumed && canRun) startForegroundWorker()
        resumed
    }

    suspend fun retryFailed(id: String): Boolean = withContext(dispatchers.io) {
        galleryPageRepository.checkDownloadsAllowed()
        // CANCELLED is surfaced as "需处理" too; requeue it like a failure so the button works.
        val queued = updateIf(id, predicate = {
            it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
        }) { task ->
            task.copy(
                status = DownloadStatus.QUEUED,
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                updatedAt = clockMs(),
            )
        }
        if (queued && canRun) startForegroundWorker()
        queued
    }

    suspend fun remove(id: String, sourceRoot: String = "") = withContext(dispatchers.io + NonCancellable) {
        maintenanceLock.withLock {
            val (task, job) = stateMutationLock.withLock {
                val current = getTask(id)
                if (current != null) {
                    removingIds.add(id)
                    retryTimerJobs.remove(id)?.cancel()
                }
                current to activeJobs[id]
            }
            if (task == null) return@withLock
            try {
                job?.cancelAndJoin()
                galleryPageRepository.removeDownload(
                    siteId = task.siteId,
                    mediaId = task.mediaId,
                    sourceRoot = sourceRoot,
                    knownRoot = task.localPath.orEmpty(),
                )
                downloadStateRepository.delete(id)
                _changes.update { it + 1 }
            } finally {
                stateMutationLock.withLock { removingIds.remove(id) }
            }
        }
    }

    suspend fun movePriority(id: String, delta: Int) = withContext(dispatchers.io) {
        if (delta == 0) return@withContext
        stateMutationLock.withLock {
            val queue = allTasks()
                .filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELLED }
                .sortedWith(compareByDescending<DownloadItem> { it.priority }.thenBy { it.createdAt })
                .toMutableList()
            val from = queue.indexOfFirst { it.id == id }
            val to = from + delta
            if (from !in queue.indices || to !in queue.indices) return@withLock
            val moved = queue.removeAt(from)
            queue.add(to, moved)
            queue.forEachIndexed { idx, item ->
                val newPriority = queue.size - idx
                if (item.priority != newPriority) {
                    downloadStateRepository.updatePriority(item.id, newPriority)
                }
            }
            _changes.update { it + 1 }
        }
    }

    suspend fun prioritize(id: String) = withContext(dispatchers.io) {
        stateMutationLock.withLock {
            val highest = allTasks().maxOfOrNull { it.priority } ?: 0
            downloadStateRepository.updatePriority(id, highest + 1)
            _changes.update { it + 1 }
        }
    }

    suspend fun setGroup(id: String, groupName: String) = withContext(dispatchers.io) {
        downloadStateRepository.updateGroupName(id, groupName.trim())
        _changes.update { it + 1 }
    }

    suspend fun inspect(id: String): GalleryAudit = withContext(dispatchers.io) {
        val task = getTask(id) ?: error("下载任务不存在")
        galleryPageRepository.auditDownload(task.siteId, task.mediaId, task.localPath.orEmpty())
    }

    /**
     * Audits the write target for [id]: if any pages are missing or corrupt, re-queues ONLY the
     * damaged subset; if every page is valid, commits the `complete` marker immediately.
     */
    suspend fun repair(id: String): DownloadItem = withContext(dispatchers.io) {
        maintenanceLock.withLock {
            galleryPageRepository.checkDownloadsAllowed()
            val task = getTask(id) ?: error("下载任务不存在")
            check(activeJobs[id]?.isActive != true) { "请先暂停当前任务再修复" }
            val layout = galleryPageRepository.downloadLayout()
            val item = task.toGalleryMediaItem()
            val selectedPages = task.selectedPages.distinct().sorted()
            val quality = GalleryDownloadQuality.fromValue(task.quality)
            val audit = galleryPageRepository.auditWriteTarget(task.siteId, task.mediaId, layout, quality)
                ?: return@withLock enqueue(
                    item,
                    selectedPages = selectedPages.takeIf { it.isNotEmpty() },
                    recheckSavedPages = true,
                )
            val damaged = (audit.missingPages + audit.corruptPages).distinct().sorted()
            if (selectedPages.isEmpty()) {
                if (!audit.isComplete && damaged.isNotEmpty()) {
                    return@withLock enqueue(item, selectedPages = damaged, recheckSavedPages = true)
                }
                return@withLock markRepairedComplete(task, audit, layout, emptyList(), audit.validPages.size)
            }

            // A selective task must never widen to the whole book: only pages the user picked are
            // eligible for repair, and a fully valid selection is complete without the book marker.
            val validSet = audit.validPages.toSet()
            if (!selectedPages.all { it in validSet }) {
                return@withLock enqueue(item, selectedPages = selectedPages, recheckSavedPages = true)
            }
            markRepairedComplete(task, audit, layout, selectedPages, selectedPages.size)
        }
    }

    private suspend fun markRepairedComplete(
        task: DownloadItem,
        audit: GalleryAudit,
        layout: StorageLayout,
        selection: List<Int>,
        completedUnits: Int,
    ): DownloadItem {
        galleryPageRepository.commitDownload(
            siteId = task.siteId,
            mediaId = task.mediaId,
            layout = layout,
            requestedPages = if (selection.isEmpty()) audit.validPages.toSet() else selection.toSet(),
            quality = GalleryDownloadQuality.fromValue(task.quality),
        )
        writeCompletedSidecar(task, audit, layout, completedPages = completedUnits)
        val repaired = task.copy(
            status = DownloadStatus.COMPLETED,
            progressFraction = 1f,
            completedUnits = completedUnits,
            totalUnits = if (selection.isEmpty()) audit.totalPages else selection.size,
            downloadedBytes = audit.totalBytes,
            selectedPages = selection,
            errorCategory = null,
            errorMessage = null,
            retryAtEpochMs = null,
            storageLocation = layout.location,
            localPath = layout.root.absolutePath,
            updatedAt = clockMs(),
        )
        val projected = downloadStateRepository.upsert(repaired)
        _changes.update { it + 1 }
        return projected
    }

    suspend fun waitForNetwork() = withContext(dispatchers.io) {
        if (!networkAllowedProvider()) {
            activeJobs.values.toList().forEach { it.cancelAndJoin() }
        }
    }

    suspend fun resumePending(): Boolean = withContext(dispatchers.io) {
        val tasks = allTasks()
        tasks.filter { it.status == DownloadStatus.RETRY_WAIT }.forEach(::scheduleRetryTimer)
        if (canRun && tasks.any { it.isRunnable }) {
            runCatching { startForegroundWorker(keepQueuedOnFailure = true) }.getOrDefault(false)
        } else {
            true
        }
    }

    suspend fun pauseForTimeout() = withContext(dispatchers.io + NonCancellable) {
        allTasks().filter { it.status in ACTIVE_STATUSES }.forEach { task ->
            pauseTask(task.id, message = "系统后台下载时限已到，点击继续即可恢复")
        }
    }

    suspend fun hasPendingRunnable(): Boolean = stateMutationLock.withLock {
        allTasks().any { it.id !in removingIds && it.isRunnable }
    }

    private val DownloadItem.isRunnable: Boolean
        get() = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING

    /**
     * Drains all active gallery writers while storage migration runs, restoring interrupted tasks
     * to `QUEUED` without touching user-paused tasks.
     */
    suspend fun <T> withWritersStopped(block: suspend () -> T): T = maintenanceLock.withLock {
        val running = stateMutationLock.withLock { activeJobs.toMap() }
        for ((id, job) in running) {
            job.cancelAndJoin()
            updateIf(id, predicate = { it.status == DownloadStatus.DOWNLOADING }) {
                it.copy(status = DownloadStatus.QUEUED, updatedAt = clockMs())
            }
        }
        block()
    }

    /**
     * Claims and starts the highest-priority runnable task serially (at most 1 active book at a time).
     * Invoked by [GalleryDownloadService] pump loop (or directly by tests).
     */
    suspend fun launchNext(workerScope: CoroutineScope): Job? {
        if (!canRun || activeJobs.isNotEmpty()) return null
        val job = stateMutationLock.withLock {
            if (!canRun || activeJobs.isNotEmpty()) return@withLock null
            val candidate = allTasks()
                .filter { it.id !in removingIds && it.isRunnable }
                .sortedWith(compareByDescending<DownloadItem> { it.priority }.thenBy { it.createdAt })
                .firstOrNull() ?: return@withLock null
            val layout = galleryPageRepository.downloadLayout()
            val started = candidate.copy(
                status = DownloadStatus.DOWNLOADING,
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                storageLocation = layout.location,
                localPath = layout.root.absolutePath,
                updatedAt = clockMs(),
            )
            downloadStateRepository.upsert(started)
            _changes.update { it + 1 }
            val claimedJob = workerScope.launch(start = CoroutineStart.LAZY) {
                executeTask(started, layout)
            }
            activeJobs[started.id] = claimedJob
            claimedJob.invokeOnCompletion { activeJobs.remove(started.id, claimedJob) }
            claimedJob
        }
        job?.start()
        return job
    }

    private class RetryWaitSignal(val failure: ClassifiedDownloadFailure) : Exception(failure.message)

    private suspend fun executeTask(task: DownloadItem, layout: StorageLayout) {
        var stage = DownloadStage.PREPARING
        val mediaItem = task.toGalleryMediaItem()
        try {
            val job = currentCoroutineContext()[Job]
            val isCurrent = stateMutationLock.withLock {
                canRun && task.id !in removingIds && activeJobs[task.id] === job &&
                    getTask(task.id)?.status == DownloadStatus.DOWNLOADING
            }
            if (!isCurrent) return
            currentCoroutineContext().ensureActive()
            val quality = GalleryDownloadQuality.fromValue(task.quality)
            val detail = retryTransient(task.id, stage) {
                galleryPageRepository.prepareDownload(mediaItem, layout, quality)
            }
            val requestedPages = if (task.selectedPages.isNotEmpty()) {
                task.selectedPages.distinct().sorted()
            } else {
                (1..detail.pageCount).toList()
            }
            check(requestedPages.isNotEmpty() && requestedPages.all { it in 1..detail.pageCount }) {
                "所选页码超出本图集范围 (1..${detail.pageCount})"
            }
            val preferOriginal = quality?.preferOriginal ?: try {
                preferOriginalProvider(mediaItem)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                RavenLog.w("GalleryDownloadEngine", "Unable to read image preference", error)
                false
            }
            val totalRequested = requestedPages.size
            var completedCount = 0
            var totalBytes = 0L

            updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                current.copy(
                    completedUnits = 0,
                    totalUnits = totalRequested,
                    progressFraction = 0f,
                    updatedAt = clockMs(),
                )
            }

            val workerCount = concurrencyProvider(task.siteId)
                .coerceIn(1, MAX_PAGE_WORKERS)
                .coerceAtMost(requestedPages.size)
            val nextIdx = AtomicInteger(0)
            val progressLock = Mutex()
            stage = DownloadStage.DOWNLOADING_PAGE

            coroutineScope {
                repeat(workerCount) { workerIndex ->
                    launch {
                        if (workerIndex > 0) {
                            delay(workerIndex * WORKER_STAGGER_DELAY_MS)
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val idx = nextIdx.getAndIncrement()
                            if (idx >= requestedPages.size) break
                            val pageIndex = requestedPages[idx]
                            val (_, pageBytes) = retryTransient(task.id, stage) {
                                galleryPageRepository.downloadPage(
                                    detail = detail,
                                    pageIndex = pageIndex,
                                    layout = layout,
                                    preferOriginal = preferOriginal,
                                    quality = quality,
                                )
                            }
                            progressLock.withLock {
                                completedCount += 1
                                totalBytes += pageBytes
                                val fraction = (completedCount.toFloat() / totalRequested.toFloat()).coerceIn(0f, 1f)
                                updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                                    current.copy(
                                        completedUnits = completedCount.coerceAtMost(totalRequested),
                                        totalUnits = totalRequested,
                                        progressFraction = fraction,
                                        downloadedBytes = maxOf(current.downloadedBytes, totalBytes),
                                        errorCategory = null,
                                        errorMessage = null,
                                        updatedAt = clockMs(),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            stage = DownloadStage.COMMITTING
            val audit = galleryPageRepository.commitDownload(
                siteId = task.siteId,
                mediaId = task.mediaId,
                layout = layout,
                requestedPages = requestedPages.toSet(),
                quality = quality,
            )
            if (audit.isComplete) {
                runCatching { writeCompletedSidecar(task, audit, layout) }
            }
            // A selective task reports its picked subset; a whole-book repair that fills the last
            // gaps must keep reporting the full book even though it was enqueued as a subset.
            val selective = task.selectedPages.isNotEmpty() && !audit.isComplete
            val completedUnitsForTask = if (selective) {
                requestedPages.count { it in audit.validPages }
            } else {
                audit.validPages.size
            }
            val totalUnitsForTask = if (selective) totalRequested else audit.totalPages
            val didComplete = updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                current.copy(
                    status = DownloadStatus.COMPLETED,
                    progressFraction = if (totalUnitsForTask > 0) {
                        (completedUnitsForTask.toFloat() / totalUnitsForTask.toFloat()).coerceIn(0f, 1f)
                    } else {
                        1f
                    },
                    completedUnits = completedUnitsForTask,
                    totalUnits = totalUnitsForTask,
                    downloadedBytes = audit.totalBytes,
                    selectedPages = if (audit.isComplete) emptyList() else requestedPages,
                    errorCategory = null,
                    errorMessage = null,
                    retryAtEpochMs = null,
                    updatedAt = clockMs(),
                )
            }
            if (didComplete) {
                val notificationPages = if (selective) completedUnitsForTask else audit.validPages.size
                val pageSummary = "$notificationPages 页"
                val detail = if (audit.totalBytes > 0L) {
                    "$pageSummary · ${DownloadNotifications.formatBytes(audit.totalBytes)}"
                } else {
                    pageSummary
                }
                DownloadNotifications.notifyDownloadCompleted(
                    context = context,
                    downloadId = task.id,
                    title = task.title,
                    isVideo = false,
                    detail = detail,
                    privacySensitive = notificationPrivacyProvider(),
                )
            }
        } catch (waitSignal: RetryWaitSignal) {
            val updated = updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                current.copy(
                    status = DownloadStatus.RETRY_WAIT,
                    errorCategory = waitSignal.failure.category,
                    errorMessage = waitSignal.failure.message,
                    retryAtEpochMs = waitSignal.failure.retryAtEpochMs,
                    updatedAt = clockMs(),
                )
            }
            if (updated) {
                getTask(task.id)?.takeIf { it.status == DownloadStatus.RETRY_WAIT }?.let(::scheduleRetryTimer)
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable + dispatchers.io) {
                updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                    current.copy(status = DownloadStatus.QUEUED, updatedAt = clockMs())
                }
            }
            throw ce
        } catch (error: Throwable) {
            val classified = DownloadErrorClassifier.classify(error, stage, clockMs())
            val didFail = updateIf(task.id, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                current.copy(
                    status = DownloadStatus.FAILED,
                    errorCategory = classified.category,
                    errorMessage = classified.message,
                    retryAtEpochMs = null,
                    updatedAt = clockMs(),
                )
            }
            if (didFail) {
                DownloadNotifications.notifyDownloadFailed(
                    context = context,
                    downloadId = task.id,
                    title = task.title,
                    isVideo = false,
                    errorDetail = classified.message,
                    privacySensitive = notificationPrivacyProvider(),
                )
            }
        }
    }

    private suspend fun <T> retryTransient(
        taskId: String,
        stage: DownloadStage,
        block: suspend () -> T,
    ): T {
        for (attempt in 1..DownloadErrorClassifier.MAX_ATTEMPTS) {
            try {
                return block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                val now = clockMs()
                val failure = DownloadErrorClassifier.classify(error, stage, now)
                if (!failure.retryable || attempt == DownloadErrorClassifier.MAX_ATTEMPTS) {
                    if (failure.retryable && failure.retryAtEpochMs != null &&
                        DownloadErrorClassifier.automaticDelayMs(failure, now) == null
                    ) {
                        throw RetryWaitSignal(failure)
                    }
                    throw error
                }
                val autoDelay = DownloadErrorClassifier.automaticDelayMs(failure, now)
                    ?: throw RetryWaitSignal(failure)
                val waitMs = if (failure.retryAtEpochMs != null) autoDelay else DownloadErrorClassifier.backoffMs(attempt)
                updateIf(taskId, predicate = { it.status == DownloadStatus.DOWNLOADING }) { current ->
                    current.copy(
                        errorCategory = failure.category,
                        errorMessage = "${failure.message}；将自动重试 ${attempt + 1} / ${DownloadErrorClassifier.MAX_ATTEMPTS}",
                        updatedAt = clockMs(),
                    )
                }
                delay(waitMs)
            }
        }
        error("Unreachable retry loop termination")
    }

    private fun scheduleRetryTimer(task: DownloadItem) {
        val targetRetryAt = task.retryAtEpochMs ?: return
        val delayMs = (targetRetryAt - clockMs()).coerceAtLeast(0L)
        context?.let { appContext ->
            runCatching { GalleryRetryWakeupWorker.schedule(appContext, task.id, delayMs) }
        }
        val job = applicationScope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
            delay(delayMs)
            // Conditional transition: never overwrite a task that the user manually paused or deleted.
            val requeued = updateIf(
                id = task.id,
                predicate = { it.status == DownloadStatus.RETRY_WAIT && it.retryAtEpochMs == targetRetryAt },
            ) { current ->
                current.copy(
                    status = DownloadStatus.QUEUED,
                    errorCategory = null,
                    errorMessage = null,
                    retryAtEpochMs = null,
                    updatedAt = clockMs(),
                )
            }
            if (requeued && canRun) {
                runCatching { startForegroundWorker(keepQueuedOnFailure = true) }
            }
        }
        if (retryTimerJobs.putIfAbsent(task.id, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { retryTimerJobs.remove(task.id, job) }
        job.start()
    }

    private suspend fun updateIf(
        id: String,
        predicate: (DownloadItem) -> Boolean,
        transform: (DownloadItem) -> DownloadItem,
    ): Boolean = stateMutationLock.withLock {
        updateIfLocked(id, predicate, transform)
    }

    private suspend fun updateIfLocked(
        id: String,
        predicate: (DownloadItem) -> Boolean,
        transform: (DownloadItem) -> DownloadItem,
    ): Boolean {
        if (id in removingIds) return false
        val current = getTask(id) ?: return false
        if (!predicate(current)) return false
        val updated = transform(current)
        if (updated != current) {
            downloadStateRepository.upsert(updated)
            _changes.update { it + 1 }
        }
        return true
    }

    private fun writeCompletedSidecar(
        task: DownloadItem,
        audit: GalleryAudit,
        layout: StorageLayout,
        completedPages: Int = audit.validPages.size,
    ) = storageRootManager.writeComicSidecar(
        task.completedGallerySidecar(audit, completedPages, clockMs(), layout.root.absolutePath),
        layout = layout,
    )

    private fun startForegroundWorker(keepQueuedOnFailure: Boolean = false): Boolean {
        serviceStarter?.let {
            it.invoke()
            return true
        }
        val appContext = context?.applicationContext ?: return false
        return try {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, GalleryDownloadService::class.java),
            )
            true
        } catch (e: Exception) {
            if (!keepQueuedOnFailure) {
                applicationScope.launch(dispatchers.io) {
                    allTasks().filter { it.status == DownloadStatus.QUEUED }.forEach { task ->
                        updateIf(task.id, predicate = { it.status == DownloadStatus.QUEUED }) { current ->
                            current.copy(
                                status = if (galleryPageRepository.downloadsAllowed) DownloadStatus.PAUSED else DownloadStatus.QUEUED,
                                errorMessage = "系统暂时限制后台下载，请回到下载中心点击继续",
                                updatedAt = clockMs(),
                            )
                        }
                    }
                }
            }
            false
        }
    }

    companion object {
        private val ACTIVE_STATUSES = setOf(
            DownloadStatus.QUEUED,
            DownloadStatus.DOWNLOADING,
            DownloadStatus.RETRY_WAIT,
        )
        private val RESUMABLE_STATUSES = setOf(
            DownloadStatus.PAUSED,
            DownloadStatus.FAILED,
            DownloadStatus.RETRY_WAIT,
        )
        const val MAX_PAGE_WORKERS: Int = 3
        private const val WORKER_STAGGER_DELAY_MS: Long = 80L
    }
}
