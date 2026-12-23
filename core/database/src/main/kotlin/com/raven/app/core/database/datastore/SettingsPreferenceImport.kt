package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.NativePreferenceImport
import com.raven.app.core.database.NativeSqliteConnection
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.first

/**
 * P4 step 5 production entry: imports the DataStore snapshot into the **Rust-owned preference
 * database** (`raven_preferences.db`), never into the live Room file `raven.db` (P4 plan line
 * 135 forbids Room and a second SQLite stack writing the same database; the Rust connection
 * layer refuses files carrying Room's `room_master_table` marker). On success [router] is
 * switched to the SQLite-backed store so later reads and writes go through Rust; the
 * connection stays open for the process lifetime.
 *
 * The import reads the private legacy store (never the router, whose gate is still closed). On
 * any failure the connection is closed, the router is released back to the legacy store, and
 * the exception propagates so the caller can log it.
 */
suspend fun activateSqlitePreferenceStore(
    router: SwitchablePreferencesDataStore,
    databaseFile: File,
    preferencesFile: File,
    clock: () -> Long = System::currentTimeMillis,
    openConnection: (File) -> NativeSqliteConnection = {
        NativeSqliteConnection.open(it.absolutePath)
    },
): PreferenceImportOutcome {
    val connection = try {
        openConnection(databaseFile)
    } catch (failure: Throwable) {
        router.activateFallback()
        throw failure
    }
    return try {
        val outcome = SettingsPreferenceImport(clock = clock)
            .importIfNeeded(connection, router.legacyStore, preferencesFile)
        router.activate(SqlitePreferenceDataStore(connection, clock))
        outcome
    } catch (failure: Throwable) {
        connection.close()
        router.activateFallback()
        throw failure
    }
}

/** Result of [SettingsPreferenceImport.importIfNeeded]. */
sealed interface PreferenceImportOutcome {
    /** The DataStore file digest already matches `prefs_import_state`; nothing was written. */
    data object UpToDate : PreferenceImportOutcome

    /** Rows were committed and sample-verified; the completion marker was written afterwards. */
    data class Imported(val rows: Int) : PreferenceImportOutcome
}

/**
 * P4 step 5: one-time, re-entrant import of the `raven_settings` DataStore into the
 * Rust-owned `preference_values` table (ops 561/562).
 *
 * Idempotence: `prefs_import_state` (scope `global`) stores the SHA-256 of the DataStore
 * file bytes at the time of the last successful import. A rerun against the same digest
 * writes nothing; a new digest re-imports the whole snapshot atomically. The marker is
 * written only after the rows are committed and sampled read-backs match.
 *
 * Not migrated (stay in DataStore, see [SettingsPortableBackup]): `applied_backup_restore_id`
 * (restore bookkeeping) and `legacy_portable_settings` (the legacy payload the migration
 * itself reads). Android Keystore material never enters this table.
 */
class SettingsPreferenceImport(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun importIfNeeded(
        connection: NativeSqliteConnection,
        dataStore: DataStore<Preferences>,
        preferencesFile: File,
    ): PreferenceImportOutcome = importIfNeeded(connection, dataStore.data.first(), preferencesFile)

    fun importIfNeeded(
        connection: NativeSqliteConnection,
        preferences: Preferences,
        preferencesFile: File,
    ): PreferenceImportOutcome {
        val digest = fileDigest(preferencesFile)
        val state = connection.readPreferences(PREFERENCES_GLOBAL_SCOPE, IMPORT_STATE_KEY).firstOrNull()
        if (state?.value == digest) return PreferenceImportOutcome.UpToDate
        val updatedAt = clock()
        val rows = preferences.asMap().entries.mapNotNull { (key, value) ->
            rowFor(key.name, value, updatedAt)
        }
        connection.importPreferences(rows)
        verificationSample(rows).forEach { row ->
            val stored = connection.readPreferences(row.scope, row.key).firstOrNull()
            check(stored != null && stored.type == row.type && stored.value == row.value) {
                "preference verification failed for ${row.scope}/${row.key}: " +
                    "expected ${row.type}:${row.value}, stored ${stored?.type}:${stored?.value}"
            }
        }
        connection.writePreference(PREFERENCES_GLOBAL_SCOPE, IMPORT_STATE_KEY, PREFERENCE_TYPE_STRING, digest, updatedAt)
        return PreferenceImportOutcome.Imported(rows.size)
    }

    private fun rowFor(name: String, value: Any, updatedAt: Long): NativePreferenceImport? {
        if (name in EXCLUDED_KEYS) return null
        val (type, text) = encodePreferenceValue(name, value)
        return NativePreferenceImport(preferenceScopeFor(name), name, type, text, updatedAt)
    }

    private fun verificationSample(rows: List<NativePreferenceImport>): List<NativePreferenceImport> =
        if (rows.size <= VERIFICATION_SAMPLES) {
            rows
        } else {
            listOf(0, rows.size / 4, rows.size / 2, rows.size * 3 / 4, rows.lastIndex).map(rows::get)
        }

    private fun fileDigest(file: File): String {
        val bytes = if (file.exists()) file.readBytes() else ByteArray(0)
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val IMPORT_STATE_KEY: String = "prefs_import_state"
        private const val VERIFICATION_SAMPLES: Int = 5
        private val EXCLUDED_KEYS: Set<String> = setOf(
            SettingsKeys.APPLIED_RESTORE_ID.name,
            SettingsKeys.KEY_LEGACY_PORTABLE_SETTINGS,
        )
    }
}

internal const val PREFERENCE_TYPE_STRING: String = "string"
internal const val PREFERENCE_TYPE_BOOLEAN: String = "boolean"
internal const val PREFERENCE_TYPE_INT: String = "int"
internal const val PREFERENCE_TYPE_LONG: String = "long"
internal const val PREFERENCE_TYPE_FLOAT: String = "float"
internal const val PREFERENCE_TYPE_STRING_SET: String = "stringset"

/**
 * Encodes one DataStore preference value as `(type, text)` for `preference_values`.
 * DataStore's remaining type is Double; the app defines no double keys, so an unexpected value
 * fails loudly instead of being silently dropped.
 */
internal fun encodePreferenceValue(name: String, value: Any): Pair<String, String> = when (value) {
    is Boolean -> PREFERENCE_TYPE_BOOLEAN to value.toString()
    is Int -> PREFERENCE_TYPE_INT to value.toString()
    is Long -> PREFERENCE_TYPE_LONG to value.toString()
    is Float -> PREFERENCE_TYPE_FLOAT to value.toString()
    is String -> PREFERENCE_TYPE_STRING to value
    is Set<*> -> PREFERENCE_TYPE_STRING_SET to SettingsSerialization.encodeStringSet(
        value.map { it as? String ?: error("unsupported string set element for $name") }.toSet(),
    )
    else -> error("unsupported preference value type ${value::class.java.name} for $name")
}

/** Scope that owns every preference key without a site prefix. */
internal const val PREFERENCES_GLOBAL_SCOPE: String = "global"

/** Scope for a preference key: dynamic site keys live under the site id, others under global. */
internal fun preferenceScopeFor(name: String): String = when {
    name.startsWith(SettingsKeys.SITE_LANGUAGE_PREFIX) ->
        name.removePrefix(SettingsKeys.SITE_LANGUAGE_PREFIX)
    name.startsWith(SettingsKeys.SITE_EXPLORE_FILTER_PREFIX) ->
        name.removePrefix(SettingsKeys.SITE_EXPLORE_FILTER_PREFIX)
    else -> PREFERENCES_GLOBAL_SCOPE
}
