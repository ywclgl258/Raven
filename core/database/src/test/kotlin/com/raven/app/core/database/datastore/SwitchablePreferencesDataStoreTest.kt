package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.InMemoryPreferencesDataStore
import com.raven.app.core.database.NativeSqliteConnection
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

private fun encodePbStringMap(entries: Map<String, String>): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    fun varint(value: Int) {
        var v = value
        while ((v and 0x7f.inv()) != 0) {
            out.write((v and 0x7f) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7f)
    }
    fun putBytes(target: java.io.ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        fun targetVarint(value: Int) {
            var v = value
            while ((v and 0x7f.inv()) != 0) {
                target.write((v and 0x7f) or 0x80)
                v = v ushr 7
            }
            target.write(v and 0x7f)
        }
        targetVarint((field shl 3) or 2)
        targetVarint(bytes.size)
        target.write(bytes)
    }
    entries.forEach { (key, value) ->
        val valueMsg = java.io.ByteArrayOutputStream()
        putBytes(valueMsg, 5, value.encodeToByteArray())
        val entryMsg = java.io.ByteArrayOutputStream()
        putBytes(entryMsg, 1, key.encodeToByteArray())
        putBytes(entryMsg, 2, valueMsg.toByteArray())
        val encoded = entryMsg.toByteArray()
        varint((1 shl 3) or 2)
        varint(encoded.size)
        out.write(encoded)
    }
    return out.toByteArray()
}

/** P4 step 5: DataStore fallback → Rust `preference_values` switch (read/write routing). */
class SwitchablePreferencesDataStoreTest {
    @Test
    fun starts_on_the_fallback_and_switches_to_the_sqlite_store() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            val fallback = InMemoryPreferencesDataStore(
                preferencesOf(stringPreferencesKey("theme_mode") to "FALLBACK"),
            )
            val router = SwitchablePreferencesDataStore(fallback)
            assertEquals("FALLBACK", router.data.first()[stringPreferencesKey("theme_mode")])

            router.updateData { prefs ->
                val next = prefs.toMutablePreferences()
                next[stringPreferencesKey("theme_mode")] = "DARK"
                next.toPreferences()
            }
            assertEquals("DARK", fallback.data.first()[stringPreferencesKey("theme_mode")])

