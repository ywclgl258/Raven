package com.raven.app.core.common

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Rust admits FIFO tickets. The host retains only the continuations it needs to wake. */
class NativeWorkQueue(private val parallelism: Int) {
    private val waiting = mutableMapOf<Int, CompletableDeferred<Unit>>()
    private var handle = 0

    suspend fun <T> withPermit(work: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        val (ticket, wake) = synchronized(waiting) {
            val admission = NativeScheduling.enter(handle, parallelism)
            handle = admission.queue
            val ticket = admission.ticket
            val wake = if (admission.admitted) null else CompletableDeferred<Unit>().also { waiting[ticket] = it }
            ticket to wake
        }
        try {
            wake?.await()
            return work()
        } finally {
            val next = synchronized(waiting) {
                waiting.remove(ticket)
                val (granted, idle) = NativeScheduling.leave(handle, ticket)
                if (idle) handle = 0
                waiting.remove(granted)
            }
            next?.complete(Unit)
        }
    }
}
