package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.DataInputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val DOWNLOAD_QUALITY_CONFLICT = "此图集已有其他画质的图页，请先删除该下载再更改画质"

@Serializable
internal data class KnownPageLinks(
    val links: Map<Int, String> = emptyMap(),
    val downloadQuality: String? = null,
)

@Serializable
internal data class SelectionManifest(
    val selected: List<Int> = emptyList(),
    val completed: List<Int> = emptyList(),
)

internal data class SavedPageFile(
    val page: GalleryPage,
    val file: File,
    val encodedBytes: Long,
) {
    fun isValid(requireAndroidDecoder: Boolean): Boolean =
        file.isFile &&
            file.length() == encodedBytes &&
            ImageStructureValidator.isValidImageFile(
                file = file,
                maxBytes = GalleryPageRepository.MAX_GALLERY_IMAGE_BYTES,
                requireAndroidDecoder = requireAndroidDecoder,
            )
}

internal class DiskBook(
    val folder: File,
    val detail: GalleryDetail,
    val pageIndex: KnownPageLinks,
    val selection: List<Int>,
    val hasCompleteMarker: Boolean,
    private val json: Json,
    private val requireAndroidDecoder: Boolean,
) {
    val links: Map<Int, String> get() = pageIndex.links
    val downloadQuality: GalleryDownloadQuality? = GalleryDownloadQuality.fromValue(pageIndex.downloadQuality)

    fun page(index: Int): SavedPageFile? = links[index]?.let { url ->
        readDownloadedPage(folder, url, index, json, downloadQuality)
    }

    fun hasCompleteManifest(): Boolean =
        hasCompleteMarker && detail.pageCount > 0 && links.size >= detail.pageCount

    fun hasSelectionManifest(indices: Collection<Int> = selection): Boolean =
        indices.isNotEmpty() &&
            (hasCompleteMarker || selection.toSet().containsAll(indices)) &&
            indices.all { it in 1..detail.pageCount && !links[it].isNullOrBlank() }

    fun isComplete(): Boolean =
        hasCompleteMarker && (1..detail.pageCount).all { page(it)?.isValid(requireAndroidDecoder) == true }

    fun hasSelection(indices: Collection<Int> = selection): Boolean =
        indices.isNotEmpty() &&
            (hasCompleteMarker || selection.toSet().containsAll(indices)) &&
            indices.all { it in 1..detail.pageCount && page(it)?.isValid(requireAndroidDecoder) == true }

    fun audit(checkActive: () -> Unit = {}): GalleryAudit {
        checkActive()
        nativeAudit(requireAndroidDecoder, checkActive)?.let { return it }
        return auditFromDisk(checkActive)
    }

    internal fun auditFromDisk(checkActive: () -> Unit): GalleryAudit {
        val valid = mutableListOf<Int>()
        val missing = mutableListOf<Int>()
        val corrupt = mutableListOf<Int>()
        var bytes = 0L
        for (index in 1..detail.pageCount) {
            checkActive()
            val link = links[index]
            val saved = page(index)
            when {
                link.isNullOrBlank() -> missing += index
                saved == null || !saved.isValid(requireAndroidDecoder) -> corrupt += index
                else -> {
                    valid += index
                    bytes += saved.file.length()
                }
            }
        }
        return GalleryAudit(detail.pageCount, valid, missing, corrupt, bytes)
    }
}

/**
 * On-disk book files for gallery downloads and the reading cache: JSON reads, atomic publishes,
 * bounded reads and the `links.json` page-link index.
 *
 * Stateless helpers extracted from `GalleryPageRepository`; the repository keeps thin delegates so
 * its public behaviour and synchronization stay unchanged.
 */

