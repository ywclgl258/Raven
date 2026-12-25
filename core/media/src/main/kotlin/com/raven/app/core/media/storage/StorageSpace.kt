package com.raven.app.core.media.storage

import android.annotation.SuppressLint
import android.os.StatFs
import com.raven.app.core.common.log.RavenLog
import java.io.File

/** Current bytes available on the volume, excluding reserved blocks and reclaimable caches. */
fun availableStorageBytes(path: File): Long = try {
    StatFs(path.path).availableBytes
} catch (error: IllegalArgumentException) {
    // StatFs throws on a failed filesystem lookup. Treat an unavailable path as out of space.
    RavenLog.w("StorageSpace", "Unable to read filesystem free space for ${path.path}", error)
    0L
}

/**
 * Free bytes for download preflight. `StatFs` needs a real Android filesystem; JVM unit tests
 * (and some odd volumes) report 0, so fall back to [File.getUsableSpace] before assuming full.
 */
@SuppressLint("UsableSpace") // Intentional fallback when StatFs reports 0 without a Context.
fun downloadAvailableBytes(path: File): Long =
    availableStorageBytes(path).takeIf { it > 0L } ?: path.usableSpace.coerceAtLeast(0L)
