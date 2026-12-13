package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.projectDiskDownload
import com.raven.app.core.media.playback.ImportedVideo
import com.raven.app.core.media.playback.VideoCachePackager
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.raven.app.core.media.storage.comicSidecarFile
import com.raven.app.core.media.storage.scanDiskSidecars
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.media.storage.writeComicSidecar
import com.raven.app.core.media.storage.writeVideoSidecar
import com.raven.app.core.media.reader.importOfflineBook
import com.raven.app.core.media.reader.inspectDiskBookForRecovery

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
    override val knownSource get() = storageRootManager.knownSource
    private val installLocks = Array(16) { Mutex() }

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
                offer.validate(knownSource)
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
        LanMediaStaging.receive(exportDir(), peerId, offer, knownSource, block)
    }

    override suspend fun install(offer: LanMediaOffer, payload: File) = withContext(Dispatchers.IO) {
        offer.validate(knownSource)
        installLocks[offer.downloadId.hashCode().mod(installLocks.size)].withLock {
            when (offer.kind) {
                DownloadKind.VIDEO -> installVideo(offer, payload)
                DownloadKind.COMIC, DownloadKind.PHOTO -> installGallery(offer, payload)
                // Audio and novel LAN transfers are not supported yet; skip without touching disk.
                DownloadKind.AUDIO, DownloadKind.NOVEL -> Unit
            }
        }
    }

    // ---- Offer discovery ----

    private suspend fun offerFor(item: DownloadItem): LanMediaOffer? {
        val layout = storageRootManager.resolveSourceLayout(item.localPath.orEmpty())
        return when (item.kind) {
            DownloadKind.VIDEO -> videoOffer(item.id, item.siteId, item.mediaId, item.quality.orEmpty(), item.title, layout)
            DownloadKind.COMIC, DownloadKind.PHOTO -> galleryOffer(item.siteId, item.mediaId, item.title, item.kind, layout)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> null
        }
    }

    private suspend fun offerFor(record: DiskSidecarRecord): LanMediaOffer? {
        val layout = storageRootManager.resolveSourceLayout(record.sourceRoot)
        return when (record.kind) {
            DownloadKind.AUDIO, DownloadKind.NOVEL -> null
            DownloadKind.VIDEO -> videoOffer(
                siteId = record.siteId,
                cacheKey = record.cacheKey.ifBlank { record.compositeDownloadId },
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
        val folder = LanGalleryPackage.bookFolder(siteId, mediaId, layout)
        if (!File(folder, "book.json").isFile) return null
        val files = LanGalleryPackage.listFiles(folder) ?: return null
        return LanMediaOffer(
            offerId = mediaOfferId(kind, siteId, mediaId, ""),
            kind = kind,
            siteId = siteId,
            mediaId = mediaId,
            title = title,
            totalBytes = files.sumOf(File::length),
        )
    }

    private fun videoOffer(cacheKey: String, siteId: SiteId, mediaId: String, quality: String, title: String, layout: StorageLayout): LanMediaOffer? {
        if (quality.isBlank() || cacheKey != "${siteId.value}:$mediaId:$quality") return null
        val root = layout.root.absolutePath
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

    private suspend fun exportGallery(offer: LanMediaOffer, target: File): Boolean =
        storageRootManager.readableLayouts().any { layout ->
            val folder = LanGalleryPackage.bookFolder(offer.siteId, offer.mediaId, layout)
            LanGalleryPackage.export(folder, target, offer.totalBytes, json)
        }

    private suspend fun installGallery(offer: LanMediaOffer, payload: File) {
        val layout = storageRootManager.layout()
        val scratch = File(exportDir(), "gallery-${UUID.randomUUID()}")
        val staged = File(scratch, StorageRootManager.sha256Hex(offer.mediaId))
        try {
            LanGalleryPackage.stage(payload, staged, offer.totalBytes, json)
            val record = galleries.importOfflineBook(staged, offer.siteId, offer.mediaId, offer.kind, layout)
            val sidecar = storageRootManager.comicSidecarFile(offer.siteId, offer.mediaId, layout)
            withContext(NonCancellable) {
                publishLanMediaSidecar(sidecar, { storageRootManager.writeComicSidecar(record, layout) }) {
                    persistRow(record, layout)
                }
            }
        } finally {
            scratch.deleteRecursively()
        }
    }

    // ---- Video packages ----

    private suspend fun exportVideo(offer: LanMediaOffer, target: File): Boolean =
        storageRootManager.readableLayouts().any { layout ->
            videos.export(offer.downloadId, layout.root.absolutePath, target, offer.totalBytes)
        }

    private suspend fun installVideo(offer: LanMediaOffer, payload: File) {
        val layout = storageRootManager.layout()
        val installed = videos.import(payload, offer.downloadId, offer.totalBytes, layout) { imported ->
            publishVideo(offer, layout, imported)
        }
        if (!installed) throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "离线视频包与所选条目不符")
    }

    private suspend fun publishVideo(offer: LanMediaOffer, layout: StorageLayout, imported: ImportedVideo) {
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO,
            siteId = offer.siteId,
            mediaId = offer.mediaId,
            quality = offer.quality,
            cacheKey = imported.cacheKey,
            title = offer.title,
            bytes = imported.totalBytes,
            updatedAt = System.currentTimeMillis(),
            status = DownloadStatus.COMPLETED,
            sourceRoot = layout.root.absolutePath,
        )
        val sidecar = storageRootManager.videoSidecarFile(offer.siteId, offer.mediaId, offer.quality, layout)
        publishLanMediaSidecar(sidecar, { storageRootManager.writeVideoSidecar(record, layout) }) {
            persistRow(record, layout)
        }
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
}
