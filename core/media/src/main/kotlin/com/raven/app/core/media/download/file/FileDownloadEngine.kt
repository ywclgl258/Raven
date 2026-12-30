package com.raven.app.core.media.download.file

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.common.OfflineNaming
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.ACTIVE_FILE_DOWNLOAD_STATUSES
import com.raven.app.core.media.download.DownloadBatch
import com.raven.app.core.media.download.DownloadErrorClassifier
import com.raven.app.core.media.download.DownloadFailureLedger
import com.raven.app.core.media.download.DownloadQueueEntry
import com.raven.app.core.media.download.DownloadRetryWait
import com.raven.app.core.media.download.DownloadSchedule
import com.raven.app.core.media.download.DownloadStage
import com.raven.app.core.media.download.ScheduleAction
import com.raven.app.core.media.download.ScheduleEvent
import com.raven.app.core.media.download.orderedForDownload
import com.raven.app.core.media.download.retryDownload
import com.raven.app.core.media.download.scheduleDownload
import com.raven.app.core.media.download.withDownloadFallback
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.atomicWriteText
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.SiteId
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sequential unit downloader for audio tracks and novel chapters. Produces normal
 * [DownloadItem] rows (`kind = AUDIO/NOVEL`) so pause/resume/delete/notifications and the
 * downloads UI work without a dedicated engine.
 */
