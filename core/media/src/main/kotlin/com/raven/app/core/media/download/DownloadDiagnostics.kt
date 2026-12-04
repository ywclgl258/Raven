package com.raven.app.core.media.download

import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException

/** Keeps independent download work running after an operational failure. */
internal inline fun <T> withDownloadFallback(
    tag: String,
    message: String,
    fallback: T,
    action: () -> T,
): T = try {
    action()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    // RavenLog keeps exception types and frames. Callers supply a static message.
    RavenLog.w(tag, message, failure)
    fallback
}
