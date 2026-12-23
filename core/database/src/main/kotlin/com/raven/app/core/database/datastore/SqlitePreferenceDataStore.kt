package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.database.NativeSqliteConnection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * P4 step 5: a [DataStore] backed by the Rust-owned `preference_values` table (ops 560/561/563),
 * so [SettingsDataStore] can read and write the Rust preference store unchanged.
 *
 * Reads load every scope once (an empty scope reads all rows; key names stay unique because
 * dynamic site keys carry their prefix). [updateData] writes only the keys that changed and
 * deletes removed keys, then publishes the new snapshot. Rows written with a newer/unknown
 * type are skipped on read rather than failing the store.
 */
class SqlitePreferenceDataStore(
    private val connection: NativeSqliteConnection,
    private val clock: () -> Long = System::currentTimeMillis,
) : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(readAll())

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock {
            val current = state.value
            val updated = transform(current).toPreferences()
            val before = current.asMap()
            val after = updated.asMap()
            val updatedAt = clock()
            for ((key, value) in after) {
                if (before[key] != value) {
                    val (type, text) = encodePreferenceValue(key.name, value)
                    connection.writePreference(preferenceScopeFor(key.name), key.name, type, text, updatedAt)
                }
            }
            for (key in before.keys) {
                if (key !in after) {
                    connection.deletePreference(preferenceScopeFor(key.name), key.name)
                }
            }
            state.value = updated
            updated
        }

    private fun readAll(): Preferences {
        val prefs = mutablePreferencesOf()
        for (row in connection.readPreferences(scope = "")) {
            when (row.type) {
                PREFERENCE_TYPE_BOOLEAN ->
                    row.value.toBooleanStrictOrNull()?.let { prefs[booleanPreferencesKey(row.key)] = it }
                PREFERENCE_TYPE_INT ->
                    row.value.toIntOrNull()?.let { prefs[intPreferencesKey(row.key)] = it }
                PREFERENCE_TYPE_LONG ->
                    row.value.toLongOrNull()?.let { prefs[longPreferencesKey(row.key)] = it }
                PREFERENCE_TYPE_FLOAT ->
                    row.value.toFloatOrNull()?.let { prefs[floatPreferencesKey(row.key)] = it }
                PREFERENCE_TYPE_STRING -> prefs[stringPreferencesKey(row.key)] = row.value
                PREFERENCE_TYPE_STRING_SET ->
                    prefs[stringSetPreferencesKey(row.key)] = SettingsSerialization.decodeStringSet(row.value)
            }
        }
        return prefs.toPreferences()
    }
}
