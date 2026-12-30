package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** P4 step 3: drives the JNI SQLite connection layer (host library built with `sqlite`). */
class NativeSqliteConnectionTest {
    @Test
    fun failed_journal_write_preserves_the_previous_phase_and_all_live_records() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-journal").toFile()
        try {
            val file = File(dir, "raven.db")
            val journal = DatabaseCutover(file).journalFile
            openLibraryDatabase(file).use { it.writePreference("settings", "key", "string", "value", 1) }
            journal.writeText("SWITCHING")
            val blocked = File(journal.path + ".tmp")
            check(blocked.mkdir())
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertEquals("SWITCHING", journal.readText())
            check(blocked.delete())
            repeat(2) {
                openLibraryDatabase(file).use {
                    assertEquals(listOf(listOf("value")), it.query("SELECT value FROM preference_values"))
                }
                assertEquals("SWITCHED", journal.readText())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun switched_corruption_keeps_the_last_snapshot_and_never_rolls_back_silently() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-damaged").toFile()
        try {
            val file = File(dir, "raven.db")
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            val journal = DatabaseCutover(file).journalFile
            openLibraryDatabase(file).use { it.snapshotTo(snapshot.absolutePath) }
            val saved = snapshot.readBytes()
            journal.writeText("SWITCHED")
            file.writeText("damaged")
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertEquals("damaged", file.readText())
            assertEquals("SWITCHED", journal.readText())
            assertTrue("last snapshot lost", snapshot.isFile)
            assertArrayEquals(saved, snapshot.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unsealed_snapshot_logs_are_preserved_before_any_sqlite_open() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-unsealed").toFile()
        try {
            val file = File(dir, "raven.db")
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            val journal = DatabaseCutover(file).journalFile
            openLibraryDatabase(file).use { it.snapshotTo(snapshot.absolutePath) }
            val saved = snapshot.readBytes()
            check(file.delete())
            for (phase in listOf("VERIFIED", "SWITCHING")) {
                journal.writeText(phase)
                for (suffix in listOf("-wal", "-journal")) {
                    val log = File(snapshot.path + suffix).apply { writeText("unsealed") }
                    assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
                    assertFalse(file.exists())
                    assertEquals(phase, journal.readText())
                    assertArrayEquals(saved, snapshot.readBytes())
                    assertEquals("unsealed", log.readText())
                    check(log.delete())
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun startup_recovers_only_a_verified_snapshot_and_never_replays_it_after_switch() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-startup").toFile()
        try {
            val file = File(dir, "raven.db")
            val journal = DatabaseCutover(file).journalFile
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            openLibraryDatabase(file).use { db ->
                db.execute("INSERT INTO favorites VALUES ('local','COMIC','before','Original','','',1,'{}')")
                db.snapshotTo(snapshot.absolutePath)
            }
            check(file.delete())
            for (phase in listOf(null, "PREPARED", "SEALED", "SWITCHED", "invalid")) {
                if (phase != null) journal.writeText(phase)
                assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
                assertTrue(snapshot.isFile)
                assertFalse(file.exists())
            }
            journal.writeText("SWITCHING")
            openLibraryDatabase(file).use { db ->
                assertEquals(listOf(listOf("before", "Original")), db.query("SELECT target_id,title FROM favorites"))
                assertEquals("SWITCHED", journal.readText())
                db.snapshotTo(snapshot.absolutePath)
                db.execute("INSERT INTO favorites VALUES ('local','COMIC','after','Later','','',2,'{}')")
            }
            openLibraryDatabase(file).use { db ->
                assertEquals(listOf(listOf("before"), listOf("after")), db.query("SELECT target_id FROM favorites ORDER BY added_at"))
                assertEquals("ok", db.integrityCheck())
                assertTrue(db.query("PRAGMA foreign_key_check").isEmpty())
            }
            check(file.delete())
            journal.writeText("VERIFIED")
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incompatible_snapshot_cannot_replace_a_live_library_or_advance_its_journal() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-schema").toFile()
        try {
            val file = File(dir, "raven.db")
            val journal = DatabaseCutover(file).journalFile
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            openLibraryDatabase(file).use { db ->
                db.execute("INSERT INTO favorites VALUES ('local','COMIC','book','Original','','',1,'{}')")
                db.snapshotTo(snapshot.absolutePath)
                db.execute("UPDATE favorites SET title='Updated' WHERE target_id='book'")
                assertEquals(0, db.walCheckpointTruncate().first)
            }
            val original = file.readBytes()
            val compatible = snapshot.readBytes()
            val changes = listOf(
                "PRAGMA user_version = 21" to "user_version",
                "PRAGMA user_version = 0" to "user_version",
                "UPDATE room_master_table SET identity_hash='bad' WHERE id = 42" to "identity_hash",
                "DELETE FROM room_master_table WHERE id = 42" to "identity_hash",
            )
            for (phase in listOf("VERIFIED", "SWITCHING")) {
                journal.writeText(phase)
                for ((sql, field) in changes) {
                    snapshot.writeBytes(compatible)
                    NativeSqliteConnection.openForCutover(snapshot.absolutePath).use { it.execute(sql) }
                    val incompatible = snapshot.readBytes()
                    val failure = assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
                    assertTrue(failure.message.orEmpty().contains(field))
                    assertArrayEquals(original, file.readBytes())
                    assertArrayEquals(incompatible, snapshot.readBytes())
                    assertEquals(phase, journal.readText())
                }
            }

            // Even with a compatible snapshot and identical key counts, reopening must retain the update.
            snapshot.writeBytes(compatible)
            assertEquals(0L, File(dir, "raven.db-wal").length())
            repeat(2) {
                openLibraryDatabase(file).use { db ->
                    assertEquals(listOf(listOf("Updated")), db.query("SELECT title FROM favorites WHERE target_id='book'"))
                    assertEquals("SWITCHED", journal.readText())
                    assertFalse(snapshot.exists())
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun interrupted_cutover_preserves_commits_in_a_newer_wal_and_rejects_an_orphan_log() {
        RustParsers.loadOrThrow()
        val dir = Files.createTempDirectory("raven-cutover-wal").toFile()
        try {
            val file = File(dir, "raven.db")
            val journal = DatabaseCutover(file).journalFile
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            val wal = File(dir, "raven.db-wal")
            val (main, log) = openLibraryDatabase(file).use { db ->
                db.execute("INSERT INTO favorites VALUES ('local','COMIC','before','Original','','',1,'{}')")
                assertEquals(0, db.walCheckpointTruncate().first)
                db.snapshotTo(snapshot.absolutePath)
                val sealed = file.readBytes()
                db.execute("INSERT INTO favorites VALUES ('local','COMIC','wal','Committed','','',2,'{}')")
                // Capture a process-death image before closing the final handle checkpoints it.
                assertArrayEquals(sealed, file.readBytes())
                sealed to wal.readBytes()
            }
            assertTrue(log.isNotEmpty())
            journal.writeText("SWITCHING")
            check(file.delete())
            wal.writeBytes(log)
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertFalse(file.exists())
            assertArrayEquals(log, wal.readBytes())
            assertTrue(snapshot.isFile)
            assertEquals("SWITCHING", journal.readText())

            file.writeBytes(main)
            repeat(2) {
                openLibraryDatabase(file).use { db ->
                    assertEquals(
                        listOf(listOf("before", "Original"), listOf("wal", "Committed")),
                        db.query("SELECT target_id,title FROM favorites ORDER BY added_at"),
                    )
                    assertEquals("ok", db.integrityCheck())
                    assertEquals("SWITCHED", journal.readText())
                    assertFalse(snapshot.exists())
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stats_use_utc_cutoffs_between_local_calendar_days() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val policy = PrivateLibraryVisibility(emptySet(), emptySet(), emptyMap())
            val day = 86_400_000L
            val midnight = java.time.OffsetDateTime.parse("2026-03-08T08:00:00+08:00").toInstant().toEpochMilli()
            assertEquals(midnight, java.time.OffsetDateTime.parse("2026-03-07T16:00:00-08:00").toInstant().toEpochMilli())
            assertEquals(LibraryStatistics(), runner.observeLibraryStatistics(policy, null, 0).first())
            listOf(-30 * day, -29 * day, -6 * day, -1L, 0L).forEachIndexed { index, delta ->
                connection.execute(
                    "INSERT INTO watch_progress (site_id,media_id,url,title,cover_url,position_ms,duration_ms,updated_at,completed) " +
                        "VALUES ('local',?1,'','','',10,100,?2,0)",
                    listOf(index.toString(), midnight + delta),
                )
            }
            for ((window, expected) in listOf(1 to 1, 7 to 3, 30 to 4, 0 to 5)) {
                val start = if (window == 0) null else midnight - (window - 1L) * day
                val result = runner.observeLibraryStatistics(policy, start, midnight - day).first()
                assertEquals(expected, result.sites.single().watches)
                assertEquals(1, result.days[midnight])
                assertEquals(if (window == 1) null else 1, result.days[midnight - day])
            }
        }
    }

    @Test
    fun stats_read_the_live_database_and_hide_locked_sites() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val site = com.raven.app.core.model.SiteId.of("local")
            val policy = PrivateLibraryVisibility(setOf(site), emptySet(), emptyMap())
            connection.execute(
                "INSERT INTO watch_progress (site_id,media_id,url,title,cover_url,position_ms,duration_ms,updated_at,completed) " +
                    "VALUES ('local','v','','','',30001,50001,86400000,0)",
            )
            val hidden = runner.observeLibraryStatistics(policy, null, 0).first()
            assertTrue(!hidden.hasData && hidden.sites.isEmpty())
            val all = runner.observeLibraryStatistics(policy.copy(revealPrivate = true), null, 0).first()
            assertEquals(1, all.sites.single().watchesCompleted)
            assertEquals(mapOf(86400000L to 1), all.days)
            assertEquals(LibraryStatistics(), runner.observeLibraryStatistics(policy.copy(restoring = true), null, 0).first())
        }
    }

    @Test
    fun memory_connection_round_trips_values_and_reports_commits() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            assertEquals(
                0,
                connection.execute("CREATE TABLE kv (k TEXT PRIMARY KEY, v INTEGER, r REAL, b BLOB, n TEXT)"),
            )
            assertEquals(
                1,
                connection.execute(
                    "INSERT INTO kv (k, v, r, b, n) VALUES (?1, ?2, ?3, ?4, ?5)",
                    listOf("a", 42L, 1.5, byteArrayOf(1, 2, 3), null),
                ),
            )
            assertEquals(listOf("kv"), connection.takeCommittedChanges())
            val rows = connection.query("SELECT k, v, r, b, n FROM kv WHERE k = ?1", listOf("a"))
            assertEquals(1, rows.size)
            assertEquals("a", rows[0][0])
            assertEquals(42L, rows[0][1])
            assertEquals(1.5, rows[0][2])
            assertTrue((rows[0][3] as ByteArray).contentEquals(byteArrayOf(1, 2, 3)))
            assertEquals(null, rows[0][4])
        }
    }

    @Test
    fun transaction_rollback_hides_changes_and_constraint_errors_are_flagged() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.execute("CREATE TABLE kv (k TEXT PRIMARY KEY)")
            connection.execute("BEGIN IMMEDIATE")
            connection.execute("INSERT INTO kv (k) VALUES (?1)", listOf("rolled-back"))
            connection.execute("ROLLBACK")
            assertTrue(connection.query("SELECT k FROM kv").isEmpty())
            assertTrue(connection.takeCommittedChanges().isEmpty())

            assertEquals(1, connection.execute("INSERT INTO kv (k) VALUES (?1)", listOf("kept")))
            assertEquals(listOf("kv"), connection.takeCommittedChanges())
            val error = assertThrows(IllegalStateException::class.java) {
                connection.execute("INSERT INTO kv (k) VALUES (?1)", listOf("kept"))
            }
            assertTrue(error.message.orEmpty().contains("UNIQUE"))
        }
    }

    @Test
    fun snapshot_copy_matches_the_source_and_checks_pass() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven-native-sqlite").toFile()
        try {
            val source = File(dir, "source.db")
            val copy = File(dir, "copy.db")
            NativeSqliteConnection.open(source.absolutePath).use { connection ->
                connection.execute("CREATE TABLE items (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
                connection.execute("INSERT INTO items (id, name) VALUES (?1, ?2)", listOf(1, "海贼王"))
                connection.snapshotTo(copy.absolutePath)
                assertEquals("ok", connection.integrityCheck())
                assertEquals(Triple(0, 0, 0), connection.walCheckpointTruncate())
            }
            NativeSqliteConnection.open(copy.absolutePath).use { connection ->
                assertEquals("ok", connection.integrityCheck())
                assertEquals(
                    listOf(listOf<Any?>(1L, "海贼王")),
                    connection.query("SELECT id, name FROM items"),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun preference_import_is_atomic_and_round_trips() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.execute(
                "CREATE TABLE preference_values (scope TEXT NOT NULL, key TEXT NOT NULL, type TEXT NOT NULL, " +
                    "value TEXT NOT NULL, updated_at INTEGER NOT NULL CHECK (updated_at >= 0), PRIMARY KEY (scope, key))",
            )
            connection.writePreference("global", "theme_mode", "string", "DARK", updatedAt = 1)
            connection.writePreference("global", "auto_fullscreen", "boolean", "true", updatedAt = 2)
            assertEquals(
                listOf(
                    NativePreferenceValue("auto_fullscreen", "boolean", "true", 2),
                    NativePreferenceValue("theme_mode", "string", "DARK", 1),
                ),
                connection.readPreferences("global"),
            )
            assertEquals(
                listOf(NativePreferenceValue("theme_mode", "string", "DARK", 1)),
                connection.readPreferences("global", "theme_mode"),
            )

            // A failing row (CHECK updated_at >= 0) rolls the whole import back.
            val error = assertThrows(IllegalStateException::class.java) {
                connection.importPreferences(
                    listOf(
                        NativePreferenceImport("site-a", "site_language_nhentai", "string", "zh", 3),
                        NativePreferenceImport("site-a", "site_explore_filter_nhentai", "string", "x", -1),
                    ),
                )
            }
            assertTrue(error.message.orEmpty().contains("CHECK"))
            assertTrue(connection.readPreferences("site-a").isEmpty())

            // Valid import upserts; stringSet value keeps JSON array text and scope isolation.
            assertEquals(
                2,
                connection.importPreferences(
                    listOf(
                        NativePreferenceImport("site-a", "site_language_nhentai", "string", "zh", 3),
                        NativePreferenceImport("site-a", "pinned_site_ids", "stringset", "[\"iwara\",\"nhentai\"]", 4),
                    ),
                ),
            )
            assertEquals(
                listOf(
                    NativePreferenceValue("pinned_site_ids", "stringset", "[\"iwara\",\"nhentai\"]", 4),
                    NativePreferenceValue("site_language_nhentai", "string", "zh", 3),
                ),
                connection.readPreferences("site-a"),
            )
            connection.writePreference("site-a", "site_language_nhentai", "string", "en", updatedAt = 5)
            assertEquals("en", connection.readPreferences("site-a", "site_language_nhentai").single().value)
            assertTrue(connection.readPreferences("site-b").isEmpty())
        }
    }

    @Test
    fun preference_import_rejects_duplicates_and_ignored_rows() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.execute(
                "CREATE TABLE preference_values (scope TEXT NOT NULL, key TEXT NOT NULL, type TEXT NOT NULL, " +
                    "value TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (scope, key))",
            )
            connection.execute(
                "CREATE TRIGGER preference_skip BEFORE INSERT ON preference_values WHEN NEW.key = 'skip-me' " +
                    "BEGIN SELECT RAISE(IGNORE); END",
            )
            val duplicate = assertThrows(IllegalStateException::class.java) {
                connection.importPreferences(
                    listOf(
                        NativePreferenceImport("global", "dup", "string", "a", 1),
                        NativePreferenceImport("global", "dup", "string", "b", 2),
                    ),
                )
            }
            assertTrue(duplicate.message.orEmpty().contains("duplicate"))
            assertTrue(connection.readPreferences("global").isEmpty())

            // A trigger that ignores the second row must fail the whole import, not silently
            // drop the row and misreport the count (which gates the import-complete marker).
            val skipped = assertThrows(IllegalStateException::class.java) {
                connection.importPreferences(
                    listOf(
                        NativePreferenceImport("global", "kept-on-failure", "string", "v", 3),
                        NativePreferenceImport("global", "skip-me", "string", "v", 4),
                    ),
                )
            }
            assertTrue(skipped.message.orEmpty().contains("not written"))
            assertTrue(connection.readPreferences("global").isEmpty())
        }
    }

    @Test
    fun closed_connection_is_rejected() {
        assumeTrue(RustParsers.load())
        val connection = NativeSqliteConnection.openInMemory()
        connection.close()
        val error = assertThrows(IllegalStateException::class.java) { connection.query("SELECT 1") }
        assertTrue(error.message.orEmpty().contains("unknown connection"))
    }
}
