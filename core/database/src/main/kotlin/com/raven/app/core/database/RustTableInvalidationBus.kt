package com.raven.app.core.database

import com.raven.app.core.common.AppDispatchers
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * Lossless per-table invalidation bus for the Rust-owned SQLite connection.
 *
 * Each table tracks a monotonically increasing [MutableStateFlow] version counter. Bursts of
 * commits coalesce naturally without dropping notifications, and observers always run their
 * query on [AppDispatchers.io] outside the runner mutex before emitting downstream.
 */
internal class RustTableInvalidationBus {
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun <T> observe(
        tables: Set<String>,
        dispatchers: AppDispatchers,
        query: suspend () -> T,
    ): Flow<T> {
        val signal: Flow<Unit> = if (tables.isEmpty()) {
            flowOf(Unit)
        } else {
            combine(tables.map(::counter)) { Unit }
        }
        return signal.mapLatest {
            withContext(dispatchers.io) { query() }
        }
    }
}
