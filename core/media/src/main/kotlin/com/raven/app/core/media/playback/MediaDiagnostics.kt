package com.raven.app.core.media.playback

import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException

/** Use a fixed failure message. RavenLog retains exception types and frames without exception messages. */
internal inline fun <T> tryMediaOperation(tag: String, failureMessage: String, operation: () -> T): T? = try {
    operation()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    RavenLog.w(tag, failureMessage, error)
    null
}
