package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * P4 step 5: a [DataStore] that starts on the existing `raven_settings` DataStore and can be
 * switched to the Rust-backed [SqlitePreferenceDataStore] once the one-time import succeeded.
 * Until [activate] is called every read and write uses the fallback, so an unavailable Rust
 * SQLite layer leaves the old behaviour untouched (read-only fallback switch).
 */
class SwitchablePreferencesDataStore(
    private val fallback: DataStore<Preferences>,
) : DataStore<Preferences> {
    private val delegate = MutableStateFlow<DataStore<Preferences>>(fallback)
    private val mutex = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val data: Flow<Preferences> = delegate.flatMapLatest { store -> store.data }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { delegate.value.updateData(transform) }

    /** Switches reads and writes to [next]; call only after the import wrote the full snapshot. */
    suspend fun activate(next: DataStore<Preferences>) {
        mutex.withLock { delegate.value = next }
    }
}
