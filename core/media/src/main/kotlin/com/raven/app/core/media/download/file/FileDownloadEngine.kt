package com.raven.app.core.media.download.file

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.OfflineNaming
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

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
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jobs = ConcurrentHashMap<String, Job>()
    private val mutations = Mutex()
    private val pendingStatuses = listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING)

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
        writeManifest(spec, item.storageLocation)
        repository.upsert(item, replaceGroup = spec.groupName.isNotBlank())
        startIfAllowed(spec, item.storageLocation)
        item
    }

    suspend fun resume(id: String): Boolean = mutate {
        val item = repository.getById(id) ?: return@mutate false
        item.status in setOf(DownloadStatus.PAUSED, DownloadStatus.QUEUED, DownloadStatus.FAILED) && resumeLocked(item)
    }

    private suspend fun resumeLocked(item: DownloadItem): Boolean {
        if (!item.kind.offlineMedia || jobs.containsKey(item.id)) return false
        storage.checkDownloadsAllowed()
        val layout = storage.layout()
        val spec = readManifest(item, layout)
        if (spec == null) {
            repository.updateStatus(item.id, DownloadStatus.FAILED, errorMessage = "下载清单缺失或损坏，请重新添加下载")
            return false
        }
        if (item.storageLocation != layout.location) {
            repository.updateLocalPath(item.id, layout.location, null)
        }
        repository.updateStatus(item.id, DownloadStatus.QUEUED)
        startIfAllowed(spec, layout.location)
        return true
    }

    suspend fun onNetworkChanged(allowed: Boolean) = mutate {
        if (allowed && !storage.canWriteDownloads) return@mutate
        if (!allowed) cancelAll()
        pendingFiles().forEach { item ->
            if (allowed) resumeLocked(item) else stopLocked(item.id, DownloadStatus.QUEUED)
        }
    }

    private suspend fun pendingFiles() =
        repository.observeByStatuses(pendingStatuses).first().filter { it.kind.offlineMedia }

    private suspend fun stopLocked(id: String, status: DownloadStatus) {
        jobs[id]?.cancelAndJoin()
        val item = repository.getById(id) ?: return
        if (item.kind.offlineMedia && item.status in pendingStatuses) {
            repository.updateStatus(id, status)
        }
    }

    suspend fun pause(id: String) = mutate { stopLocked(id, DownloadStatus.PAUSED) }

    suspend fun pauseAll() = mutate {
        cancelAll()
        pendingFiles().forEach { stopLocked(it.id, DownloadStatus.PAUSED) }
    }

    suspend fun resumeAll() = mutate {
        repository.observeByStatus(DownloadStatus.PAUSED).first().filter { it.kind.offlineMedia }
            .forEach { resumeLocked(it) }
    }

    suspend fun retryFailed(id: String): Boolean = mutate {
        val item = repository.getById(id) ?: return@mutate false
        item.status == DownloadStatus.FAILED && resumeLocked(item)
    }

    suspend fun delete(id: String, sourceRoot: String = "") = mutate {
        val item = repository.getById(id)?.takeIf { it.kind.offlineMedia } ?: return@mutate
        jobs[id]?.cancelAndJoin()
        val layout = if (sourceRoot.isBlank() || sourceRoot == item.localPath) {
            storage.layoutOf(item.storageLocation)
        } else {
            storage.resolveSourceLayout(sourceRoot)
        }
        val folder = folderFor(item.siteId, item.mediaId, item.kind, layout)
        check(!folder.exists() || folder.deleteRecursively()) { "离线文件未能完整删除，请重试" }
        repository.delete(id)
    }

    fun cancelAll() = jobs.values.forEach { it.cancel() }

    private fun startIfAllowed(spec: FileDownloadSpec, location: StorageLocation) {
        if (!networkAllowed()) return
        val id = downloadId(spec)
        val job = scope.launch(dispatchers.io, start = CoroutineStart.LAZY) { run(spec, location) }
        jobs[id] = job
        job.invokeOnCompletion { jobs.remove(id, job) }
        job.start()
    }

    private suspend fun run(spec: FileDownloadSpec, location: StorageLocation) {
        val id = downloadId(spec)
        try {
            val fetch = checkNotNull(source(spec.kind))
            val layout = storage.ensure(location)
            val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, layout).apply { mkdirs() }
            repository.updateStatus(id, DownloadStatus.DOWNLOADING)
            val total = spec.units.sumOf { it.expectedBytes ?: 0L }.takeIf { it > 0L }
            var bytes = 0L
            for ((index, unit) in spec.units.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (!networkAllowed()) return repository.updateStatus(id, DownloadStatus.QUEUED)
                val target = File(folder, unit.fileName)
                if (!unit.isComplete(target)) {
                    check(fetch.fetch(spec.siteId, unit, target) && unit.isComplete(target)) { "下载文件不完整" }
                }
                currentCoroutineContext().ensureActive()
                bytes += target.length()
                repository.updateProgress(id, (index + 1f) / spec.units.size, index + 1, spec.units.size, bytes, total)
            }
            repository.updateLocalPath(id, layout.location, folder.absolutePath)
            repository.updateStatus(id, DownloadStatus.COMPLETED)
            repository.getById(id)?.let(onCompleted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            RavenLog.w("FileDownload", "Offline ${spec.kind.name} download failed", error)
            repository.updateStatus(id, DownloadStatus.FAILED, errorMessage = error.message)
        }
    }

    private fun FileUnit.isComplete(target: File): Boolean =
        target.isFile && target.length() > 0L && (expectedBytes == null || target.length() == expectedBytes)

    /** Resolves the per-item folder under the audio/novel root: `site/media`. */
    internal fun folderFor(siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout): File {
        val root = if (kind == DownloadKind.AUDIO) layout.audioDir else layout.novelDir
        if (kind == DownloadKind.NOVEL) {
            return File(File(root, OfflineNaming.token(siteId.value)), OfflineNaming.token(mediaId))
        }
        return File(File(root, StorageRootManager.safeFileName(siteId.value)), StorageRootManager.sha256Hex(mediaId))
    }

    private fun manifestFile(siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout): File {
        val base = folderFor(siteId, mediaId, kind, layout)
        return File(base, "raven-download.json")
    }

    private fun writeManifest(spec: FileDownloadSpec, location: StorageLocation) {
        val layout = storage.ensure(location)
        val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, layout).apply { mkdirs() }
        val file = File(folder, "raven-download.json")
        val existing = decodeManifest(file)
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
            units = mergeUnits(existing?.units.orEmpty(), spec.units),
        )
        storage.atomicWriteText(file, json.encodeToString(OfflineFileManifest.serializer(), manifest))
    }

    private fun decodeManifest(file: File): OfflineFileManifest? {
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(OfflineFileManifest.serializer(), file.readText())
        }.onFailure { RavenLog.w("FileDownload", "Unable to read download manifest", it) }.getOrNull()
    }

    private fun mergeUnits(existing: List<OfflineFileUnit>, incoming: List<FileUnit>): List<OfflineFileUnit> {
        val merged = LinkedHashMap<String, OfflineFileUnit>()
        existing.filter { validName(it.fileName) }.forEach { merged[it.key] = it }
        incoming.forEach { unit ->
            merged[unit.key] = OfflineFileUnit(unit.key, unit.fileName, unit.url, unit.label, unit.expectedBytes)
        }
        return merged.values.toList()
    }

    private fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.equals("raven-download.json", ignoreCase = true) &&
            '/' !in name && '\\' !in name

    private fun readManifest(item: DownloadItem, layout: StorageLayout): FileDownloadSpec? {
        val kind = item.kind
        if (kind != DownloadKind.AUDIO && kind != DownloadKind.NOVEL) return null
        val file = manifestFile(item.siteId, item.mediaId, kind, layout)
        if (!file.isFile) return null
        val manifest = decodeManifest(file) ?: return null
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
