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
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.NativePreferenceDelete
import com.raven.app.core.database.NativePreferenceImport
import com.raven.app.core.database.NativeSqliteConnection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * P4 step 5: a [DataStore] backed by the Rust-owned `preference_values` table (ops 560/561/563),
 * so [SettingsDataStore] can read and write the Rust preference store unchanged.
 *
 * Reads load every scope once (an empty scope reads all rows; key names stay unique because
 * dynamic site keys carry their prefix). [updateData] applies only the changed keys and the
 * removed keys in one Rust transaction (op 564), so a mid-batch failure leaves both the table
 * and the published snapshot untouched. Rows written with a newer/unknown type are skipped on
 * read rather than failing the store.
 */
class SqlitePreferenceDataStore(
    private val connection: NativeSqliteConnection,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
) : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(readAll())

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        withContext(dispatchers.io) {
            mutex.withLock {
                val current = state.value
                val updated = transform(current).toPreferences()
                val before = current.asMap()
                val after = updated.asMap()
                val updatedAt = clock()
                val upserts = after.entries
                    .filter { (key, value) -> before[key] != value }
                    .map { (key, value) ->
                        val (type, text) = encodePreferenceValue(key.name, value)
                        NativePreferenceImport(preferenceScopeFor(key.name), key.name, type, text, updatedAt)
                    }
                val deletes = before.keys
                    .filter { it !in after }
                    .map { NativePreferenceDelete(preferenceScopeFor(it.name), it.name) }
                if (upserts.isNotEmpty() || deletes.isNotEmpty()) {
                    connection.applyPreferences(upserts, deletes)
                }
                state.value = updated
                updated
            }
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
