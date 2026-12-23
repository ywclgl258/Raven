package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.InMemoryPreferencesDataStore
import com.raven.app.core.database.NativePreferenceValue
import com.raven.app.core.database.NativeSqliteConnection
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** P4 step 5: DataStore → `preference_values` one-time re-entrant import (ops 560..562). */
class SettingsPreferenceImportTest {
    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun import_maps_types_and_scopes_is_idempotent_and_writes_the_marker_last() {
        assumeTrue(RustParsers.load())
        val file = Files.createTempFile("raven_settings", ".pb").toFile()
        try {
            file.writeBytes("snapshot-1".toByteArray())
            val preferences = preferencesOf(
                stringPreferencesKey("theme_mode") to "DARK",
                booleanPreferencesKey("auto_fullscreen") to true,
                intPreferencesKey("reader_prefetch_pages") to 3,
                floatPreferencesKey("subtitle_font_scale") to 1.15f,
                longPreferencesKey("webdav_last_sync_at") to 1_700_000_000_000L,
                stringSetPreferencesKey("pinned_site_ids") to setOf("nhentai", "iwara"),
                stringPreferencesKey("site_language_nhentai") to "zh",
                stringPreferencesKey("site_explore_filter_r34v") to "{\"k\":1}",
                stringPreferencesKey("applied_backup_restore_id") to "restore-1",
                stringPreferencesKey("legacy_portable_settings") to "{}",
            )
            NativeSqliteConnection.openInMemory().use { connection ->
                // A fresh database provisions `preference_values` on first preference access.
                val importer = SettingsPreferenceImport(clock = { 77L })
                assertEquals(
                    PreferenceImportOutcome.Imported(8),
                    importer.importIfNeeded(connection, preferences, file),
                )

                val global = connection.readPreferences("global")
                assertEquals(
                    listOf(
                        NativePreferenceValue("auto_fullscreen", "boolean", "true", 77),
                        NativePreferenceValue("pinned_site_ids", "stringset", "[\"iwara\",\"nhentai\"]", 77),
                        NativePreferenceValue(SettingsPreferenceImport.IMPORT_STATE_KEY, "string", sha256("snapshot-1"), 77),
                        NativePreferenceValue("reader_prefetch_pages", "int", "3", 77),
                        NativePreferenceValue("subtitle_font_scale", "float", "1.15", 77),
                        NativePreferenceValue("theme_mode", "string", "DARK", 77),
                        NativePreferenceValue("webdav_last_sync_at", "long", "1700000000000", 77),
                    ),
                    global,
                )
                assertTrue(global.none { it.key == "applied_backup_restore_id" || it.key == "legacy_portable_settings" })
                assertEquals(
                    listOf(NativePreferenceValue("site_language_nhentai", "string", "zh", 77)),
                    connection.readPreferences("nhentai"),
                )
                assertEquals(
                    listOf(NativePreferenceValue("site_explore_filter_r34v", "string", "{\"k\":1}", 77)),
                    connection.readPreferences("r34v"),
                )

                // Same digest: nothing is written again, including the marker.
                assertEquals(
                    PreferenceImportOutcome.UpToDate,
                    SettingsPreferenceImport(clock = { 88L }).importIfNeeded(connection, preferences, file),
                )
                assertEquals(77L, connection.readPreferences("global", SettingsPreferenceImport.IMPORT_STATE_KEY).single().updatedAt)

                // New digest: the whole snapshot is re-imported and the marker moves with it.
                file.writeBytes("snapshot-2".toByteArray())
                val changed = preferencesOf(
                    stringPreferencesKey("theme_mode") to "LIGHT",
                    intPreferencesKey("reader_prefetch_pages") to 5,
                )
                assertEquals(
                    PreferenceImportOutcome.Imported(2),
                    SettingsPreferenceImport(clock = { 99L }).importIfNeeded(connection, changed, file),
                )
                assertEquals("LIGHT", connection.readPreferences("global", "theme_mode").single().value)
                assertEquals(
                    sha256("snapshot-2"),
                    connection.readPreferences("global", SettingsPreferenceImport.IMPORT_STATE_KEY).single().value,
                )
                // Rows from the previous snapshot that are gone now remain untouched by design:
                // the import is an upsert snapshot, not a delete-and-replace.
                assertEquals("[\"iwara\",\"nhentai\"]", connection.readPreferences("global", "pinned_site_ids").single().value)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun unsupported_value_type_fails_the_import_before_anything_is_written() {
        assumeTrue(RustParsers.load())
        val file = Files.createTempFile("raven_settings", ".pb").toFile()
        try {
            file.writeBytes("snapshot".toByteArray())
            val preferences = preferencesOf(
                stringPreferencesKey("theme_mode") to "DARK",
                doublePreferencesKey("some_ratio") to 1.5,
            )
            NativeSqliteConnection.openInMemory().use { connection ->
                assertThrows(IllegalStateException::class.java) {
                    SettingsPreferenceImport(clock = { 1L }).importIfNeeded(connection, preferences, file)
                }
                assertTrue(connection.readPreferences("global").isEmpty())
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun ignored_marker_write_is_reported_and_leaves_no_import_marker() {
        assumeTrue(RustParsers.load())
        val file = Files.createTempFile("raven_settings", ".pb").toFile()
        try {
            file.writeBytes("snapshot".toByteArray())
            NativeSqliteConnection.openInMemory().use { connection ->
                // First preference access provisions `preference_values`; then a BEFORE trigger
                // silently ignores the completion-marker write (affected = 0).
                connection.writePreference("global", "seed", "string", "x", updatedAt = 1)
                connection.execute(
                    "CREATE TRIGGER preference_skip_marker BEFORE INSERT ON preference_values " +
                        "WHEN NEW.key = 'prefs_import_state' BEGIN SELECT RAISE(IGNORE); END",
                )
                val error = assertThrows(IllegalStateException::class.java) {
                    SettingsPreferenceImport(clock = { 5L }).importIfNeeded(
                        connection,
                        preferencesOf(stringPreferencesKey("theme_mode") to "DARK"),
                        file,
                    )
                }
                assertTrue(error.message.orEmpty().contains("not written"))
                assertTrue(
                    connection.readPreferences("global", SettingsPreferenceImport.IMPORT_STATE_KEY).isEmpty(),
                )
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun migrate_if_present_imports_into_the_database_file_and_skips_when_missing() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_prefs_migration").toFile()
        try {
            val databaseFile = File(dir, "raven.db")
            val preferencesFile = File(dir, "raven_settings.preferences_pb")
            preferencesFile.writeBytes("snapshot".toByteArray())
            val dataStore = InMemoryPreferencesDataStore(
                preferencesOf(
                    stringPreferencesKey("theme_mode") to "DARK",
                    stringPreferencesKey("site_language_nhentai") to "zh",
                ),
            )
            val migration = SettingsPreferenceMigration(clock = { 7L })

            // Fresh install: no database file yet, so the import does not create one.
            assertEquals(
                null,
                runBlocking { migration.migrateIfPresent(databaseFile, preferencesFile, dataStore) },
            )
            assertTrue(!databaseFile.exists())

            // Upgrade: an existing database receives the snapshot, then is idempotent.
            NativeSqliteConnection.open(databaseFile.absolutePath).use { }
            assertEquals(
                PreferenceImportOutcome.Imported(2),
                runBlocking { migration.migrateIfPresent(databaseFile, preferencesFile, dataStore) },
            )
            assertEquals(
                PreferenceImportOutcome.UpToDate,
                runBlocking { migration.migrateIfPresent(databaseFile, preferencesFile, dataStore) },
            )
            NativeSqliteConnection.open(databaseFile.absolutePath).use { connection ->
                assertEquals("DARK", connection.readPreferences("global", "theme_mode").single().value)
                assertEquals("zh", connection.readPreferences("nhentai", "site_language_nhentai").single().value)
                assertEquals(1, connection.readPreferences("global", SettingsPreferenceImport.IMPORT_STATE_KEY).size)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
