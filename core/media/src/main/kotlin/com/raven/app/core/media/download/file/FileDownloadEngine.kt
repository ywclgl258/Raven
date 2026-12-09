package com.raven.app.core.media.download.file

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.OfflineNaming
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.withDownloadFallback
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import com.raven.app.core.media.storage.atomicWriteText

/** A unit entry persisted next to a download manifest so resume does not need the original spec. */
@Serializable
private data class ManifestUnit(val key: String, val fileName: String, val url: String = "", val expectedBytes: Long? = null)

@Serializable
private data class FileManifest(
    val siteId: String,
    val mediaId: String,
    val kind: String,
    val title: String,
    val coverUrl: String = "",
    val groupName: String = "",
    val units: List<ManifestUnit> = emptyList(),
)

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
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jobs = LinkedHashMap<String, Job>()

    private fun source(kind: DownloadKind): FileDownloadSource? = sources.firstOrNull { it.supports(kind) }

    fun downloadId(spec: FileDownloadSpec): String = "${spec.siteId.value}:${spec.mediaId}"

    suspend fun enqueue(spec: FileDownloadSpec, priority: Int = 0): DownloadItem = withContext(dispatchers.io) {
        require(spec.units.isNotEmpty()) { "没有可下载的内容" }
        require(source(spec.kind) != null) { "暂不支持该类型的离线下载" }
        storage.requireDownloadSpace()
        val now = clockMs()
        val item = DownloadItem(
            id = downloadId(spec),
            siteId = spec.siteId,
            mediaId = spec.mediaId,
            url = spec.units.firstOrNull()?.url.orEmpty(),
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
        )
        repository.upsert(item, replaceGroup = spec.groupName.isNotBlank())
        writeManifest(spec)
        launchJob(spec)
        item
    }

    suspend fun resume(id: String) = withContext(dispatchers.io) {
        val item = repository.getById(id) ?: return@withContext
        val spec = readManifest(item) ?: return@withContext
        repository.updateStatus(id, DownloadStatus.QUEUED)
        launchJob(spec)
    }

    suspend fun resumePending() = withContext(dispatchers.io) {
        repository.observeByStatus(DownloadStatus.QUEUED).first()
            .filter { it.kind == DownloadKind.AUDIO || it.kind == DownloadKind.NOVEL }
            .forEach { resume(it.id) }
    }

    suspend fun pause(id: String) = withContext(dispatchers.io) {
        jobs.remove(id)?.cancel()
        repository.updateStatus(id, DownloadStatus.PAUSED)
    }

    suspend fun pauseAll() = withContext(dispatchers.io) {
        jobs.keys.toList().forEach { pause(it) }
    }

    suspend fun resumeAll() = withContext(dispatchers.io) {
        repository.observeByStatus(DownloadStatus.PAUSED).first()
            .filter { it.kind == DownloadKind.AUDIO || it.kind == DownloadKind.NOVEL }
            .forEach { resume(it.id) }
    }

    suspend fun retryFailed(id: String): Boolean = withContext(dispatchers.io) {
        val item = repository.getById(id) ?: return@withContext false
        if (item.kind != DownloadKind.AUDIO && item.kind != DownloadKind.NOVEL) return@withContext false
        resume(id)
        true
    }

    suspend fun delete(id: String, sourceRoot: String = "") = withContext(dispatchers.io) {
        jobs.remove(id)?.cancel()
        val item = repository.getById(id)
        val layout = if (sourceRoot.isBlank()) storage.layout() else storage.resolveSourceLayout(sourceRoot)
        if (item != null) folderFor(item.siteId, item.mediaId, item.kind, layout).deleteRecursively()
        repository.delete(id)
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }

    private fun launchJob(spec: FileDownloadSpec) {
        val id = downloadId(spec)
        jobs.remove(id)?.cancel()
        jobs[id] = scope.launch(dispatchers.io) { run(spec) }
    }

    private suspend fun run(spec: FileDownloadSpec) {
        val id = downloadId(spec)
        val fetch = source(spec.kind) ?: return
        val layout = storage.ensure(storage.activeLocation())
        val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, layout).apply { mkdirs() }
        repository.updateStatus(id, DownloadStatus.DOWNLOADING)
        var completed = spec.units.count { File(folder, it.fileName).isFile }
        var bytes = 0L
        try {
            for (unit in spec.units) {
                currentCoroutineContext().ensureActive()
                val target = File(folder, unit.fileName)
                if (target.isFile && (unit.expectedBytes == null || target.length() == unit.expectedBytes)) {
                    bytes += target.length()
                    continue
                }
                if (!fetch.fetch(spec.siteId, unit, target)) throw IllegalStateException("下载源不可用")
                completed += 1
                bytes += target.length().coerceAtLeast(0L)
                repository.updateProgress(
                    id = id,
                    progressFraction = completed.toFloat() / spec.units.size,
                    completedUnits = completed,
                    totalUnits = spec.units.size,
                    downloadedBytes = bytes,
                    totalBytes = spec.units.sumOf { it.expectedBytes ?: 0L }.takeIf { it > 0L },
                )
            }
            repository.updateLocalPath(id, storage.activeLocation(), folder.absolutePath)
            repository.updateStatus(id, DownloadStatus.COMPLETED)
            repository.getById(id)?.let(onCompleted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            RavenLog.w("FileDownload", "Offline ${spec.kind.name} download failed", error)
            repository.updateStatus(id, DownloadStatus.FAILED, errorMessage = error.message)
        } finally {
            jobs.remove(id)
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

    private fun manifestFile(siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout): File {
        val base = folderFor(siteId, mediaId, kind, layout)
        return File(base, "raven-download.json")
    }

    private fun writeManifest(spec: FileDownloadSpec) {
        val layout = storage.ensure(storage.activeLocation())
        val folder = folderFor(spec.siteId, spec.mediaId, spec.kind, layout).apply { mkdirs() }
        val manifest = FileManifest(
            siteId = spec.siteId.value,
            mediaId = spec.mediaId,
            kind = spec.kind.name,
            title = spec.title,
            coverUrl = spec.coverUrl,
            groupName = spec.groupName,
            units = spec.units.map { ManifestUnit(it.key, it.fileName, it.url, it.expectedBytes) },
        )
        withDownloadFallback("FileDownload", "Unable to write download manifest", Unit) {
            val file = File(folder, "raven-download.json")
            storage.atomicWriteText(file, json.encodeToString(FileManifest.serializer(), manifest), File::renameTo)
        }
    }

    private fun readManifest(item: DownloadItem): FileDownloadSpec? {
        val kind = item.kind
        if (kind != DownloadKind.AUDIO && kind != DownloadKind.NOVEL) return null
        val layout = storage.layout()
        val file = manifestFile(item.siteId, item.mediaId, kind, layout)
        if (!file.isFile) return null
        val manifest = runCatching {
            json.decodeFromString(FileManifest.serializer(), file.readText())
        }.onFailure { RavenLog.w("FileDownload", "Unable to read download manifest", it) }.getOrNull() ?: return null
        return FileDownloadSpec(
            siteId = SiteId.of(manifest.siteId),
            mediaId = manifest.mediaId,
            kind = kind,
            title = manifest.title,
            coverUrl = manifest.coverUrl,
            groupName = manifest.groupName,
            units = manifest.units.map { FileUnit(it.key, it.fileName, it.url, expectedBytes = it.expectedBytes) },
        )
    }
}
