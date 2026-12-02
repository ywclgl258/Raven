package com.raven.app.feature.reader

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class ReaderPendingCommand<T>(val id: Long, val event: T)

/** Keeps commands until the active UI has handled them synchronously. */
internal class ReaderPendingCommands<T> {
    private val pending = MutableStateFlow<List<ReaderPendingCommand<T>>>(emptyList())
    val state = pending.asStateFlow()
    private val dispatchLock = Mutex()
    private var nextId = 0L
    private var activeId: Long? = null
    private var closed = false

    @Synchronized
    fun publish(event: T): Boolean {
        if (closed) return false
        pending.value = pending.value + ReaderPendingCommand(++nextId, event)
        return true
    }

    suspend fun handle(id: Long, action: suspend (T) -> Unit) = dispatchLock.withLock {
        val command = synchronized(this) {
            val head = pending.value.firstOrNull()?.takeIf { it.id == id } ?: return@withLock
            activeId = id
            head
        }
        try {
            action(command.event)
            synchronized(this) { pending.value = pending.value.dropWhile { it.id == id } }
        } finally {
            synchronized(this) { activeId = null }
        }
    }

    @Synchronized
    fun close(): List<T> {
        closed = true
        val abandoned = pending.value.filterNot { it.id == activeId }.map { it.event }
        pending.value = emptyList()
        return abandoned
    }
}
