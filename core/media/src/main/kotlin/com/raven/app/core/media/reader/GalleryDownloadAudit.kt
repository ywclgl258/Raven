package com.raven.app.core.media.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.DuplicateBookCandidate
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import com.raven.app.core.media.storage.forgetSharedGallery
import com.raven.app.core.media.storage.galleryRemovalLayouts
import com.raven.app.core.media.storage.noteSharedGallery
import com.raven.app.core.media.storage.removeComicSidecar

/** Keep the same link snapshot as selection/commit. Android alone can check actual decoder support. */
internal fun DiskBook.nativeAudit(requireAndroidDecoder: Boolean, checkActive: () -> Unit): GalleryAudit? {
    if (!RustParsers.available) return null
    return RustParsers.request(749, {
        text(folder.absolutePath)
        flag(requireAndroidDecoder)
        text(downloadQuality?.value.orEmpty())
        int(detail.pageCount)
        for (index in 1..detail.pageCount) {
            checkActive()
            text(links[index].orEmpty())
        }
    }) {
        var bytes = long()
        require(bytes in 0..detail.pageCount * GalleryPageRepository.MAX_GALLERY_IMAGE_BYTES)
        require(count(Int.SIZE_BYTES) == detail.pageCount)
        val valid = mutableListOf<Int>()
        val missing = mutableListOf<Int>()
        val corrupt = mutableListOf<Int>()
        for (index in 1..detail.pageCount) {
            checkActive()
            when (int()) {
                0 -> missing += index
                -1 -> corrupt += index
                1 -> if (!requireAndroidDecoder) {
                    valid += index
                } else {
                    val key = text()
                    require(key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' })
                    val length = long()
                    require(length in 1..GalleryPageRepository.MAX_GALLERY_IMAGE_BYTES)
                    val inspected = requireNotNull(NativeImageStructure.decode(int()))
                    val file = File(folder, "$key.image")
                    val decodable = StorageRootManager.directChild(folder, file) && ImageStructureValidator.validateImageFile(
                        file, GalleryPageRepository.MAX_GALLERY_IMAGE_BYTES, true, length, inspected,
                    )
                    if (decodable) {
                        valid += index
                    } else {
                        corrupt += index
                        bytes -= length
                    }
                }
                else -> throw IllegalArgumentException("Invalid gallery audit verdict")
            }
        }
        require(bytes >= 0)
        checkActive()
        GalleryAudit(detail.pageCount, valid, missing, corrupt, bytes)
    }
}

/** Audits, commits, removes, and recovers downloaded galleries. */
internal class GalleryDownloadAudit(
    private val dispatchers: AppDispatchers,
    private val storage: StorageRootManager,
    private val json: Json,
    private val requireAndroidImageDecoder: Boolean,
    private val bookFolder: (SiteId, String, StorageLayout) -> File,
    private val resolveReadingRoot: (SiteId, String) -> String,
    private val readDiskBook: (File, SiteId?, String?) -> DiskBook?,
    private val atomicWrite: (File, ByteArray) -> Unit,
    private val mergeDownloadLinks: (File, Map<Int, String>) -> Unit,
) {
    suspend fun audit(
        siteId: SiteId,
        mediaId: String,
        sourceRoot: String = "",
    ): GalleryAudit = withContext(dispatchers.io) {
        val layout = storage.resolveSourceLayout(sourceRoot.ifBlank { resolveReadingRoot(siteId, mediaId) })
        val folder = bookFolder(siteId, mediaId, layout)
        val diskBook = readDiskBook(folder, siteId, mediaId)
            ?: error("图集下载信息缺失，无法检查完整性")
        val ctx = currentCoroutineContext()
        diskBook.audit { ctx.ensureActive() }
    }

    suspend fun auditWriteTarget(
        siteId: SiteId,
        mediaId: String,
        layout: StorageLayout,
        quality: GalleryDownloadQuality?,
    ): GalleryAudit? = withContext(dispatchers.io) {
        val folder = bookFolder(siteId, mediaId, layout)
        val diskBook = readDiskBook(folder, siteId, mediaId) ?: return@withContext null
        check(diskBook.downloadQuality == quality) { DOWNLOAD_QUALITY_CONFLICT }
        val ctx = currentCoroutineContext()
        diskBook.audit { ctx.ensureActive() }
    }

    suspend fun commit(
        siteId: SiteId,
        mediaId: String,
        layout: StorageLayout,
        requestedPages: Set<Int>,
        quality: GalleryDownloadQuality?,
    ): GalleryAudit = withContext(dispatchers.io) {
        val folder = bookFolder(siteId, mediaId, layout)
        val diskBook = readDiskBook(folder, siteId, mediaId)
            ?: error("图集下载信息缺失，无法提交完成状态")
        check(diskBook.downloadQuality == quality) { DOWNLOAD_QUALITY_CONFLICT }
        val ctx = currentCoroutineContext()
        val audit = diskBook.audit { ctx.ensureActive() }
        check(audit.validPages.toSet().containsAll(requestedPages)) { "图集下载尚未完整保存" }
        ctx.ensureActive()

        writeCompletion(folder, audit, requestedPages)
        audit
    }

    private fun writeCompletion(folder: File, audit: GalleryAudit, requestedPages: Set<Int>) {
        if (audit.isComplete) {
            atomicWrite(File(folder, "readme.txt"), GalleryPageRepository.RECOVERY_NOTE.toByteArray())
            val selFile = File(folder, "selection.json")
            if (selFile.exists() && !selFile.delete()) {
                throw GalleryStorageException("无法移除旧选页记录")
            }
            atomicWrite(File(folder, "complete"), audit.totalPages.toString().toByteArray())
        } else {
            val manifest = SelectionManifest(selected = requestedPages.sorted(), completed = audit.validPages)
            atomicWrite(
                File(folder, "selection.json"),
                json.encodeToString(SelectionManifest.serializer(), manifest).toByteArray(),
            )
            val complete = File(folder, "complete")
            check(!complete.exists() || complete.delete()) { "无法移除旧的整本标记" }
            atomicWrite(
                File(folder, "readme.txt"),
                ("此图集为部分保存，有效图页 ${audit.validPages.size} / ${audit.totalPages}。\n\n${GalleryPageRepository.RECOVERY_NOTE}").toByteArray(),
            )
        }
    }

    /** Import verified image bytes and regenerate completion metadata from the destination's actual pages. */
    suspend fun importBook(
        stagedFolder: File, siteId: SiteId, mediaId: String, kind: DownloadKind, layout: StorageLayout,
    ): DiskSidecarRecord = withContext(dispatchers.io) {
        val incoming = requireNotNull(readDiskBook(stagedFolder, siteId, mediaId)) { "图集清单与所选作品不符" }
        val item = incoming.detail.item
        val expectedKind = if (item.kind == MediaKind.PHOTO) DownloadKind.PHOTO else DownloadKind.COMIC
        require(item.kind.isGallery && kind == expectedKind) { "传入图集类型与所选作品不符" }
        val ctx = currentCoroutineContext()
        val pages = incoming.audit { ctx.ensureActive() }
        val requested = if (pages.isComplete) pages.validPages else incoming.selection
        require(requested.isNotEmpty() && pages.validPages.toSet().containsAll(requested)) { "图集选页缺失或损坏" }
        require(!incoming.hasCompleteMarker || pages.isComplete) { "整本图集存在缺页" }

        val folder = bookFolder(siteId, mediaId, layout)
        val existing = readDiskBook(folder, siteId, mediaId)
        require(existing == null || existing.detail.pageCount == pages.totalPages) { "本地与传入图集的页数不同" }
        require(existing == null || existing.detail.item.kind == item.kind) { "本地与传入图集类型不符" }
        require(existing == null || existing.downloadQuality == incoming.downloadQuality) { "本地与传入图集画质不同" }
        if (existing == null) {
            atomicWrite(File(folder, "book.json"), json.encodeToString(GalleryDetail.serializer(), incoming.detail).toByteArray())
            incoming.downloadQuality?.let { writePageIndex(folder, KnownPageLinks(downloadQuality = it.value), json) }
        }
        val addedLinks = mutableMapOf<Int, String>()
        for (index in pages.validPages) {
            ctx.ensureActive()
            if (existing?.page(index)?.isValid(requireAndroidImageDecoder) == true) continue
            val saved = requireNotNull(incoming.page(index))
            val bytes = requireNotNull(readBoundedBytes(saved.file, GalleryPageRepository.MAX_GALLERY_IMAGE_BYTES))
            val key = downloadPageFileKey(saved.page.pageUrl, index, incoming.downloadQuality)
            writeSavedPage(folder, key, saved.page, bytes, json)
            addedLinks[index] = saved.page.pageUrl
        }
        if (addedLinks.isNotEmpty()) mergeDownloadLinks(folder, addedLinks)
        val merged = requireNotNull(readDiskBook(folder, siteId, mediaId))
        val mergedPages = merged.audit { ctx.ensureActive() }
        check(mergedPages.validPages.toSet().containsAll(requested)) { "导入的图页未完整保存" }
        writeCompletion(folder, mergedPages, (requested + merged.selection).toSet())
        if (layout.location == StorageLocation.SHARED) storage.noteSharedGallery("${siteId.value}/${folder.name}")
        val committed = requireNotNull(readDiskBook(folder, siteId, mediaId))
        recoveryRecord(committed, mergedPages, layout.root.absolutePath)
    }

    suspend fun remove(
        siteId: SiteId,
        mediaId: String,
        sourceRoot: String = "",
        knownRoot: String = "",
    ) = withContext(dispatchers.io) {
        val relative = "${siteId.value}/${StorageRootManager.sha256Hex(mediaId)}"
        val layouts = storage.galleryRemovalLayouts(sourceRoot, knownRoot, relative)
        for (layout in layouts) {
            val folder = bookFolder(siteId, mediaId, layout)
            check(!folder.exists() || folder.deleteRecursively()) { "部分下载图页无法删除，请重试" }
            if (layout.location == com.raven.app.core.model.StorageLocation.SHARED) {
                storage.forgetSharedGallery(relative)
            }
        }
        storage.removeComicSidecar(siteId, mediaId, sourceRoot)
    }

    fun inspectRecovery(
        siteId: SiteId,
        folder: File,
        sourceRoot: String,
        checkActive: () -> Unit,
    ): DiskSidecarRecord? {
        checkActive()
        val diskBook = readDiskBook(folder, siteId, null) ?: return null
        return recoveryRecord(diskBook, diskBook.audit(checkActive), sourceRoot)
    }

    private fun recoveryRecord(diskBook: DiskBook, audit: GalleryAudit, sourceRoot: String): DiskSidecarRecord {
        val isWhole = diskBook.hasCompleteMarker && audit.isComplete
        val intactSelection = if (isWhole) {
            emptyList()
        } else {
            diskBook.selection.takeIf { it.isNotEmpty() && audit.validPages.toSet().containsAll(it) }.orEmpty()
        }
        // A verified selective download can be complete without a whole-book marker.
        val selectionComplete = !isWhole && intactSelection.isNotEmpty()
        val item = diskBook.detail.item
        val kind = if (item.kind == MediaKind.PHOTO) DownloadKind.PHOTO else DownloadKind.COMIC
        val updatedAt = diskBook.folder.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: System.currentTimeMillis()
        return DiskSidecarRecord(
            kind = kind,
            siteId = item.siteId,
            mediaId = item.id,
            quality = diskBook.downloadQuality?.value.orEmpty(),
            title = item.title,
            url = item.url,
            coverUrl = item.coverUrl,
            totalPages = audit.totalPages,
            completedPages = audit.validPages.size,
            bytes = audit.totalBytes,
            updatedAt = updatedAt,
            status = if (isWhole || selectionComplete) DownloadStatus.COMPLETED else DownloadStatus.PAUSED,
            detail = if (isWhole || selectionComplete) {
                ""
            } else {
                "已保存 ${audit.validPages.size} / ${audit.totalPages} 页"
            },
            sourceRoot = sourceRoot,
            tags = item.tags,
            intactSelection = intactSelection,
            // Reported even when incomplete so a reinstall keeps the user's picked range instead
            // of silently widening the task to the whole book.
            declaredSelection = diskBook.selection,
            validPages = if (isWhole) emptyList() else audit.validPages,
        )
    }

    fun duplicateCandidates(shouldStop: () -> Boolean = { false }): List<DuplicateBookCandidate> = buildList {
        for (layout in storage.readableLayouts()) {
            if (!StorageRootManager.directChild(layout.root, layout.comicsDir)) continue
            for (siteDir in layout.comicsDir.listFiles().orEmpty()) {
                if (shouldStop()) return emptyList()
                if (!siteDir.isDirectory || !StorageRootManager.directChild(layout.comicsDir, siteDir)) continue
                val siteId = runCatching { SiteId.of(siteDir.name) }.getOrNull()?.takeIf(storage.knownSource) ?: continue
                for (folder in siteDir.listFiles().orEmpty()) {
                    if (shouldStop()) return emptyList()
                    if (!folder.isDirectory || !StorageRootManager.directChild(siteDir, folder)) continue
                    val diskBook = readDiskBook(folder, siteId, null) ?: continue
                    if (!diskBook.hasCompleteMarker || !diskBook.isComplete()) continue
                    val pages = (1..diskBook.detail.pageCount).mapNotNull { pageIndex ->
                        if (shouldStop()) return emptyList()
                        diskBook.page(pageIndex)
                    }
                    if (pages.size != diskBook.detail.pageCount) continue
                    val byFile = pages.associateBy { it.file }
                    if (byFile.size != pages.size) continue
                    val item = diskBook.detail.item
                    add(
                        DuplicateBookCandidate(
                            source = DuplicateSource.DOWNLOAD,
                            id = "${siteId.value}:${item.id}",
                            siteId = siteId,
                            mediaId = item.id,
                            title = item.title,
                            pageFiles = pages.map { it.file },
                            validatePage = { file -> byFile[file]?.isValid(requireAndroidImageDecoder) == true },
                            sourceRoot = layout.root.absolutePath,
                        ),
                    )
                }
            }
        }
    }
}
