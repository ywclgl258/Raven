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
        checkNotNull(RustParsers.request(724, {
            text(name)
            text(result.name)
        }) { valueOf(text()) }) { "Rust gallery transition (op 724) unavailable" }
}