internal fun readBookDisk(
    folder: File,
    expectedSiteId: SiteId? = null,
    expectedMediaId: String? = null,
    json: Json,
    requireAndroidDecoder: Boolean,
    readIndex: (File, Json) -> KnownPageLinks = ::readPageIndex,
): DiskBook? {
    val detail = GalleryPageRepository.readJsonFile(
        File(folder, "book.json"),
        GalleryDetail.serializer(),
        GalleryPageRepository.MAX_BOOK_JSON_BYTES,
        json,
    ) ?: return null
    if (detail.pageCount !in 1..GalleryPageRepository.MAX_PAGE_NUMBER) return null
    if (expectedSiteId != null && detail.item.siteId != expectedSiteId) return null
    if (expectedMediaId != null && detail.item.id != expectedMediaId) return null
    if (expectedSiteId != null && folder.name != StorageRootManager.sha256Hex(detail.item.id)) return null

    val selection = GalleryPageRepository.readJsonFile(
        File(folder, "selection.json"),
        SelectionManifest.serializer(),
        GalleryPageRepository.MAX_BOOK_JSON_BYTES,
        json,
    )?.selected.orEmpty().distinct().sorted()
    val completeFile = File(folder, "complete")
    val markerCount = readGalleryFile("Unable to read gallery completion marker") {
        if (!completeFile.isFile || completeFile.length() !in 1L..32L || !StorageRootManager.directChild(folder, completeFile)) {
            null
        } else {
            completeFile.readText().trim().toIntOrNull()
        }
    }

    return DiskBook(
        folder = folder,
        detail = detail,
        pageIndex = readIndex(folder, json),
        selection = selection,
        hasCompleteMarker = markerCount == detail.pageCount,
        json = json,
        requireAndroidDecoder = requireAndroidDecoder,
    )
}

internal fun readPageIndex(folder: File, json: Json): KnownPageLinks =
    GalleryPageRepository.readJsonFile(
        File(folder, "links.json"),
        KnownPageLinks.serializer(),
        GalleryPageRepository.MAX_BOOK_JSON_BYTES,
        json,
    ) ?: emptyPageIndex

private val emptyPageIndex = KnownPageLinks()

internal fun writePageIndex(folder: File, pageIndex: KnownPageLinks, json: Json) = writeBytesAtomic(
    File(folder, "links.json"),
    json.encodeToString(KnownPageLinks.serializer(), pageIndex).toByteArray(),
)

internal fun appendDownloadLink(folder: File, page: GalleryPage, json: Json) {
    val current = readPageIndex(folder, json)
    if (current.links[page.index] != page.pageUrl) {
        writePageIndex(folder, current.copy(links = current.links + (page.index to page.pageUrl)), json)
    }
}

internal fun appendCacheLink(file: File, page: GalleryPage, json: Json) {
    val current = GalleryPageRepository.readJsonFile(
        file,
        KnownPageLinks.serializer(),
        GalleryPageRepository.MAX_BOOK_JSON_BYTES,
        json,
    )?.links.orEmpty()
    if (current[page.index] != page.pageUrl) {
        writeBytesAtomic(
            file,
            json.encodeToString(
                KnownPageLinks.serializer(),
                KnownPageLinks(current + (page.index to page.pageUrl)),
            ).toByteArray(),
        )
    }
}

/** Publishes [bytes] without ever deleting the previous copy before the new one is renamed in. */
internal fun writeBytesAtomic(target: File, bytes: ByteArray) {
    try {
        // Never delete the previous copy before the new bytes are published: a refused rename
        // would otherwise leave neither the old nor the new page behind.
        AtomicFiles.writeBytes(target, bytes)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw GalleryStorageException(e.message ?: "无法保存图页文件", e)
    }
}

internal fun <T> readGalleryJson(file: File, serializer: KSerializer<T>, maxBytes: Long, json: Json): T? =
    readGalleryFile("Unable to read gallery metadata") {
        val parent = file.parentFile ?: return null
        if (!file.isFile || file.length() !in 1L..maxBytes || !StorageRootManager.directChild(parent, file)) return null
        json.decodeFromString(serializer, file.readText())
    }

internal fun readBoundedBytes(file: File, maxBytes: Long): ByteArray? = readGalleryFile("Unable to read saved gallery page") {
    val len = file.length()
    if (!file.isFile || len !in 1L..minOf(maxBytes, Int.MAX_VALUE.toLong())) return null
    file.inputStream().use { input ->
        val bytes = ByteArray(len.toInt())
        DataInputStream(input).readFully(bytes)
        bytes.takeIf { input.read() == -1 }
    }
}

private inline fun <T> readGalleryFile(message: String, read: () -> T?): T? = suspendRunCatching(read)
    .onFailure { RavenLog.w("GalleryDiskFiles", message, it) }
    .getOrNull()
