package com.raven.app.core.media.storage

import android.content.Context
import android.os.Build
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

/** Maintains the portable download index used to recover media after reinstall. */
internal class StorageSidecarIndex(
    private val context: Context?,
    private val clockMs: () -> Long,
    private val knownSource: (SiteId) -> Boolean,
    private val noteSharedGallery: (String) -> Unit,
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun videoFile(siteId: SiteId, mediaId: String, quality: String, layout: StorageLayout): File =
        File(layout.videoMetaDir, "${StorageRootManager.safeFileName("${siteId.value}|$mediaId|$quality")}.json")

    fun comicFile(siteId: SiteId, mediaId: String, layout: StorageLayout): File =
        File(layout.comicsDir, "${StorageRootManager.safeFileName("${siteId.value}|$mediaId")}.json")

    fun writeVideo(record: DiskSidecarRecord, layout: StorageLayout) {
        synchronized(lock) {
            val normalized = record.copy(
                kind = DownloadKind.VIDEO,
                cacheKey = record.cacheKey.ifBlank { "${record.siteId.value}:${record.mediaId}:${record.quality}" },
                updatedAt = record.updatedAt.takeIf { it > 0L } ?: clockMs(),
                versionCode = record.versionCode.takeIf { it > 0 } ?: currentVersionCode(),
            )
            writeRecord(videoFile(normalized.siteId, normalized.mediaId, normalized.quality, layout), normalized)
        }
    }

    fun writeComic(record: DiskSidecarRecord, layout: StorageLayout) {
        synchronized(lock) {
            val normalized = record.copy(
                updatedAt = record.updatedAt.takeIf { it > 0L } ?: clockMs(),
                versionCode = record.versionCode.takeIf { it > 0 } ?: currentVersionCode(),
            )
            if (layout.location == StorageLocation.SHARED) {
                noteSharedGallery("${normalized.siteId.value}/${StorageRootManager.sha256Hex(normalized.mediaId)}")
            }
            writeRecord(comicFile(normalized.siteId, normalized.mediaId, layout), normalized)
        }
    }

    fun removeVideo(siteId: SiteId, mediaId: String, quality: String, layouts: List<StorageLayout>) =
        remove(layouts.map { videoFile(siteId, mediaId, quality, it) }, "无法删除视频索引")

    fun removeComic(siteId: SiteId, mediaId: String, layouts: List<StorageLayout>) =
        remove(layouts.map { comicFile(siteId, mediaId, it) }, "无法删除图集索引")

    private fun remove(targets: List<File>, message: String) {
        synchronized(lock) {
            for (file in targets) {
                if (file.exists() && !file.delete()) throw IOException("$message：${file.name}")
            }
            _revision.update { it + 1 }
        }
    }

    fun read(file: File): DiskSidecarRecord? = synchronized(lock) {
        suspendRunCatching {
            if (!file.isFile || file.length() !in 1L..MAX_SIDECAR_BYTES) return null
            json.decodeFromString(DiskSidecarRecord.serializer(), file.readText())
        }.onFailure { RavenLog.w("StorageSidecarIndex", "Unable to read download sidecar", it) }
            .getOrNull()
    }

    suspend fun scan(
        layouts: List<StorageLayout>,
        isVideoCached: (String, String) -> Boolean,
        inspectComicFolder: (SiteId, File, String) -> DiskSidecarRecord?,
    ): List<DiskSidecarRecord> {
        val found = LinkedHashMap<String, DiskSidecarRecord>()
        val context = currentCoroutineContext()
        val accept: (DiskSidecarRecord) -> Unit = { record ->
            val key = record.compositeDownloadId
            if (found[key]?.status != DownloadStatus.COMPLETED) found[key] = record
        }
        for (layout in layouts) {
            context.ensureActive()
            scanVideos(layout, isVideoCached, context::ensureActive, accept)
            scanComics(layout, inspectComicFolder, context::ensureActive, accept)
        }
        return found.values.sortedByDescending { it.updatedAt }
    }

    private fun scanVideos(
        layout: StorageLayout,
        isVideoCached: (String, String) -> Boolean,
        checkActive: () -> Unit,
        accept: (DiskSidecarRecord) -> Unit,
    ) {
        val root = layout.root.absolutePath
        for (file in children(layout.videoMetaDir)) {
            checkActive()
            if (!file.isFile || !file.name.endsWith(".json")) continue
            val raw = read(file) ?: continue
            if (raw.kind != DownloadKind.VIDEO || raw.mediaId.isBlank() || raw.quality.isBlank()) continue
            val key = raw.cacheKey.ifBlank { "${raw.siteId.value}:${raw.mediaId}:${raw.quality}" }
            val cached = suspendRunCatching { isVideoCached(key, root) }
                .onFailure { RavenLog.w("StorageSidecarIndex", "Unable to verify offline video cache", it) }
                .getOrDefault(false)
            accept(raw.copy(cacheKey = key, status = if (cached) DownloadStatus.COMPLETED else DownloadStatus.FAILED, sourceRoot = root))
        }
    }

    private fun scanComics(
        layout: StorageLayout,
        inspectComicFolder: (SiteId, File, String) -> DiskSidecarRecord?,
        checkActive: () -> Unit,
        accept: (DiskSidecarRecord) -> Unit,
    ) {
        val folder = layout.comicsDir
        if (!StorageRootManager.directChild(layout.root, folder)) return
        val root = layout.root.absolutePath
        for (siteDir in children(folder)) {
            checkActive()
            if (!siteDir.isDirectory || !StorageRootManager.directChild(folder, siteDir) || siteDir.name.isBlank()) continue
            val siteId = SiteId.of(siteDir.name).takeIf(knownSource) ?: continue
            for (bookDir in children(siteDir)) {
                checkActive()
                if (!bookDir.isDirectory || !StorageRootManager.directChild(siteDir, bookDir)) continue
                val record = inspectComicFolder(siteId, bookDir, root) ?: continue
                if (layout.location == StorageLocation.SHARED) noteSharedGallery("${siteId.value}/${bookDir.name}")
                accept(record)
            }
        }
    }

    private fun children(dir: File): Array<out File> {
        val files = dir.listFiles()
        if (files == null && dir.isDirectory) RavenLog.w("StorageSidecarIndex", "Unable to scan download index directory")
        return files.orEmpty()
    }

    fun atomicWriteText(target: File, text: String, renameFile: (File, File) -> Boolean) {
        synchronized(lock) {
            val unchanged = suspendRunCatching { target.isFile && target.readText() == text }
                .onFailure { RavenLog.w("StorageSidecarIndex", "Unable to compare existing download sidecar", it) }
                .getOrDefault(false)
            if (unchanged) return
            try {
                AtomicFiles.writeText(target, text, renameFile)
            } catch (error: IOException) {
                throw IOException("无法写入下载索引：${target.name}", error)
            }
        }
    }

    private fun writeRecord(file: File, record: DiskSidecarRecord) {
        atomicWriteText(file, json.encodeToString(DiskSidecarRecord.serializer(), record), File::renameTo)
        _revision.update { it + 1 }
    }

    @Suppress("DEPRECATION")
    private fun currentVersionCode(): Int {
        val appContext = context?.applicationContext ?: return 0
        return suspendRunCatching {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt() else info.versionCode
        }.onFailure { RavenLog.w("StorageSidecarIndex", "Unable to read app version for download index", it) }
            .getOrDefault(0)
    }

    private companion object {
        const val MAX_SIDECAR_BYTES = 2L * 1024L * 1024L
    }
}
