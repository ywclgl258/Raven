package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.NativePreferenceValue
import com.raven.app.core.database.NativeSqliteConnection
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** P4 step 5: `DataStore<Preferences>` over the Rust `preference_values` table (ops 560/561/563). */
class SqlitePreferenceDataStoreTest {
    @Test
    fun write_update_and_delete_round_trip_through_preference_values() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            val store = SqlitePreferenceDataStore(connection, clock = { 11L })
            assertTrue(store.data.first().asMap().isEmpty())

            store.updateData { prefs ->
                val next = prefs.toMutablePreferences()
                next[stringPreferencesKey("theme_mode")] = "DARK"
                next[booleanPreferencesKey("incognito_mode")] = true
                next[intPreferencesKey("reader_prefetch_pages")] = 4
                next[longPreferencesKey("webdav_last_sync_at")] = 1_700_000_000_000L
                next[floatPreferencesKey("subtitle_font_scale")] = 1.25f
                next[stringSetPreferencesKey("pinned_site_ids")] = setOf("nhentai", "iwara")
                next[stringPreferencesKey("site_language_nhentai")] = "zh"
                next.toPreferences()
            }

            assertEquals("DARK", store.data.first()[stringPreferencesKey("theme_mode")])
            assertEquals(
                listOf(
                    NativePreferenceValue("incognito_mode", "boolean", "true", 11),
                    NativePreferenceValue("pinned_site_ids", "stringset", "[\"iwara\",\"nhentai\"]", 11),
                    NativePreferenceValue("reader_prefetch_pages", "int", "4", 11),
                    NativePreferenceValue("subtitle_font_scale", "float", "1.25", 11),
                    NativePreferenceValue("theme_mode", "string", "DARK", 11),
                    NativePreferenceValue("webdav_last_sync_at", "long", "1700000000000", 11),
                ),
                connection.readPreferences("global"),
            )
            assertEquals(
                listOf(NativePreferenceValue("site_language_nhentai", "string", "zh", 11)),
                connection.readPreferences("nhentai"),
            )

            // A second store over the same connection sees the persisted snapshot.
            val reopened = SqlitePreferenceDataStore(connection, clock = { 12L })
            assertEquals(store.data.first().asMap(), reopened.data.first().asMap())

            // Only changed keys are written; removed keys delete their row.
            reopened.updateData { prefs ->
                val next = prefs.toMutablePreferences()
                next[stringPreferencesKey("theme_mode")] = "LIGHT"
                next.remove(stringPreferencesKey("site_language_nhentai"))
                next.toPreferences()
            }
            assertEquals("LIGHT", reopened.data.first()[stringPreferencesKey("theme_mode")])
            assertNull(reopened.data.first()[stringPreferencesKey("site_language_nhentai")])
            assertEquals(12L, connection.readPreferences("global", "theme_mode").single().updatedAt)
            assertEquals(11L, connection.readPreferences("global", "incognito_mode").single().updatedAt)
            assertTrue(connection.readPreferences("nhentai").isEmpty())
        }
    }

    @Test
    fun failed_delete_rolls_back_the_whole_batch_and_keeps_the_flow_unchanged() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            val store = SqlitePreferenceDataStore(connection, clock = { 21L })
            runBlocking {
                store.updateData { prefs ->
                    val next = prefs.toMutablePreferences()
                    next[stringPreferencesKey("a")] = "one"
                    next[stringPreferencesKey("b")] = "two"
                    next.toPreferences()
                }
            }
            val before = runBlocking { store.data.first() }
            connection.execute(
                "CREATE TRIGGER block_delete BEFORE DELETE ON preference_values WHEN OLD.key = 'b' " +
                    "BEGIN SELECT RAISE(IGNORE); END",
            )
            val error = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    store.updateData { prefs ->
                        val next = prefs.toMutablePreferences()
                        next[stringPreferencesKey("a")] = "changed"
                        next.remove(stringPreferencesKey("b"))
                        next.toPreferences()
                    }
                }
            }
            assertTrue(error.message.orEmpty().contains("not deleted"))
            // Both the table and the published snapshot stay at the pre-update state.
            assertEquals(before, runBlocking { store.data.first() })
            assertEquals("one", connection.readPreferences("global", "a").single().value)
            assertEquals("two", connection.readPreferences("global", "b").single().value)
        }
    }

    @Test
    fun rows_with_unknown_types_are_skipped_on_read() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            val store = SqlitePreferenceDataStore(connection, clock = { 5L })
            store.updateData { prefs ->
                val next = prefs.toMutablePreferences()
                next[stringPreferencesKey("theme_mode")] = "DARK"
                next.toPreferences()
            }
            connection.execute(
                "INSERT INTO preference_values (scope, key, type, value, updated_at) VALUES (?1, ?2, ?3, ?4, ?5)",
                listOf("global", "future_setting", "json_v2", "{bad", 9L),
            )

            val reloaded = SqlitePreferenceDataStore(connection, clock = { 6L })
            val map = reloaded.data.first().asMap()
            assertEquals(setOf("theme_mode"), map.keys.map { it.name }.toSet())
        }
    }

    @Test
    fun update_data_executes_on_injected_io_dispatcher() = runBlocking {
        assumeTrue(RustParsers.load())
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "prefs-io-test") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            NativeSqliteConnection.openInMemory().use { connection ->
                val store = SqlitePreferenceDataStore(
                    connection = connection,
                    clock = { 30L },
                    dispatchers = CustomAppDispatchers(io = dispatcher),
                )
                var observedThread: String? = null
                store.updateData { prefs ->
                    observedThread = Thread.currentThread().name
                    val next = prefs.toMutablePreferences()
                    next[stringPreferencesKey("theme_mode")] = "DARK"
                    next.toPreferences()
                }
                assertTrue(
                    "Expected thread name starting with 'prefs-io-test', got '$observedThread'",
                    observedThread?.startsWith("prefs-io-test") == true,
                )
                assertEquals("DARK", connection.readPreferences("global", "theme_mode").single().value)
            }
        } finally {
            dispatcher.close()
        }
    }
}
