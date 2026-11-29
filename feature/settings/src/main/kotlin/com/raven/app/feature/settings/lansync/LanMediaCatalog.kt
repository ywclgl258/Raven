package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.VideoCachePackager
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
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
    private val tempDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val privateLibrary: PrivateLibraryAccess? = null,
) : LanMediaSource, LanMediaDestination {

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
                inspectComicFolder = ::inspectComicFolder,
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

    override suspend fun export(offer: LanMediaOffer): LanMediaExport = withContext(Dispatchers.IO) {
        offer.validate()
        if (privateLibrary?.current(includeUnlocked = false)?.allowsMedia(offer.siteId, offer.mediaId) == false) {
            throw LanSyncException(LanSyncErrorCode.MEDIA_NOT_FOUND, "选中的下载已不可用")
        }
        val target = File(exportDir(), "lan-export-${UUID.randomUUID()}.part")
        val exported = when (offer.kind) {
            DownloadKind.VIDEO -> exportVideo(offer, target)
            else -> exportGallery(offer, target)
        }
        if (!exported || !target.isFile || target.length() <= 0L) {
            target.delete()
            throw LanSyncException(LanSyncErrorCode.MEDIA_NOT_FOUND, "选中的下载已不可用")
        }
        LanMediaExport(target)
    }

    override suspend fun receive(peerId: String, offer: LanMediaOffer, block: suspend (File) -> Unit) {
        val dir = exportDir()
        val staging = File(dir, "lan-incoming-${UUID.randomUUID()}.part")
        val tagFile = File(dir, "${staging.name}.sha256")
        try {
            block(staging)
        } finally {
            staging.delete()
            tagFile.delete()
        }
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
        val header = DataInputStream(BufferedInputStream(payload.inputStream(), COPY_BUFFER_BYTES)).use {
            readGalleryHeader(it) ?: throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "媒体包清单无效")
        }
        if (header.files.isEmpty() || header.files.size > MAX_FILES) {
            throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "媒体包清单为空或超限")
        }
        if (header.files.none { it.relativePath == "book.json" }) {
            throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "媒体包缺少图集清单")
        }
        val total = header.files.sumOf { it.sizeBytes }
        if (total !in 1..MAX_PACKAGE_BYTES) {
            throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "媒体包大小无效")
        }
        if (payload.length() != galleryHeaderBytes(header) + total) {
            throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "接收字节数与声明不符")
        }
        val layout = storageRootManager.ensure()
        val folder = bookFolder(offer.siteId, offer.mediaId, layout)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("无法创建接收目录：${folder.name}")
        val root = folder.canonicalFile
        DataInputStream(BufferedInputStream(payload.inputStream(), COPY_BUFFER_BYTES)).use { input ->
            skipBytes(input, galleryHeaderBytes(header))
            for (entry in header.files) {
                currentCoroutineContext().ensureActive()
                val target = confinedChild(root, entry.relativePath)
                    ?: throw LanSyncException(
                        LanSyncErrorCode.VALIDATION_FAILED,
                        "媒体包包含越界路径：${entry.relativePath}",
                    )
                target.parentFile?.mkdirs()
                writeStreamAtomic(target, input, entry.sizeBytes)
            }
        }
        val pageCount = readPageCount(folder)
        if (pageCount <= 0) throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "图集页数无效")
        writeCompleteMarker(folder, pageCount)
        if (layout.location == StorageLocation.PRIVATE) {
            storageRootManager.forgetSharedGallery("")
        }
        val now = System.currentTimeMillis()
        storageRootManager.writeComicSidecar(
            DiskSidecarRecord(
                kind = offer.kind,
                siteId = offer.siteId,
                mediaId = offer.mediaId,
                title = offer.title,
                totalPages = pageCount,
                completedPages = pageCount,
                bytes = total,
                updatedAt = now,
                status = DownloadStatus.COMPLETED,
                sourceRoot = layout.root.absolutePath,
            ),
            layout,
        )
        persistRow(offer, total, now, layout)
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
        storageRootManager.writeVideoSidecar(
            DiskSidecarRecord(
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
            ),
            layout,
        )
        persistRow(offer, imported.totalBytes, now, layout)
    }

    private suspend fun persistRow(offer: LanMediaOffer, bytes: Long, now: Long, layout: StorageLayout) {
        downloads.upsert(
            DownloadItem(
                id = offer.downloadId,
                siteId = offer.siteId,
                mediaId = offer.mediaId,
                url = "",
                title = offer.title,
                kind = offer.kind,
                status = DownloadStatus.COMPLETED,
                quality = offer.quality.takeIf(String::isNotBlank),
                downloadedBytes = bytes,
                totalBytes = bytes,
                localPath = layout.root.absolutePath,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    // ---- Shared helpers ----

    private fun exportDir(): File {
        val dir = File(tempDir, "lansync-media")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建媒体传输暂存目录")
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

    private fun galleryHeaderBytes(header: GalleryPackageHeader): Long {
        val body = json.encodeToString(GalleryPackageHeader.serializer(), header).toByteArray(Charsets.UTF_8)
        return GALLERY_MAGIC.size.toLong() + Int.SIZE_BYTES + body.size
    }

    private fun skipBytes(input: InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("媒体包在声明长度前结束")
            remaining -= read
        }
    }

    private fun inspectComicFolder(siteId: SiteId, folder: File, sourceRoot: String): DiskSidecarRecord? {
        val bookFile = File(folder, "book.json")
        if (!bookFile.isFile) return null
        val detail = runCatching {
            json.decodeFromString(GalleryDetail.serializer(), bookFile.readText())
        }.getOrNull() ?: return null
        if (detail.item.siteId != siteId || folder.name != StorageRootManager.sha256Hex(detail.item.id)) return null
        if (!File(folder, "complete").isFile) return null
        return DiskSidecarRecord(
            kind = if (detail.item.kind == MediaKind.PHOTO) DownloadKind.PHOTO else DownloadKind.COMIC,
            siteId = siteId,
            mediaId = detail.item.id,
            title = detail.item.title,
            coverUrl = detail.item.coverUrl,
            totalPages = detail.pageCount,
            completedPages = detail.pageCount,
            status = DownloadStatus.COMPLETED,
            sourceRoot = sourceRoot,
        )
    }

    private fun readPageCount(folder: File): Int = runCatching {
        json.decodeFromString(GalleryDetail.serializer(), File(folder, "book.json").readText()).pageCount
    }.getOrDefault(0)

    private fun writeCompleteMarker(folder: File, pageCount: Int) {
        val completeFile = File(folder, "complete")
        if (completeFile.isFile && completeFile.readText().trim() == pageCount.toString()) return
        val temp = File(folder, "complete.importing")
        temp.writeText(pageCount.toString())
        if (!temp.renameTo(completeFile)) {
            temp.copyTo(completeFile, overwrite = true)
            temp.delete()
        }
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
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建目录")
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
