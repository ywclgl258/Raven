package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Reclaims `incoming-*` staging folders left behind when the process was killed mid-import.
 *
 * Imports copy into `libraryRoot/incoming-<uuid>` and only then rename it into place, so any
 * staging folder that survives a crash is uncommitted data. Folders are only removed once they are
 * older than [MIN_ORPHAN_AGE_MS] and carry the import naming scheme, so a live import running in
 * another process is never deleted.
 */
object OrphanedImportStaging {
    const val PREFIX: String = "incoming-"
    val MIN_ORPHAN_AGE_MS: Long = TimeUnit.HOURS.toMillis(1)

    data class ReclaimResult(
        val removedFolders: Int,
        val reclaimedBytes: Long,
    )

    fun isStagingName(name: String): Boolean =
        name.startsWith(PREFIX) && name.length > PREFIX.length

    /**
     * @param nowMs injected clock so the age rule stays deterministic in tests.
     * @param minAgeMs minimum age before a staging folder counts as orphaned.
     */
    fun reclaim(
        libraryRoot: File,
        nowMs: Long = System.currentTimeMillis(),
        minAgeMs: Long = MIN_ORPHAN_AGE_MS,
    ): ReclaimResult {
        var removed = 0
        var reclaimed = 0L
        val children = libraryRoot.listFiles()
        if (children == null && libraryRoot.isDirectory) RavenLog.w("OrphanedImportStaging", "Unable to list import staging")
        for (child in children.orEmpty()) {
            if (!child.isDirectory || !isStagingName(child.name) || !StorageRootManager.directChild(libraryRoot, child)) continue
            val ageMs = nowMs - child.lastModified()
            if (ageMs < minAgeMs) continue
            val size = suspendRunCatching {
                child.walkTopDown().onFail { _, error -> throw error }.filter { it.isFile }.sumOf(File::length)
            }.onFailure { RavenLog.w("OrphanedImportStaging", "Unable to measure abandoned staging", it) }.getOrDefault(0L)
            val deleted = suspendRunCatching { child.deleteRecursively() }
                .onFailure { RavenLog.w("OrphanedImportStaging", "Unable to remove abandoned staging", it) }
                .getOrNull()
            if (deleted == false) RavenLog.w("OrphanedImportStaging", "Unable to remove abandoned staging directory")
            if (deleted == true) {
                removed += 1
                reclaimed += size
            }
        }
        return ReclaimResult(removed, reclaimed)
    }
}
