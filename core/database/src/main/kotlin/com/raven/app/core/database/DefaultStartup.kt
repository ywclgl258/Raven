package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The default process must claim access before creating the graph or starting workers. */
sealed interface DefaultStartup {
    class Granted internal constructor(id: Int) : DefaultStartup, Closeable {
        private val handle = AtomicInteger(id)

        override fun close() {
            val id = handle.getAndSet(0)
            if (id != 0) {
                check(RustParsers.request(575, { int(id) }) { flag() } == true) {
                    "Default database startup lease was not released"
                }
            }
        }
    }

    data class Waiting(val retryAfterMillis: Long) : DefaultStartup
    data object Unavailable : DefaultStartup

    companion object {
        fun tryAcquire(library: File): DefaultStartup {
            val grant = RustParsers.request(574, { text(library.absolutePath) }) {
                when (val result = int()) {
                    -1 -> Unavailable
                    0 -> Waiting(int().toLong().also { require(it > 0L) })
                    else -> Granted(result.also { require(it > 0) })
                }
            }
            return checkNotNull(grant) { "Invalid database startup response" }
        }
    }
}
