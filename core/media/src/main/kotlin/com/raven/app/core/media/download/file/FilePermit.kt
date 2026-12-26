package com.raven.app.core.media.download.file

import com.raven.app.core.common.NativeScheduling
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** Rust owns priority and permits. Android retains only suspended continuations. */
internal class FilePermit(private val priority: Int, private val createdAt: Long) {
    private var ticket: Long? = null
    private var wake: CompletableDeferred<Unit>? = null

    /** Submit in queue order before the IO dispatcher can reorder cold-start jobs. */
    fun reserve() {
        check(ticket == null)
        wake = synchronized(waiting) {
            val (id, admitted) = NativeScheduling.reserveFile(priority, createdAt)
            ticket = id
            if (admitted) null else CompletableDeferred<Unit>().also { waiting[id] = it }
        }
    }

    suspend fun acquire() {
        currentCoroutineContext().ensureActive()
        if (ticket == null) reserve()
        wake?.await()
        currentCoroutineContext().ensureActive()
    }

    suspend fun startExecution(open: () -> Long): Long {
        while (true) {
            val prior = closed.value
            val run = open()
            if (run > 0) return run
            // The active runs may themselves be waiting for a network slot.
            // Release ours before waiting, then re-enter by the original priority.
            release()
            closed.first { it != prior }
            acquire()
        }
    }

    fun closeExecution(run: Long) {
        check(NativeScheduling.closeFile(run)) { "下载任务已释放" }
        closed.update { it + 1 }
    }

    fun release() {
        val id = ticket ?: return
        val next = synchronized(waiting) {
            ticket = null
            wake = null
            waiting.remove(id)
            val granted = NativeScheduling.returnFile(id)
            if (granted == 0L) null else checkNotNull(waiting.remove(granted))
        }
        next?.complete(Unit)
    }

    private companion object {
        val closed = MutableStateFlow(0L)
        val waiting = mutableMapOf<Long, CompletableDeferred<Unit>>()
    }
}
