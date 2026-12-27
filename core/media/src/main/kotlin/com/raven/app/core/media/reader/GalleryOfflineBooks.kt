package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.noteSharedGallery
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

/** Keep only this page's information, never the book-wide index across requests. */
internal data class DownloadedPageLocation(
    val folder: File,
    val pageIndex: Int,
    val pageUrl: String?,
    val quality: GalleryDownloadQuality?,
)

/** Resolves gallery folders and reads already downloaded or locally imported content. */
internal class GalleryOfflineBooks(
    private val storage: StorageRootManager,
    private val localLibrary: LocalLibraryImporter,
    private val json: Json,
    private val requireAndroidDecoder: Boolean,
    private val readIndex: (File, Json) -> KnownPageLinks = ::readPageIndex,
) {
    fun bookFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File {
        require(mediaId.isNotBlank()) { "mediaId must not be blank" }
        val siteDir = File(layout.comicsDir, siteId.value)
        val bookDir = File(siteDir, StorageRootManager.sha256Hex(mediaId))
        check(
            StorageRootManager.directChild(layout.root, layout.comicsDir) &&
                StorageRootManager.directChild(layout.comicsDir, siteDir) &&
                StorageRootManager.directChild(siteDir, bookDir),
        ) { "下载目录超出允许范围" }
        return bookDir
    }

    fun resolveReadingRoot(siteId: SiteId, mediaId: String): String {
        if (siteId.isLocal) return localLibrary.libraryRoot.absolutePath
        return readingSource(siteId, mediaId).first.root.absolutePath
    }

    private fun readingSource(siteId: SiteId, mediaId: String): Pair<StorageLayout, DiskBook?> {
        val active = storage.layout()
        val ordered = storage.readableLayouts().sortedBy { it.root.canonicalPath != active.root.canonicalPath }
        val found = ordered.mapNotNull { layout ->
            val book = findBook(siteId, mediaId, layout) ?: return@mapNotNull null
            if (layout.location == StorageLocation.SHARED) storage.noteSharedGallery("${siteId.value}/${book.folder.name}")
            layout to book
        }
        return found.firstOrNull { it.second.hasCompleteManifest() }
            ?: found.firstOrNull { it.second.hasSelectionManifest() }
            ?: found.firstOrNull()
            ?: (active to null)
    }

    fun isDownloaded(siteId: SiteId, mediaId: String, sourceRoot: String, quality: GalleryDownloadQuality?): Boolean {
        if (siteId.isLocal) return localLibrary.hasLocalComicManifest(mediaId)
        return layoutsFor(sourceRoot).any { layout ->
            val book = findBook(siteId, mediaId, layout) ?: return@any false
            (quality == null || book.downloadQuality == quality) && book.hasCompleteManifest()
        }
    }

    fun isDownloadedDeep(siteId: SiteId, mediaId: String, sourceRoot: String): Boolean {
        if (siteId.isLocal) return localLibrary.isLocalComicComplete(mediaId)
        return layoutsFor(sourceRoot).any { findBook(siteId, mediaId, it)?.isComplete() == true }
    }

    fun readDiskBook(folder: File, expectedSiteId: SiteId? = null, expectedMediaId: String? = null): DiskBook? =
        readBookDisk(folder, expectedSiteId, expectedMediaId, json, requireAndroidDecoder, readIndex)

    fun openBook(siteId: SiteId, mediaId: String, resolvedRoot: String): DiskBook? {
        val folder = bookFolder(siteId, mediaId, storage.resolveSourceLayout(resolvedRoot))
        return readDiskBook(folder, siteId, mediaId)
    }

    fun pageLocation(siteId: SiteId, mediaId: String, pageIndex: Int, sourceRoot: String): DownloadedPageLocation {
        val (layout, book) = if (sourceRoot.isBlank()) {
            readingSource(siteId, mediaId)
        } else {
            storage.resolveSourceLayout(sourceRoot) to null
        }
        val folder = book?.folder ?: bookFolder(siteId, mediaId, layout)
        val index = book?.pageIndex ?: readIndex(folder, json)
        return DownloadedPageLocation(
            folder, pageIndex, index.links[pageIndex]?.takeIf(String::isNotBlank),
            GalleryDownloadQuality.fromValue(index.downloadQuality),
        )
    }

    fun downloadedOriginal(location: DownloadedPageLocation, offlineOnly: Boolean): OriginalGalleryPage? {
        val pageUrl = location.pageUrl
        if (pageUrl.isNullOrBlank()) return null
        val saved = readDownloadedPage(location.folder, pageUrl, location.pageIndex, json, location.quality) ?: return null
        val original = saved.readOriginal(requireAndroidDecoder)
        check(!offlineOnly || original != null) { "下载图页已损坏，请在下载中心检查并修复" }
        return original
    }

    fun localDetail(mediaId: String, url: String): OfflineGallerySnapshot {
        val id = LocalLibraryImporter.parseLocalBookId(url) ?: mediaId
        val book = localLibrary.getBook(id) ?: error("本地文件不存在，请重新导入同一文件或目录")
        val folder = File(localLibrary.libraryRoot, book.id)
        val pages = book.files.mapIndexed { index, name ->
            GalleryPage(index + 1, localPageUrl(book.id, index + 1), File(folder, name).toURI().toString())
        }
        val detail = GalleryDetail(
            item = localLibrary.toMediaItem(book),
            description = "本地导入 · ${book.files.size} 页",
            pageCount = book.files.size,
            pages = pages,
        )
        val indices = (1..book.files.size).toList()
        return OfflineGallerySnapshot(detail, indices, indices, localLibrary.libraryRoot.absolutePath, isComplete = true)
    }

    fun localOriginal(item: MediaItem, pageIndex: Int): OriginalGalleryPage {
        val id = LocalLibraryImporter.parseLocalBookId(item.url) ?: item.id
        val file = localLibrary.getPageFile(id, pageIndex)
        val maxBytes = LocalLibraryImporter.MAX_SINGLE_IMAGE_BYTES
        check(ImageStructureValidator.isValidImageFile(file, maxBytes, requireAndroidDecoder)) {
            "本地图片文件已损坏，请重新导入"
        }
        val bytes = readBoundedBytes(file, maxBytes) ?: error("无法读取本地图片")
        return OriginalGalleryPage(GalleryPage(pageIndex, localPageUrl(id, pageIndex), file.toURI().toString()), bytes, true)
    }

    fun localPageUrl(id: String, pageIndex: Int): String = "${LocalLibraryImporter.buildLocalUri(id)}/$pageIndex"

    private fun layoutsFor(sourceRoot: String): List<StorageLayout> =
        if (sourceRoot.isBlank()) storage.readableLayouts() else listOf(storage.resolveSourceLayout(sourceRoot))

    private fun findBook(siteId: SiteId, mediaId: String, layout: StorageLayout): DiskBook? =
        findFolder(siteId, mediaId, layout)?.let { readDiskBook(it, siteId, mediaId) }

    private fun findFolder(siteId: SiteId, mediaId: String, layout: StorageLayout): File? {
        if (mediaId.isBlank()) return null
        return suspendRunCatching { bookFolder(siteId, mediaId, layout) }
            .onFailure { RavenLog.w("GalleryOfflineBooks", "Unable to resolve downloaded gallery folder", it) }
            .getOrNull()
    }
}

internal suspend fun DiskBook.offlineSnapshot(resolvedRoot: String): OfflineGallerySnapshot {
    val context = currentCoroutineContext()
    val audit = audit { context.ensureActive() }
    check(audit.validPages.isNotEmpty()) { "没有可离线读取的完整图页，请在下载中心检查并修复" }
    val complete = hasCompleteMarker && audit.isComplete
    val requested = if (complete) audit.validPages else selection.ifEmpty { (1..audit.totalPages).toList() }
    return OfflineGallerySnapshot(detail, audit.validPages, requested, resolvedRoot, complete)
}
