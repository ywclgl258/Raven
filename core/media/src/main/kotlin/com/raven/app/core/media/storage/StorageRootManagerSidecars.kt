package com.raven.app.core.media.storage

import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.withContext

/**
 * Sidecar (portable download index) access for [StorageRootManager].
 *
 * Same-package extensions so the root facade stays under the detekt function ceiling; they only
 * resolve the active/readable layout and then delegate to [StorageSidecarIndex].
 */
fun StorageRootManager.videoSidecarFile(
    siteId: SiteId,
    mediaId: String,
    quality: String,
    layout: StorageLayout = ensure(),
): File = sidecars.videoFile(siteId, mediaId, quality, layout)

fun StorageRootManager.comicSidecarFile(
    siteId: SiteId,
    mediaId: String,
    layout: StorageLayout = ensure(),
): File = sidecars.comicFile(siteId, mediaId, layout)

fun StorageRootManager.writeVideoSidecar(record: DiskSidecarRecord, layout: StorageLayout? = null) =
    sidecars.writeVideo(record, layout ?: ensure())

fun StorageRootManager.writeComicSidecar(record: DiskSidecarRecord, layout: StorageLayout? = null) =
    sidecars.writeComic(record, layout ?: ensure())

fun StorageRootManager.removeVideoSidecar(siteId: SiteId, mediaId: String, quality: String) =
    sidecars.removeVideo(siteId, mediaId, quality, readableLayouts())

fun StorageRootManager.removeComicSidecar(siteId: SiteId, mediaId: String, sourceRoot: String = "") {
    val layouts = if (sourceRoot.isBlank()) readableLayouts() else listOf(resolveSourceLayout(sourceRoot))
    sidecars.removeComic(siteId, mediaId, layouts)
}

fun StorageRootManager.readSidecar(file: File): DiskSidecarRecord? = sidecars.read(file)

suspend fun StorageRootManager.scanDiskSidecars(
    isVideoCached: (cacheKey: String, sourceRoot: String) -> Boolean,
    inspectComicFolder: (siteId: SiteId, folder: File, sourceRoot: String) -> DiskSidecarRecord? = { _, _, _ -> null },
): List<DiskSidecarRecord> = withContext(dispatchers.io) {
    sidecars.scan(readableLayouts(), isVideoCached, inspectComicFolder)
}

/** Text write used by the file manifests kept next to downloaded media. */
internal fun StorageRootManager.atomicWriteText(
    target: File,
    text: String,
    renameFile: (from: File, to: File) -> Boolean = File::renameTo,
) = sidecars.atomicWriteText(target, text, renameFile)

