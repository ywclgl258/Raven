package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers

internal enum class GalleryOutcome {
    OK, STALE, PARTIAL, CANCELLED, WAIT, ERROR,
}

/** A native transition completes before the next Android IO operation can suspend. */
internal enum class GalleryOperation {
    CLAIM, PREPARE, BEGIN, TRANSFER, FLUSH, COMMIT, RECOVERY, COMPLETE, NOTIFY,
    REQUEUE, RETRY, FAIL, DONE;

    fun next(result: GalleryOutcome): GalleryOperation =
        RustParsers.request(724, {
            text(name)
            text(result.name)
        }) { valueOf(text()) } ?: compatible(result)

    private fun compatible(result: GalleryOutcome): GalleryOperation {
        if (this == TRANSFER) return FLUSH
        return when (result) {
            GalleryOutcome.STALE -> DONE
            GalleryOutcome.PARTIAL -> COMPLETE
            GalleryOutcome.CANCELLED -> REQUEUE
            GalleryOutcome.WAIT -> RETRY
            GalleryOutcome.ERROR -> FAIL
            GalleryOutcome.OK -> when (this) {
                CLAIM -> PREPARE
                PREPARE -> BEGIN
                BEGIN -> TRANSFER
                FLUSH -> COMMIT
                COMMIT -> RECOVERY
                RECOVERY -> COMPLETE
                COMPLETE -> NOTIFY
                NOTIFY -> DONE
                else -> error("Terminal gallery operation $this")
            }
        }
    }
}
