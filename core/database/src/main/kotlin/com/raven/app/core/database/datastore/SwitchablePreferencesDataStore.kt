package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * P4 step 5: a [DataStore] that starts on the existing `raven_settings` DataStore and can be
 * switched to the Rust-backed [SqlitePreferenceDataStore] once the one-time import succeeded.
 *
 * With `startGated = true` (the native library was built with the `sqlite` feature) every read
 * and write waits until [activate] or [activateFallback] selects the backend, so no consumer
 * can observe stale legacy settings while the import runs and no concurrent write can land in
 * the legacy store and disappear at activation. With `startGated = false` (release builds
 * without the Rust SQLite feature) the legacy store is used immediately.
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
) : DataStore<Preferences> {
    constructor(legacyStore: DataStore<Preferences>, startGated: Boolean = false) : this({ legacyStore }, startGated)

    private val lazyLegacy = lazy(legacyProvider)

    internal val legacyStore: DataStore<Preferences> get() = lazyLegacy.value

    private val current = MutableStateFlow<DataStore<Preferences>?>(if (startGated) null else legacyStore)

    private val ready = CompletableDeferred<Unit>().apply {
        if (!startGated) complete(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val data: Flow<Preferences> = flow {
        ready.await()
        emitAll(current.filterNotNull().flatMapLatest { store -> store.data })
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        ready.await()
        return checkNotNull(current.value).updateData(transform)
    }

    /** Switches reads and writes to [next] (the Rust preference store) and opens the gate. */
    suspend fun activate(next: DataStore<Preferences>) {
        current.value = next
        ready.complete(Unit)
    }

    /** Releases a gated store back to the legacy DataStore (used when activation fails). */
    suspend fun activateFallback() {
        current.value = legacyStore
        ready.complete(Unit)
    }
}
