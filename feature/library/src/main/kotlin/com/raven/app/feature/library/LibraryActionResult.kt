package com.raven.app.feature.library

import kotlinx.coroutines.CancellationException

/** Keeps cancellation out of the operation's failure message and batch counters. */
internal inline fun <T> libraryActionResult(action: () -> T): Result<T> = try {
    Result.success(action())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
