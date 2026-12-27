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
        require(spec.units.all { validName(it.fileName) }) { "下载文件名无效" }
        require(source(spec.kind) != null) { "暂不支持该类型的离线下载" }
        storage.requireDownloadSpace()
        val now = clockMs()
        val item = DownloadItem(
            id = downloadId(spec),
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
        jobs[item.id]?.cancelAndJoin()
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
    ) = scheduleDownload(
        event, clockMs(), jobs.containsKey(id), policyAllowed && networkAllowed(),
        storage.canWriteDownloads, expectedDeadline,
    )

    suspend fun resume(id: String): Boolean = mutate {
        val item = repository.getById(id) ?: return@mutate false
        resumeLocked(item, ScheduleEvent.RESUME)
    }

    private suspend fun resumeLocked(item: DownloadItem, event: ScheduleEvent): Boolean {
        val plan = item.plan(event)
        if (plan.action == ScheduleAction.IGNORE) return false
        storage.checkDownloadsAllowed()
        val prepared = restore(item) ?: return false
        repository.updateStatus(item.id, DownloadStatus.QUEUED)
        if (plan.action == ScheduleAction.START) start(item, plan, prepared)
        return true
    }

    private data class Prepared(val spec: FileDownloadSpec, val location: StorageLocation, val expectedBytes: Long?)

    private suspend fun restore(item: DownloadItem): Prepared? {
        val layout = storage.layout()
        val spec = readManifest(item, layout)
        if (spec == null) {
            repository.updateStatus(item.id, DownloadStatus.FAILED, errorMessage = "下载清单缺失或损坏，请重新添加下载")
            return null
        }
        if (item.storageLocation != layout.location) {
            repository.updateLocalPath(item.id, layout.location, null)
        }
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
        val job = mutate {
            val item = repository.getById(id) ?: return@mutate null
            val plan = item.plan(ScheduleEvent.WAKE, policyAllowed)
            when (plan.action) {
                ScheduleAction.START -> start(item, plan)
                ScheduleAction.JOIN -> jobs[id]
                else -> null
            }
        }
        // Never retain the mutation lock while waiting for pause, removal or a policy change.
        job?.join()
        return mutate { repository.getById(id)?.plan(ScheduleEvent.CHECK)?.action != ScheduleAction.RETRY_LATER }
    }

    private suspend fun pendingFiles() =
        DownloadBatch.PENDING_FILES.select(repository.observeByStatuses(ACTIVE_FILE_DOWNLOAD_STATUSES).first())

    private suspend fun stopLocked(id: String, event: ScheduleEvent) {
        jobs[id]?.cancelAndJoin()
        when (repository.getById(id)?.plan(event)?.action) {
            ScheduleAction.PAUSE -> repository.updateStatus(id, DownloadStatus.PAUSED)
            ScheduleAction.QUEUE -> repository.updateStatus(id, DownloadStatus.QUEUED)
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
            var deadline = item.retryAtEpochMs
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
                        if (current.createdAt != item.createdAt || current.kind != item.kind) return@launch
                        if (current.plan(ScheduleEvent.CLAIM).action != ScheduleAction.CLAIM) return@launch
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
                plan = repository.getById(id)?.plan(ScheduleEvent.TIMER, expectedDeadline = deadline) ?: return@launch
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
            repository.getById(id)?.let(onCompleted)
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
        repository.updateStatus(item.id, DownloadStatus.DOWNLOADING)
        var checkpoint: FileCheckpoint? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val next = units.inspectFiles(folder, checkpoint, networkAllowed())
            currentCoroutineContext().ensureActive()
            when (next.action) {
                FileAction.QUEUE -> {
                    repository.updateStatus(item.id, DownloadStatus.QUEUED)
                    return false
                }
                FileAction.FETCH -> if (!transfer(next.done)) return false
                FileAction.FAILED -> error("下载文件不完整")
                FileAction.ADVANCE -> repository.updateProgress(
                    item.id, next.fraction, next.done, units.size, next.bytes, expectedBytes,
                )
                FileAction.COMPLETE -> return repository.completeFile(
                    item.id, location, folder.absolutePath, next.done, next.bytes, expectedBytes,
                )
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
            val row = repository.getById(item.id)
            if (row?.plan(ScheduleEvent.CONTINUE)?.action != ScheduleAction.CLAIM) return false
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
        val previous = existing?.units.orEmpty().filter { validName(it.fileName) }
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

    private fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.equals(OFFLINE_FILE_MANIFEST_NAME, ignoreCase = true) &&
            '/' !in name && '\\' !in name && ':' !in name && '\u0000' !in name &&
            !(name.startsWith(".raven-", ignoreCase = true) && name.endsWith(".part", ignoreCase = true))

    private fun readManifest(item: DownloadItem, layout: StorageLayout): FileDownloadSpec? {
        val kind = item.kind
        if (kind != DownloadKind.AUDIO && kind != DownloadKind.NOVEL) return null
        val file = File(folderFor(item.siteId, item.mediaId, kind, layout), OFFLINE_FILE_MANIFEST_NAME)
        val manifest = decodeDownloadManifest(file) ?: return null
        if (manifest.siteId != item.siteId.value || manifest.mediaId != item.mediaId ||
            manifest.kind != kind.name || manifest.units.isEmpty() || manifest.units.any { !validName(it.fileName) }
        ) return null
        return FileDownloadSpec(
            siteId = item.siteId,
            mediaId = manifest.mediaId,
            kind = kind,
            title = manifest.title,
            coverUrl = manifest.coverUrl,
            groupName = manifest.groupName,
            url = manifest.url,
            tags = manifest.tags,
            authors = manifest.authors,
            description = manifest.description,
            units = manifest.units.map { FileUnit(it.key, it.fileName, it.url, expectedBytes = it.expectedBytes, label = it.label) },
        )
    }
}
