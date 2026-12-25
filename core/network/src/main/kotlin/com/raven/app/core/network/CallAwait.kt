package com.raven.app.core.network

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Response

/**
 * Coroutine-cancellable [RavenHttpCall.enqueue] bridge shared by feature modules (`RavenUpdater`,
 * `TagDictionarySyncer`, `WebDavSyncClient`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun RavenHttpCall.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : RavenHttpCallback {
        override fun onFailure(call: RavenHttpCall, e: IOException) {
            if (!continuation.isActive) return
            if (call.isCanceled() && !continuation.context.isActive) {
                continuation.cancel(CancellationException("Call cancelled", e))
                return
            }
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: RavenHttpCall, response: Response) {
            if (!continuation.isActive) {
                response.close()
                return
            }
            continuation.resume(response) { _, _, _ ->
                response.close()
            }
        }
    })
}
