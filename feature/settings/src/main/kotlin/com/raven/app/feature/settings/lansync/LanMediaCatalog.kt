package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.projectDiskDownload
import com.raven.app.core.media.playback.VideoCachePackager
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.SiteId
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class GalleryPackageHeader(val files: List<LanMediaFileEntry> = emptyList())

/**
 * Builds and installs LAN media-transfer packages from completed local downloads.
 *
 * Galleries are exported as a self-describing file manifest plus the raw page bytes; videos are
 * exported from the Media3 `SimpleCache` by [VideoCachePackager] because they have no standalone
 * playable file. Nothing here reads session cookies, tokens or credential stores.
 */
class LanMediaCatalog(
    private val downloads: DownloadStateRepository,
    private val storageRootManager: StorageRootManager,
    private val videos: VideoCachePackager,
    private val galleries: GalleryPageRepository,
    private val tempDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val privateLibrary: PrivateLibraryAccess? = null,
) : LanMediaSource, LanMediaDestination {
    private val galleryInstallLocks = Array(16) { Mutex() }

    suspend fun listOffers(): List<LanMediaOffer> = withContext(Dispatchers.IO) {
        val offers = LinkedHashMap<String, LanMediaOffer>()
        downloads.observeAll().first()
            .filter { it.status == DownloadStatus.COMPLETED }
            .forEach { item ->
                runCatching { offerFor(item) }.getOrNull()?.let { offers[it.offerId] = it }
            }
        // Disk sidecars cover downloads whose Room row was lost (reinstall) but whose files remain.
        val sidecars = runCatching {
            storageRootManager.scanDiskSidecars(
                isVideoCached = { cacheKey, root -> videos.isCached(cacheKey, root) },
                inspectComicFolder = galleries::inspectDiskBookForRecovery,
            )
        }.getOrDefault(emptyList())
        sidecars.filter { it.status == DownloadStatus.COMPLETED }.forEach { record ->
            val offer = runCatching { offerFor(record) }.getOrNull() ?: return@forEach
            offers.putIfAbsent(offer.offerId, offer)
        }
        val policy = privateLibrary?.current(includeUnlocked = false)
        offers.values.filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
            .sortedByDescending { it.totalBytes }
    }

    override suspend fun offers(): List<LanMediaOffer> = listOffers()

    override suspend fun export(offer: LanMediaOffer): LanMediaExport {
        var staged: File? = null
        try {
            val export = withContext(Dispatchers.IO) {
                offer.validate()
                if (privateLibrary?.current(includeUnlocked = false)?.allowsMedia(offer.siteId, offer.mediaId) == false) {
                    throw LanSyncException(LanSyncErrorCode.MEDIA_NOT_FOUND, "选中的下载已不可用")
                }
                val target = File(exportDir(), "lan-export-${UUID.randomUUID()}.part")
                staged = target
                val exported = when (offer.kind) {
                    DownloadKind.VIDEO -> exportVideo(offer, target)
                    else -> exportGallery(offer, target)
                }
                if (!exported || !target.isFile || target.length() <= 0L) {
                    throw LanSyncException(LanSyncErrorCode.MEDIA_NOT_FOUND, "选中的下载已不可用")
                }
                LanMediaExport(target)
            }
            staged = null
            return export
        } finally {
            // Keep ownership until the caller resumes successfully after the dispatcher handoff.
            staged?.delete()
        }
    }

    override suspend fun receive(peerId: String, offer: LanMediaOffer, block: suspend (File) -> Unit) {
        LanMediaStaging.receive(exportDir(), peerId, offer, block)
    }

    override suspend fun install(offer: LanMediaOffer, payload: File) = withContext(Dispatchers.IO) {
        when (offer.kind) {
            DownloadKind.VIDEO -> installVideo(offer, payload)
            else -> installGallery(offer, payload)
        }
    }

    // ---- Offer discovery ----

    private suspend fun offerFor(item: DownloadItem): LanMediaOffer? {
        val layout = storageRootManager.resolveSourceLayout(item.localPath.orEmpty())
        return when (item.kind) {
            DownloadKind.VIDEO -> videoOffer(item.id, item.siteId, item.mediaId, item.quality.orEmpty(), item.title, layout)
            DownloadKind.COMIC, DownloadKind.PHOTO -> galleryOffer(item.siteId, item.mediaId, item.title, item.kind, layout)
        }
    }

    private suspend fun offerFor(record: DiskSidecarRecord): LanMediaOffer? {
        val layout = storageRootManager.resolveSourceLayout(record.sourceRoot)
        return when (record.kind) {
            DownloadKind.VIDEO -> videoOffer(
                cacheKey = record.cacheKey.ifBlank { record.compositeDownloadId },
                siteId = record.siteId,
                mediaId = record.mediaId,
                quality = record.quality,
                title = record.title,
                layout = layout,
            )
            DownloadKind.COMIC, DownloadKind.PHOTO -> galleryOffer(record.siteId, record.mediaId, record.title, record.kind, layout)
        }
    }

    private fun galleryOffer(
        siteId: SiteId,
        mediaId: String,
        title: String,
        kind: DownloadKind,
        layout: StorageLayout,
    ): LanMediaOffer? {
        val folder = bookFolder(siteId, mediaId, layout)
        if (!folder.isDirectory) return null
        val files = listPackageFiles(folder) ?: return null
        if (files.none { it.name == "book.json" }) return null
        return LanMediaOffer(
            offerId = mediaOfferId(kind, siteId, mediaId, ""),
            kind = kind,
            siteId = siteId,
            mediaId = mediaId,
            title = title,
            totalBytes = packageSize(files),
        )
    }

    private fun videoOffer(
        cacheKey: String,
        siteId: SiteId,
        mediaId: String,
        quality: String,
        title: String,
        layout: StorageLayout,
    ): LanMediaOffer? {
        if (quality.isBlank()) return null
        val root = layout.root.absolutePath
        if (!videos.isCached(cacheKey, root)) return null
        val bytes = videos.totalBytes(cacheKey, root)
        if (bytes <= 0L) return null
        return LanMediaOffer(
            offerId = mediaOfferId(DownloadKind.VIDEO, siteId, mediaId, quality),
            kind = DownloadKind.VIDEO,
            siteId = siteId,
            mediaId = mediaId,
            title = title,
            quality = quality,
            totalBytes = bytes,
        )
    }

    // ---- Gallery packages ----

    private suspend fun exportGallery(offer: LanMediaOffer, target: File): Boolean {
        val layout = layoutForGallery(offer) ?: return false
        val folder = bookFolder(offer.siteId, offer.mediaId, layout)
        val files = listPackageFiles(folder) ?: return false
        if (files.sumOf { it.length() } !in 1..MAX_PACKAGE_BYTES) return false
        val manifest = files.map { entryOf(it, folder) }
        if (manifest.isEmpty()) return false
        BufferedOutputStream(FileOutputStream(target), COPY_BUFFER_BYTES).use { out ->
            writeGalleryHeader(out, GalleryPackageHeader(manifest))
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            for (file in files) {
                file.inputStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
        return true
    }

    private suspend fun installGallery(offer: LanMediaOffer, payload: File) {
        val layout = storageRootManager.ensure()
        val scratch = File(exportDir(), "gallery-${UUID.randomUUID()}")
        val staged = File(scratch, StorageRootManager.sha256Hex(offer.mediaId))
        try {
            check(staged.mkdirs()) { "无法创建图集暂存目录" }
            DataInputStream(BufferedInputStream(payload.inputStream(), COPY_BUFFER_BYTES)).use { input ->
                val header = readGalleryHeader(input) ?: throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "媒体包清单无效")
                requireMedia(header.files.size in 1..MAX_FILES && header.files.any { it.relativePath == "book.json" }, "图集清单无效")
                val root = staged.canonicalFile
                var bytes = 0L
                val targets = HashSet<File>()
                for (entry in header.files) {
                    currentCoroutineContext().ensureActive()
                    requireMedia(entry.sizeBytes in 0..(MAX_PACKAGE_BYTES - bytes), "图集文件大小无效")
                    val file = confinedChild(root, entry.relativePath)
                    requireMedia(file != null && targets.add(file.canonicalFile), "图集文件路径无效或重复")
                    writeStreamAtomic(requireNotNull(file), input, entry.sizeBytes)
                    bytes += entry.sizeBytes
                }
                requireMedia(bytes > 0 && input.read() == -1, "接收字节数与声明不符")
            }
            galleryInstallLocks[offer.downloadId.hashCode().mod(galleryInstallLocks.size)].withLock {
                val record = galleries.importOfflineBook(staged, offer.siteId, offer.mediaId, offer.kind, layout)
                storageRootManager.writeComicSidecar(record, layout)
                persistRow(record, layout)
            }
        } finally {
            scratch.deleteRecursively()
        }
    }

    // ---- Video packages ----

    private suspend fun exportVideo(offer: LanMediaOffer, target: File): Boolean {
        val cacheKey = offer.downloadId
        val root = storageRootManager.readableLayouts()
            .map { it.root.absolutePath }
            .firstOrNull { videos.isCached(cacheKey, it) } ?: return false
        return videos.export(cacheKey, root, target)
    }

    private suspend fun installVideo(offer: LanMediaOffer, payload: File) {
        val imported = videos.import(payload)
            ?: throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "离线视频包无效")
        if (imported.cacheKey != offer.downloadId) {
            throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "视频缓存标识与清单不符")
        }
        val layout = storageRootManager.ensure()
        val now = System.currentTimeMillis()
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO,
            siteId = offer.siteId,
            mediaId = offer.mediaId,
            quality = offer.quality,
            cacheKey = imported.cacheKey,
            title = offer.title,
            bytes = imported.totalBytes,
            updatedAt = now,
            status = DownloadStatus.COMPLETED,
            sourceRoot = layout.root.absolutePath,
        )
        storageRootManager.writeVideoSidecar(record, layout)
        persistRow(record, layout)
    }

    private suspend fun persistRow(record: DiskSidecarRecord, layout: StorageLayout) {
        downloads.mergeImport(record.compositeDownloadId) { existing ->
            projectDiskDownload(record, existing, layout.location, System.currentTimeMillis())
        }
    }

    // ---- Shared helpers ----

    private fun exportDir(): File {
        val dir = File(tempDir, "lansync-media")
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建媒体传输暂存目录")
        return dir
    }

    private fun layoutForGallery(offer: LanMediaOffer): StorageLayout? =
        storageRootManager.readableLayouts().firstOrNull { layout ->
            File(bookFolder(offer.siteId, offer.mediaId, layout), "book.json").isFile
        }

    private fun entryOf(file: File, folder: File): LanMediaFileEntry =
        LanMediaFileEntry(
            relativePath = file.relativeTo(folder).path.replace(File.separatorChar, '/'),
            sizeBytes = file.length(),
        )

    private fun writeGalleryHeader(out: java.io.OutputStream, header: GalleryPackageHeader) {
        val body = json.encodeToString(GalleryPackageHeader.serializer(), header).toByteArray(Charsets.UTF_8)
        if (body.size !in 1..MAX_HEADER_BYTES) throw IOException("媒体包清单超限")
        out.write(GALLERY_MAGIC)
        DataOutputStream(out).apply {
            writeInt(body.size)
            write(body)
            flush()
        }
    }

    private fun readGalleryHeader(input: DataInputStream): GalleryPackageHeader? {
        val magic = ByteArray(GALLERY_MAGIC.size)
        input.readFully(magic)
        if (!magic.contentEquals(GALLERY_MAGIC)) return null
        val length = input.readInt()
        if (length !in 1..MAX_HEADER_BYTES) return null
        val body = ByteArray(length)
        input.readFully(body)
        return json.decodeFromString(GalleryPackageHeader.serializer(), body.toString(Charsets.UTF_8))
    }

    companion object {
        const val MAX_FILES: Int = 200_000
        private const val MAX_HEADER_BYTES = 8 * 1024 * 1024
        private const val MAX_PACKAGE_BYTES: Long = 64L * 1024L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES: Int = 64 * 1024
        private val GALLERY_MAGIC = byteArrayOf(
            'R'.code.toByte(), 'V'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            'A'.code.toByte(), 'L'.code.toByte(), '0'.code.toByte(), '1'.code.toByte(), 1,
        )

        fun bookFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File =
            File(File(layout.comicsDir, siteId.value), StorageRootManager.sha256Hex(mediaId))

        /** Files of a package in stable order, skipping partials and anything outside the folder. */
        fun listPackageFiles(folder: File): List<File>? {
            if (!folder.isDirectory) return null
            val root = runCatching { folder.canonicalFile }.getOrNull() ?: return null
            val files = folder.walkTopDown()
                .onEnter { dir -> runCatching { dir.canonicalFile.startsWith(root) }.getOrDefault(false) }
                .filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".importing") }
                .filter { file -> runCatching { file.canonicalFile.startsWith(root) }.getOrDefault(false) }
                .sortedBy { it.relativeTo(folder).path.replace(File.separatorChar, '/') }
                .toList()
            if (files.size > MAX_FILES) return null
            if (files.sumOf { it.length() } > MAX_PACKAGE_BYTES) return null
            return files
        }

        fun packageSize(files: List<File>): Long = files.sumOf { it.length() }

        private fun confinedChild(root: File, relativePath: String): File? {
            if (relativePath.isBlank() || relativePath.startsWith('/') || relativePath.contains('\\')) return null
            if (relativePath.split('/').any { it.isBlank() || it == "." || it == ".." }) return null
            val target = File(root, relativePath.replace('/', File.separatorChar))
            val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
            return if (canonical.startsWith(root)) target else null
        }

        private fun writeStreamAtomic(target: File, input: InputStream, expectedBytes: Long) {
            val parent = target.parentFile ?: throw IOException("无效的文件路径")
            if (!parent.mkdirs() && !parent.isDirectory) throw IOException("无法创建目录")
            val temp = File(parent, "${target.name}.importing")
            try {
                var remaining = expectedBytes
                FileOutputStream(temp).use { out ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (remaining > 0L) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read < 0) throw IOException("媒体包在声明长度前结束")
                        out.write(buffer, 0, read)
                        remaining -= read
                    }
                    out.fd.sync()
                }
                if (target.exists() && !target.delete()) throw IOException("无法替换已有文件：${target.name}")
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
    }
}
