package com.raven.app.core.database

import com.raven.app.core.common.AppDispatchers
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lossless per-table invalidation bus for the Rust-owned SQLite connection.
 *
 * Each table tracks a monotonically increasing [MutableStateFlow] version counter. Bursts of
 * commits coalesce naturally without dropping notifications, and observers always run their
 * query on [AppDispatchers.io] outside the runner mutex before emitting downstream.
 *
 * High-frequency tables additionally collapse bursts within [throttleMs]: the first signal is
 * emitted immediately and the last change of a burst is always observed as a trailing emission.
 */
internal class RustTableInvalidationBus(
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
    private val throttledTables: Set<String> = HIGH_FREQUENCY_TABLES,
) {
    private val versions = ConcurrentHashMap<String, MutableStateFlow<Long>>()

    private fun counter(table: String): MutableStateFlow<Long> =
        versions.computeIfAbsent(table.lowercase()) { MutableStateFlow(0L) }

    fun notifyCommitted(tables: Collection<String>) {
        if (tables.isEmpty()) return
        for (table in tables) {
            val state = counter(table)
            state.value = state.value + 1L
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> observe(
        tables: Set<String>,
        dispatchers: AppDispatchers,
        minimumWindowMs: Long = 0,
        query: suspend () -> T,
    ): Flow<T> {
        val signal: Flow<Unit> = if (tables.isEmpty()) {
            flowOf(Unit)
        } else {
            val combined = combine(tables.map(::counter)) { }
            val window = maxOf(throttleMs, minimumWindowMs)
            if (window > 0L && tables.any { it.lowercase() in throttledTables }) {
                combined.throttleLeadingTrailing(window)
            } else {
                combined
            }
        }
        return signal.mapLatest {
            withContext(dispatchers.io) { query() }
        }
    }

    /**
     * Leading + trailing throttle for a unit signal: the first emission passes through at once,
     * changes during the window conflate into one trailing emission at the end of the window.
     */
    private fun Flow<Unit>.throttleLeadingTrailing(windowMs: Long): Flow<Unit> = channelFlow {
        val signals = Channel<Unit>(Channel.CONFLATED)
        val upstream = launch {
            try {
                collect { signals.trySend(Unit) }
            } finally {
                signals.close()
            }
        }
        try {
            while (true) {
                signals.receiveCatching().getOrNull() ?: break
                send(Unit)
                delay(windowMs)
            }
        } finally {
            upstream.cancel()
        }
    }

    private companion object {
        const val DEFAULT_THROTTLE_MS: Long = 120L
        val HIGH_FREQUENCY_TABLES: Set<String> = setOf(
            "download_items",
            "watch_progress",
            "reading_progress",
            "media_tag_cache",
        )
    }
}
