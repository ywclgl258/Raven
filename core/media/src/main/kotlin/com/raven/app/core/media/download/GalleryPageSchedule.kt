package com.raven.app.core.media.download

import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.common.NativeScheduling.PageGrant
import kotlin.time.TimeSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * One short-lived native cursor for the current gallery claim. A worker owns its
 * selected page through transient retries, until the repository accepts its progress.
 */
internal class GalleryPageSchedule(
    plan: GalleryTransferPlan,
    private val elapsedMs: () -> Long = TimeSource.Monotonic.markNow().let { start ->
        { start.elapsedNow().inWholeMilliseconds }
    },
) {
    private var current: PageGrant? = PageGrant(ByteArray(0), -1, 0, false)
    val complete: Boolean get() = synchronized(this) { current?.complete == true }

    init {
        event("OPEN", plan.workerDelays.size, plan.pages.size)
    }

    suspend fun next(worker: Int): Int? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val grant = event("TAKE", worker) ?: return null
            if (grant.waitMs == 0L) return grant.index.takeIf { it >= 0 }
            delay(grant.waitMs)
        }
    }

    fun rateLimited(worker: Int, waitMs: Long) {
        event("LIMIT", worker, waitMs = waitMs)
    }

    @Synchronized
    fun saved(worker: Int, index: Int, accepted: Boolean) {
        if (accepted) event("SAVED", worker, index) else current = null
    }

    @Synchronized
    private fun event(name: String, worker: Int, index: Int = -1, waitMs: Long = 0L): PageGrant? {
        val previous = current ?: return null
        return NativeScheduling.gallery(previous.frame, name, worker, index, elapsedMs(), waitMs)
            .also { current = it }
    }
}
