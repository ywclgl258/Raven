package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * P4 step 5: a [DataStore] that starts on the existing `raven_settings` DataStore and can be
 * switched to the Rust-backed [SqlitePreferenceDataStore] once the one-time import succeeded.
 *
 * With `startGated = true` (the native library was built with the `sqlite` feature) every read
 * and write waits until [activate], [activateFallback], or [activateEmergencyInMemory] selects
 * the backend, bounded by [gateTimeoutMs] so a stalled startup can never hang consumers forever.
 * With `startGated = false` (release builds without the Rust SQLite feature) the legacy store is
 * used immediately.
 *
 * The legacy store is created strictly lazily from `legacyProvider` on first [legacyStore]
 * access. A gated router activated directly — the normal cutover startup, where the import
 * entry finds no legacy file or an already-imported marker — never instantiates the Android
 * DataStore at all; with `startGated = false` construction itself reads [legacyStore], keeping
 * the historical eager behavior.
 */
class SwitchablePreferencesDataStore(
    legacyProvider: () -> DataStore<Preferences>,
    startGated: Boolean = false,
    private val gateTimeoutMs: Long = DEFAULT_GATE_TIMEOUT_MS,
) : DataStore<Preferences> {
    constructor(
        legacyStore: DataStore<Preferences>,
        startGated: Boolean = false,
        gateTimeoutMs: Long = DEFAULT_GATE_TIMEOUT_MS,
    ) : this({ legacyStore }, startGated, gateTimeoutMs)

    private val gateLock = Any()
    private val lazyLegacy = lazy(legacyProvider)

    internal val legacyStore: DataStore<Preferences> get() = lazyLegacy.value

    private val current = MutableStateFlow<DataStore<Preferences>?>(if (startGated) null else legacyStore)

    private val ready = CompletableDeferred<Unit>().apply {
        if (!startGated) complete(Unit)
    }

    private var backendActivated: Boolean = false
    @Volatile private var emergencyActivated: Boolean = false
    val isUsingEmergencyStore: Boolean get() = emergencyActivated

    @OptIn(ExperimentalCoroutinesApi::class)
    override val data: Flow<Preferences> = flow {
        awaitReady()
        emitAll(current.filterNotNull().flatMapLatest { store -> store.data })
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        awaitReady()
        return checkNotNull(current.value).updateData(transform)
    }

    private suspend fun awaitReady() {
        if (ready.isCompleted) return
        val opened = withTimeoutOrNull(gateTimeoutMs) { ready.await() }
        if (opened == null) {
            RavenLog.w(TAG, "Preference gate timed out after ${gateTimeoutMs}ms; activating emergency in-memory store")
            activateEmergencyInMemory()
        }
    }

    /** Switches reads and writes to [next] (the Rust preference store) and opens the gate. */
    suspend fun activate(next: DataStore<Preferences>) {
        synchronized(gateLock) {
            if (backendActivated || emergencyActivated) return
            backendActivated = true
            current.value = next
            ready.complete(Unit)
        }
    }

    /** Releases a gated store back to the legacy DataStore (used when activation fails). */
    suspend fun activateFallback() {
        synchronized(gateLock) {
            if (ready.isCompleted) return
            current.value = legacyStore
            ready.complete(Unit)
        }
    }

    /**
     * Releases a gated store onto an empty in-memory [DataStore] so startup failure or timeout
     * degrades without touching the retired Android DataStore or hanging callers indefinitely.
     */
    suspend fun activateEmergencyInMemory() {
        synchronized(gateLock) {
            if (ready.isCompleted) return
            emergencyActivated = true
            current.value = EmergencyInMemoryPreferencesDataStore()
            ready.complete(Unit)
        }
    }

    companion object {
        private const val TAG: String = "SwitchablePrefs"
        const val DEFAULT_GATE_TIMEOUT_MS: Long = 10_000L
    }
}

private class EmergencyInMemoryPreferencesDataStore : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(emptyPreferences())

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock {
            val updated = transform(state.value)
            state.value = updated
            updated
        }
}