            val file = Files.createTempFile("raven_settings", ".pb").toFile()
            try {
                file.writeBytes("snapshot".toByteArray())
                assertEquals(
                    PreferenceImportOutcome.Imported(1),
                    SettingsPreferenceImport(clock = { 7L }).importIfNeeded(connection, router, file),
                )
                router.activate(SqlitePreferenceDataStore(connection, clock = { 8L }))
                assertEquals("DARK", router.data.first()[stringPreferencesKey("theme_mode")])

                router.updateData { prefs ->
                    val next = prefs.toMutablePreferences()
                    next[stringPreferencesKey("theme_mode")] = "LIGHT"
                    next.toPreferences()
                }
                assertEquals("LIGHT", connection.readPreferences("global", "theme_mode").single().value)
                // The fallback DataStore is no longer written after the switch.
                assertEquals("DARK", fallback.data.first()[stringPreferencesKey("theme_mode")])
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun gated_router_blocks_reads_and_writes_until_selection_then_uses_the_sqlite_store() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            val legacy = InMemoryPreferencesDataStore(
                preferencesOf(stringPreferencesKey("theme_mode") to "DARK"),
            )
            val router = SwitchablePreferencesDataStore(legacy, startGated = true)

            val read = async(Dispatchers.Default) { router.data.first()[stringPreferencesKey("theme_mode")] }
            val write = async(Dispatchers.Default) {
                router.updateData { prefs ->
                    val next = prefs.toMutablePreferences()
                    next[stringPreferencesKey("theme_mode")] = "LIGHT"
                    next.toPreferences()
                }
            }
            delay(100)
            assertFalse(read.isCompleted)
            assertFalse(write.isCompleted)
            // Nothing reached the legacy store while the gate is closed.
            assertEquals("DARK", legacy.data.first()[stringPreferencesKey("theme_mode")])

            val file = Files.createTempFile("raven_settings", ".pb").toFile()
            try {
                file.writeBytes(encodePbStringMap(mapOf("theme_mode" to "DARK")))
                assertEquals(
                    PreferenceImportOutcome.Imported(1),
                    activateSqlitePreferenceStore(
                        router = router,
                        databaseFile = File("unused.db"),
                        preferencesFile = file,
                        clock = { 7L },
                        connect = { connection },
                    ),
                )
                // The pending write now applies to the SQLite store; nothing is lost.
                write.await()
                val first = read.await()
                assertTrue(first == "DARK" || first == "LIGHT")
                assertEquals("LIGHT", connection.readPreferences("global", "theme_mode").single().value)
                assertEquals("LIGHT", router.data.first()[stringPreferencesKey("theme_mode")])
                assertEquals("DARK", legacy.data.first()[stringPreferencesKey("theme_mode")])

                // Strict laziness: a gated router activated directly (the already-imported or
                // fresh-install startup path) never instantiates its legacy DataStore — not at
                // construction, activation, or across reads and writes.
                var legacyCreated = 0
                val untouchedLegacy = InMemoryPreferencesDataStore(
                    preferencesOf(stringPreferencesKey("theme_mode") to "DARK"),
                )
                val lazyRouter = SwitchablePreferencesDataStore(
                    legacyProvider = { legacyCreated++; untouchedLegacy },
                    startGated = true,
                )
                lazyRouter.activate(SqlitePreferenceDataStore(connection, clock = { 9L }))
                assertEquals("LIGHT", lazyRouter.data.first()[stringPreferencesKey("theme_mode")])
                lazyRouter.updateData { prefs ->
                    val next = prefs.toMutablePreferences()
                    next[stringPreferencesKey("theme_mode")] = "NIGHT"
                    next.toPreferences()
                }
                assertEquals("NIGHT", lazyRouter.data.first()[stringPreferencesKey("theme_mode")])
                assertEquals(
                    "NIGHT",
                    connection.readPreferences("global", "theme_mode").single().value,
                )
                assertEquals(0, legacyCreated)
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun activation_imports_switches_and_reruns_as_up_to_date() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_prefs_activation").toFile()
        val file = File(dir, "raven_settings.preferences_pb").apply {
            writeBytes(encodePbStringMap(mapOf("theme_mode" to "DARK", "site_language_nhentai" to "zh")))
        }
        try {
            NativeSqliteConnection.openInMemory().use { connection ->
                val fallback = InMemoryPreferencesDataStore(
                    preferencesOf(
                        stringPreferencesKey("theme_mode") to "DARK",
                        stringPreferencesKey("site_language_nhentai") to "zh",
                    ),
                )
                val router = SwitchablePreferencesDataStore(fallback)
                val outcome = runBlocking {
                    activateSqlitePreferenceStore(
                        router = router,
                        databaseFile = File(dir, "raven_preferences.db"),
                        preferencesFile = file,
                        clock = { 7L },
                        connect = { connection },
                    )
                }
                assertEquals(PreferenceImportOutcome.Imported(2), outcome)
                assertEquals("zh", runBlocking { router.data.first()[stringPreferencesKey("site_language_nhentai")] })
                runBlocking {
                    router.updateData { prefs ->
                        val next = prefs.toMutablePreferences()
                        next[stringPreferencesKey("theme_mode")] = "LIGHT"
                        next.toPreferences()
                    }
                }
                assertEquals("LIGHT", connection.readPreferences("global", "theme_mode").single().value)
                assertEquals("DARK", runBlocking { fallback.data.first()[stringPreferencesKey("theme_mode")] })

                // A second process-like start with the same DataStore file switches without writing.
                val nextFallback = InMemoryPreferencesDataStore(
                    preferencesOf(
                        stringPreferencesKey("theme_mode") to "DARK",
                        stringPreferencesKey("site_language_nhentai") to "zh",
                    ),
                )
                val nextRouter = SwitchablePreferencesDataStore(nextFallback)
                val again = runBlocking {
                    activateSqlitePreferenceStore(
                        router = nextRouter,
                        databaseFile = File(dir, "raven_preferences.db"),
                        preferencesFile = file,
                        clock = { 8L },
                        connect = { connection },
                    )
                }
                assertEquals(PreferenceImportOutcome.UpToDate, again)
                assertEquals("LIGHT", runBlocking { nextRouter.data.first()[stringPreferencesKey("theme_mode")] })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun activate_creates_missing_parent_directory_and_unblocks_gated_router() = runBlocking {
        assumeTrue(RustParsers.load())
        val root = Files.createTempDirectory("raven_fresh_install").toFile()
        val missingDir = File(root, "databases")
        val dbFile = File(missingDir, "raven_preferences.db")
        val missingPrefs = File(root, "datastore/raven_settings.preferences_pb")
        assertFalse(missingDir.exists())
        try {
            val router = SwitchablePreferencesDataStore(
                legacyProvider = { error("Legacy store must never be created on fresh install") },
                startGated = true,
            )
            val outcome = activateSqlitePreferenceStore(
                router = router,
                databaseFile = dbFile,
                preferencesFile = missingPrefs,
                clock = { 42L },
            )
            assertEquals(PreferenceImportOutcome.UpToDate, outcome)
            assertTrue(missingDir.isDirectory)
            assertEquals(null, router.data.first()[stringPreferencesKey("theme_mode")])
            router.updateData { prefs ->
                prefs.toMutablePreferences().apply {
                    this[stringPreferencesKey("theme_mode")] = "DARK"
                }.toPreferences()
            }
            assertEquals("DARK", router.data.first()[stringPreferencesKey("theme_mode")])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun emergency_in_memory_unblocks_after_failure_without_invoking_retired_legacy_provider() = runBlocking {
        val key = stringPreferencesKey("theme_mode")
        val router = SwitchablePreferencesDataStore(
            legacyProvider = { error("Legacy store must never be instantiated on emergency degradation") },
            startGated = true,
        )
        val root = Files.createTempDirectory("raven_prefs_fail").toFile()
        try {
            val failed = runCatching {
                activateSqlitePreferenceStore(
                    router = router,
                    databaseFile = File(root, "unused.db"),
                    preferencesFile = File(root, "missing.preferences_pb"),
                    connect = { throw IllegalStateException("sqlite unavailable") },
                )
            }
            assertTrue(failed.isFailure)

            router.activateEmergencyInMemory()
            assertEquals(null, router.data.first()[key])
            router.updateData { prefs ->
                prefs.toMutablePreferences().apply { this[key] = "DARK" }.toPreferences()
            }
            assertEquals("DARK", router.data.first()[key])

            // Repeated emergency or late activate calls do not overwrite the active emergency store.
            router.activateEmergencyInMemory()
            assertEquals("DARK", router.data.first()[key])
            val lateStore = InMemoryPreferencesDataStore(preferencesOf(key to "LATE"))
            router.activate(lateStore)
            assertEquals("DARK", router.data.first()[key])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun gated_router_times_out_to_emergency_in_memory_store_without_hanging() = runBlocking {
        val key = stringPreferencesKey("theme_mode")
        val router = SwitchablePreferencesDataStore(
            legacyProvider = { error("Legacy store must never be instantiated on gate timeout") },
            startGated = true,
            gateTimeoutMs = 50L,
        )
        assertEquals(null, router.data.first()[key])
        router.updateData { prefs ->
            prefs.toMutablePreferences().apply { this[key] = "LIGHT" }.toPreferences()
        }
        assertEquals("LIGHT", router.data.first()[key])

        // Once the gate timed out, a late activate call does not clobber the active store.
        val lateStore = InMemoryPreferencesDataStore(preferencesOf(key to "LATE"))
        router.activate(lateStore)
        assertEquals("LIGHT", router.data.first()[key])
    }

    @Test
    fun activate_emergency_in_memory_does_not_overwrite_already_activated_store() = runBlocking {
        val key = stringPreferencesKey("theme_mode")
        val router = SwitchablePreferencesDataStore(
            legacyProvider = { error("Legacy store must never be instantiated") },
            startGated = true,
        )
        val active = InMemoryPreferencesDataStore(preferencesOf(key to "DARK"))
        router.activate(active)
        router.activateEmergencyInMemory()
        assertEquals("DARK", router.data.first()[key])
    }
}