class FileDownloadEngine(
    private val storage: StorageRootManager,
    private val repository: DownloadStateRepository,
    private val scope: CoroutineScope,
    private val sources: List<FileDownloadSource>,
    private val onCompleted: (DownloadItem) -> Unit = {},
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val networkAllowed: () -> Boolean = { true },
    private val scheduleRetry: (String, Long) -> Unit = { _, _ -> },
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val mutations = Mutex()

    private suspend fun <T> mutate(action: suspend () -> T): T =
        withContext(dispatchers.io) { mutations.withLock { action() } }

    private fun source(kind: DownloadKind): FileDownloadSource? = sources.firstOrNull { it.supports(kind) }

    fun downloadId(spec: FileDownloadSpec): String = "${spec.siteId.value}:${spec.mediaId}"

    suspend fun enqueue(spec: FileDownloadSpec, priority: Int = 0): DownloadItem = mutate {
        require(spec.units.isNotEmpty()) { "没有可下载的内容" }
        require(spec.units.validFileNames { it.fileName }) { "下载文件名无效" }
        require(source(spec.kind) != null) { "暂不支持该类型的离线下载" }
        storage.requireDownloadSpace()
        val id = downloadId(spec)
        jobs[id]?.cancelAndJoin()
        val now = nextFileGeneration(clockMs(), repository.getById(id)?.createdAt)
        val item = DownloadItem(
            id = id,
            siteId = spec.siteId,
            mediaId = spec.mediaId,
            url = spec.url.ifBlank { spec.units.firstOrNull()?.url.orEmpty() },
            title = spec.title,
            coverUrl = spec.coverUrl,
            kind = spec.kind,
            status = DownloadStatus.QUEUED,
            groupName = spec.groupName,
            totalUnits = spec.units.size,
            priority = priority,
            storageLocation = storage.activeLocation(),
            createdAt = now,
            updatedAt = now,
            tags = spec.tags,
        )
        val expectedBytes = writeManifest(spec, item.storageLocation)
        val queued = repository.upsert(item, replaceGroup = spec.groupName.isNotBlank())
        val plan = queued.plan(ScheduleEvent.RECOVER)
        if (plan.action == ScheduleAction.START) start(queued, plan, Prepared(spec, queued.storageLocation, expectedBytes))
        queued
    }

    private fun DownloadItem.plan(
        event: ScheduleEvent,
        policyAllowed: Boolean = true,
        expectedDeadline: Long? = null,
        owner: DownloadItem? = null,
    ) = scheduleDownload(
        event, clockMs(), jobs.containsKey(id), policyAllowed && networkAllowed(),
        storage.canWriteDownloads, expectedDeadline, owner,
    )

    suspend fun resume(id: String): Boolean = mutate {
        val item = repository.getById(id) ?: return@mutate false
        resumeLocked(item, ScheduleEvent.RESUME)
    }

    private suspend fun resumeLocked(item: DownloadItem, event: ScheduleEvent): Boolean {
        val plan = item.plan(event)
        if (plan.action == ScheduleAction.IGNORE) return false
        storage.checkDownloadsAllowed()
        val prepared = restore(item, requeue = true) ?: return false
        if (plan.action == ScheduleAction.START) start(item, plan, prepared)
        return true
    }

    private data class Prepared(val spec: FileDownloadSpec, val location: StorageLocation, val expectedBytes: Long?)

    private suspend fun restore(item: DownloadItem, requeue: Boolean = false): Prepared? {
        val layout = storage.layout()
        val folder = folderFor(item.siteId, item.mediaId, item.kind, layout)
        val manifest = decodeDownloadManifest(File(folder, OFFLINE_FILE_MANIFEST_NAME))
        when (item.restorePlan(manifest, layout.location, requeue)) {
            FileRestore.FAIL -> {
                repository.transitionFile(item, status = DownloadStatus.FAILED, message = "下载清单缺失或损坏，请重新添加下载")
                return null
            }
            FileRestore.QUEUE -> if (!repository.transitionFile(item, layout.location, DownloadStatus.QUEUED)) return null
            FileRestore.MOVE -> if (!repository.transitionFile(item, layout.location)) return null
            FileRestore.READY -> Unit
        }
        val spec = checkNotNull(manifest).toDownloadSpec(item)
        return Prepared(spec, layout.location, FileManifestPlan.resolve(emptyList(), spec.units).expectedBytes)
    }

    suspend fun onNetworkChanged(allowed: Boolean) = mutate {
        if (!allowed) {
            cancelAll()
            pendingFiles().forEach { stopLocked(it.id, ScheduleEvent.INTERRUPT) }
        } else {
            // Cold recovery queues only rows. Large manifests are loaded once admitted.
            pendingFiles().map { DownloadQueueEntry(it, it.priority, it.createdAt) }.orderedForDownload().forEach { item ->
                val plan = item.plan(ScheduleEvent.RECOVER)
                if (plan.action != ScheduleAction.IGNORE) start(item, plan)
            }
        }
    }

    /**
     * Keep WorkManager alive until this exact file has left the runnable queue.
     * The process may have died between a deadline and a QUEUED or DOWNLOADING write.
     */
    internal suspend fun resumeFromWakeup(id: String, policyAllowed: Boolean): Boolean {
        val (owner, job) = mutate {
            val item = repository.getById(id) ?: return@mutate null
            val plan = item.plan(ScheduleEvent.WAKE, policyAllowed)
            item to when (plan.action) {
                ScheduleAction.START -> start(item, plan)
                ScheduleAction.JOIN -> jobs[id]
                else -> null
            }
        } ?: return true
        // Never retain the mutation lock while waiting for pause, removal or a policy change.
        job?.join()
        return mutate {
            repository.getById(id)?.plan(ScheduleEvent.CHECK, owner = owner)?.action != ScheduleAction.RETRY_LATER
        }
    }

    private suspend fun pendingFiles() =
        DownloadBatch.PENDING_FILES.select(repository.observeByStatuses(ACTIVE_FILE_DOWNLOAD_STATUSES).first())

    private suspend fun stopLocked(id: String, event: ScheduleEvent) {
        jobs[id]?.cancelAndJoin()
        val item = repository.getById(id) ?: return
        when (item.plan(event).action) {
            ScheduleAction.PAUSE -> repository.transitionFile(item, status = DownloadStatus.PAUSED)
            ScheduleAction.QUEUE -> repository.transitionFile(item, status = DownloadStatus.QUEUED)
            else -> Unit
        }
    }

    suspend fun pause(id: String) = mutate { stopLocked(id, ScheduleEvent.PAUSE) }

    suspend fun pauseAll() = mutate {
        cancelAll()
        pendingFiles().forEach { stopLocked(it.id, ScheduleEvent.PAUSE) }
    }

    suspend fun resumeAll() = mutate {
        DownloadBatch.RESUME_FILES.select(repository.observeByStatus(DownloadStatus.PAUSED).first())
            .forEach { resumeLocked(it, ScheduleEvent.RESUME) }
    }

    suspend fun retryFailed(id: String): Boolean = mutate {
        val item = repository.getById(id) ?: return@mutate false
        resumeLocked(item, ScheduleEvent.RETRY)
    }

    suspend fun delete(id: String, sourceRoot: String = "") {
        deleteIfEligible(id, sourceRoot) { true }
    }

    internal suspend fun deleteIfEligible(
        id: String,
        sourceRoot: String = "",
        canDelete: (DownloadItem) -> Boolean,
    ): Boolean = mutate {
        val item = repository.getById(id)?.takeIf { it.kind.offlineMedia && canDelete(it) } ?: return@mutate false
        jobs[id]?.cancelAndJoin()
        val layout = if (sourceRoot.isBlank() || sourceRoot == item.localPath) {
            storage.layoutOf(item.storageLocation)
        } else {
            storage.resolveSourceLayout(sourceRoot)
        }
        val folder = folderFor(item.siteId, item.mediaId, item.kind, layout)
        check(!folder.exists() || folder.deleteRecursively()) { "离线文件未能完整删除，请重试" }
        repository.delete(id)
        true
    }

    fun cancelAll() = jobs.values.forEach { it.cancel() }

    private fun start(item: DownloadItem, initial: DownloadSchedule, prepared: Prepared? = null): Job {
        val id = item.id
        val permit = FilePermit(item.priority, item.createdAt)
        if (initial.action == ScheduleAction.START) permit.reserve()
        val job = scope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
            var plan = initial
            var deadline = item.retryAtEpochMs.takeIf { item.status == DownloadStatus.RETRY_WAIT }
            while (true) {
                when (plan.action) {
                    ScheduleAction.WAIT -> {
                        withDownloadFallback("FileDownload", "Unable to schedule download retry", Unit) {
                            scheduleRetry(id, plan.waitMs)
                        }
                        delay(plan.waitMs)
                    }
                    ScheduleAction.START -> try {
                        permit.acquire()
                        val current = repository.getById(id) ?: return@launch
                        val claim = current.plan(ScheduleEvent.CLAIM, expectedDeadline = deadline, owner = item)
                        if (claim.action != ScheduleAction.CLAIM) return@launch
                        run(current, prepared, permit)
                        return@launch
                    } catch (wait: DownloadRetryWait) {
                        currentCoroutineContext().ensureActive()
                        val failure = wait.failure
                        deadline = requireNotNull(failure.retryAtEpochMs)
                        DownloadFailureLedger.record(failure.category)
                        if (!repository.updateFileRun(item, DownloadStatus.RETRY_WAIT, failure.category, failure.message, deadline)) {
                            return@launch
                        }
                    } finally {
                        permit.release()
                    }
                    else -> return@launch
                }
                currentCoroutineContext().ensureActive()
                plan = repository.getById(id)?.plan(ScheduleEvent.TIMER, expectedDeadline = deadline, owner = item) ?: return@launch
            }
        }
        jobs[id] = job
        job.invokeOnCompletion {
            jobs.remove(id, job)
            // A parent can cancel the lazy job before it enters the try/finally.
            permit.release()
        }
        job.start()
        return job
    }

    private suspend fun run(item: DownloadItem, prepared: Prepared?, permit: FilePermit) {
        val id = item.id
        try {
            val (spec, location, expectedBytes) = prepared ?: restore(item) ?: return
            val fetch = checkNotNull(source(spec.kind))
            val layout = storage.ensure(location)
            val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, layout).apply { mkdirs() }
            suspend fun transfer(index: Int): Boolean {
                val unit = spec.units[index]
                return fetchUnit(item, fetch, unit, File(folder, unit.fileName), permit)
            }
            val completed = if (repository.supportsFileExecutor) {
                executeNative(item, spec.units, folder, layout.location, expectedBytes, permit, ::transfer)
            } else {
                executeWithDao(item, spec.units, folder, layout.location, expectedBytes, ::transfer)
            }
            if (!completed) return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (wait: DownloadRetryWait) {
            throw wait
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = DownloadErrorClassifier.classify(error, nowMs = clockMs())
            DownloadFailureLedger.record(failure.category)
            RavenLog.w("FileDownload", "Offline ${item.kind.name} download failed (${failure.category})")
            repository.updateFileRun(item, DownloadStatus.FAILED, failure.category, failure.message, failure.retryAtEpochMs)
            return
        }
        withDownloadFallback("FileDownload", "Unable to notify download completion", Unit) {
            repository.getById(id)?.takeIf {
                it.plan(ScheduleEvent.PUBLISHED, owner = item).action == ScheduleAction.NOTIFY
            }?.let(onCompleted)
        }
    }

    private suspend fun executeNative(
        item: DownloadItem,
        units: List<FileUnit>,
        folder: File,
        location: StorageLocation,
        expectedBytes: Long?,
        permit: FilePermit,
        transfer: suspend (Int) -> Boolean,
    ): Boolean {
        val run = permit.startExecution {
            NativeScheduling.startFile(
                item.id, item.kind.name, item.createdAt, folder.absolutePath, location.name, units.size, expectedBytes,
            )
        }
        try {
            var refill: Int? = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val batch = refill?.let { start ->
                    units.subList(start, start + minOf(PROBE_WINDOW, units.size - start))
                        .map { NativeScheduling.FileUnit(it.fileName, it.expectedBytes) }
                }.orEmpty()
                val next = NativeScheduling.probeFile(run, networkAllowed(), batch)
                currentCoroutineContext().ensureActive()
                if (!repository.saveFileStep(run, clockMs())) return false
                currentCoroutineContext().ensureActive()
                refill = next.done.takeIf { next.refill }
                when (FileAction.entries[next.action]) {
                    FileAction.QUEUE -> return false
                    FileAction.FETCH -> if (!transfer(next.done)) return false
                    FileAction.FAILED -> error("下载文件不完整")
                    FileAction.ADVANCE -> continue
                    FileAction.COMPLETE -> return true
                }
            }
        } finally {
            permit.closeExecution(run)
        }
    }

    private suspend fun executeWithDao(
        item: DownloadItem,
        units: List<FileUnit>,
        folder: File,
        location: StorageLocation,
        expectedBytes: Long?,
        transfer: suspend (Int) -> Boolean,
    ): Boolean {
        if (!repository.updateFileRun(item, DownloadStatus.DOWNLOADING)) return false
        var checkpoint: FileCheckpoint? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val next = units.inspectFiles(folder, checkpoint, networkAllowed())
            currentCoroutineContext().ensureActive()
            when (next.action) {
                FileAction.QUEUE -> {
                    repository.updateFileRun(item, DownloadStatus.QUEUED)
                    return false
                }
                FileAction.FETCH -> {
                    val row = repository.getById(item.id) ?: return false
                    if (row.plan(ScheduleEvent.CONTINUE, owner = item).action != ScheduleAction.CLAIM) return false
                    if (!transfer(next.done)) return false
                }
                FileAction.FAILED -> error("下载文件不完整")
                FileAction.ADVANCE, FileAction.COMPLETE -> {
                    val saved = repository.saveFileCheckpoint(item, location) {
                        if (next.action == FileAction.COMPLETE) {
                            completeFile(item.id, location, folder.absolutePath, next.done, next.bytes, expectedBytes)
                        } else {
                            updateProgress(item.id, next.fraction, next.done, units.size, next.bytes, expectedBytes)
                            true
                        }
                    }
                    if (!saved || next.action == FileAction.COMPLETE) return saved
                }
            }
            checkpoint = next
        }
    }

    private suspend fun fetchUnit(
        item: DownloadItem,
        source: FileDownloadSource,
        unit: FileUnit,
        file: File,
        permit: FilePermit,
    ): Boolean {
        return retryDownload(file = true, DownloadStage.DOWNLOADING_PAGE, clockMs, onRetry = { retry ->
            val failure = retry.failure
            if (!repository.updateFileRun(item, DownloadStatus.DOWNLOADING, failure.category, retry.message, failure.retryAtEpochMs)) {
                return false
            }
            if (retry.waitMs > 0L) {
                permit.release()
                delay(retry.waitMs)
                permit.acquire()
            }
            val row = repository.getById(item.id) ?: return false
            val next = row.plan(ScheduleEvent.CONTINUE, expectedDeadline = failure.retryAtEpochMs, owner = item)
            if (next.action != ScheduleAction.CLAIM) return false
            if (!repository.updateFileRun(item, DownloadStatus.DOWNLOADING)) return false
        }) {
            if (!networkAllowed()) {
                repository.updateFileRun(item, DownloadStatus.QUEUED)
                return false
            }
            check(source.fetch(item.siteId, unit, file)) { "下载文件不完整" }
            true
        }
    }

    /** Resolves the per-item folder under the audio/novel root: `site/media`. */
    internal fun folderFor(siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout): File {
        val root = if (kind == DownloadKind.AUDIO) layout.audioDir else layout.novelDir
        if (kind == DownloadKind.NOVEL) {
            return File(File(root, OfflineNaming.token(siteId.value)), OfflineNaming.token(mediaId))
        }
        return File(File(root, StorageRootManager.safeFileName(siteId.value)), StorageRootManager.sha256Hex(mediaId))
    }

    private fun writeManifest(spec: FileDownloadSpec, location: StorageLocation): Long? {
        val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, storage.ensure(location)).apply { mkdirs() }
        val file = File(folder, OFFLINE_FILE_MANIFEST_NAME)
        val existing = decodeDownloadManifest(file)?.takeIf {
            it.siteId == spec.siteId.value && it.mediaId == spec.mediaId && it.kind == spec.kind.name
        }
        val previous = existing?.units.orEmpty().safePreviousUnits()
        // A full catalog restores chapter order even if a later volume was downloaded first.
        val old = if (spec.kind == DownloadKind.NOVEL && previous.isNotEmpty()) {
            val requested = spec.units.mapTo(hashSetOf()) { it.key }
            previous.takeUnless { units -> units.all { it.key in requested } }.orEmpty()
        } else emptyList() // Audio submissions contain the complete queue, including refreshed signed URLs.
        val plan = FileManifestPlan.resolve(old, spec.units)
        val manifest = OfflineFileManifest(
            siteId = spec.siteId.value,
            mediaId = spec.mediaId,
            kind = spec.kind.name,
            title = spec.title,
            coverUrl = spec.coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            groupName = spec.groupName,
            url = spec.url.ifBlank { existing?.url.orEmpty() },
            description = spec.description.ifBlank { existing?.description.orEmpty() },
            authors = spec.authors.ifEmpty { existing?.authors.orEmpty() },
            tags = spec.tags.ifEmpty { existing?.tags.orEmpty() },
            units = plan.order.map { index ->
                old.getOrNull(index) ?: spec.units[index - old.size].let {
                    OfflineFileUnit(it.key, it.fileName, it.url, it.label, it.expectedBytes)
                }
            },
        )
        storage.atomicWriteText(file, offlineFileManifestJson.encodeToString(OfflineFileManifest.serializer(), manifest))
        return plan.expectedBytes
    }

    private fun OfflineFileManifest.toDownloadSpec(item: DownloadItem): FileDownloadSpec = FileDownloadSpec(
        siteId = item.siteId,
        mediaId = mediaId,
        kind = item.kind,
        title = title,
        coverUrl = coverUrl,
        groupName = groupName,
        url = url,
        tags = tags,
        authors = authors,
        description = description,
        units = units.map { FileUnit(it.key, it.fileName, it.url, expectedBytes = it.expectedBytes, label = it.label) },
    )
}
