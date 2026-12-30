package com.raven.app.core.media.download.file

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.StorageLocation

internal fun nextFileGeneration(now: Long, previous: Long?): Long =
    checkNotNull(RustParsers.request(729, {
        text("GENERATION")
        long(now)
        flag(previous != null)
        previous?.let(::long)
    }) { long() }) { "Cannot allocate a file download generation" }

private fun validFileIndices(names: List<String>): IntArray =
    requireNotNull(RustParsers.request(729, {
        text("NAMES")
        strings(names)
    }) { indices(names.size) }) { "下载文件名无效" }

internal fun <T> List<T>.validFileNames(name: (T) -> String): Boolean =
    isNotEmpty() && asSequence().chunked(PROBE_WINDOW).all { batch ->
        validFileIndices(batch.map(name)).size == batch.size
    }

internal fun List<OfflineFileUnit>.safePreviousUnits(): List<OfflineFileUnit> =
    asSequence().chunked(PROBE_WINDOW).flatMap { batch ->
        validFileIndices(batch.map { it.fileName }).map(batch::get)
    }.toList()

internal enum class FileRestore { FAIL, QUEUE, MOVE, READY }

internal fun DownloadItem.restorePlan(
    manifest: OfflineFileManifest?,
    location: StorageLocation,
    requeue: Boolean,
): FileRestore = checkNotNull(RustParsers.request(729, {
    text("RESTORE")
    text(kind.name)
    text(siteId.value)
    text(mediaId)
    flag(requeue)
    flag(location != storageLocation)
    flag(manifest != null)
    if (manifest != null) {
        text(manifest.kind)
        text(manifest.siteId)
        text(manifest.mediaId)
        flag(manifest.units.validFileNames { it.fileName })
    }
}) { FileRestore.valueOf(text()) }) { "Rust file restore (op 729) unavailable" }
