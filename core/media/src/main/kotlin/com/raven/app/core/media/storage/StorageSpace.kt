package com.raven.app.core.media.storage

import android.os.StatFs
import java.io.File

/** Current bytes available on the volume, excluding reserved blocks and reclaimable caches. */
fun availableStorageBytes(path: File): Long = try {
    StatFs(path.path).availableBytes
} catch (_: IllegalArgumentException) {
    // StatFs throws on a failed filesystem lookup. Treat an unavailable path as out of space.
    0L
}
