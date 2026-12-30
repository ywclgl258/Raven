package com.raven.app.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SqlitePreferenceDataStore
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P4 cutover bootstrap on device: a fresh Room v20 schema is created without the Room seed
 * callback, then the default shelf and FTS triggers are installed through the Rust-owned
 * connection. Repeating the bootstrap must not duplicate rows or triggers.
 */
@RunWith(AndroidJUnit4::class)
class CutoverBootstrapAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun failedJournalWriteKeepsBothTheJournalAndTheLiveLibrary() = withLibrary { file ->
        val journal = DatabaseCutover(file).journalFile
        journal.writeText("SWITCHING")
        val blocked = File(journal.path + ".tmp")
        check(blocked.mkdir())
        assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
        assertTrue(file.isFile)
        assertEquals("SWITCHING", journal.readText())
        check(blocked.delete())
        openLibraryDatabase(file).use { it.assertRecords() }
        assertEquals("SWITCHED", journal.readText())
    }

    @Test
    fun damagedSwitchedLibraryKeepsSnapshotAndRefusesUnsealedRestore() = withLibrary { file ->
        val journal = DatabaseCutover(file).journalFile
        val snapshot = File(file.path + ".cutover-snapshot")
        NativeSqliteConnection.openForCutover(file.absolutePath).use { it.snapshotTo(snapshot.absolutePath) }
        val saved = snapshot.readBytes()
        journal.writeText("SWITCHED")
        file.writeText("damaged")
        assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
        assertEquals("SWITCHED", journal.readText())
        assertEquals("damaged", file.readText())
        assertArrayEquals(saved, snapshot.readBytes())
        check(file.delete())
        journal.writeText("VERIFIED")
        for (suffix in listOf("-wal", "-journal")) {
            val log = File(snapshot.path + suffix).apply { writeText("unsealed") }
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertFalse(file.exists())
            assertEquals("VERIFIED", journal.readText())
            assertEquals("unsealed", log.readText())
            assertArrayEquals(saved, snapshot.readBytes())
            check(log.delete())
        }
        repeat(2) { openLibraryDatabase(file).use { it.assertRecords() } }
    }

    @Test
    fun importedPreferencesAndRestoredFavoritesSurviveStaleSnapshotAndTwoReopens() = withLibrary { file ->
        val snapshot = File(file.path + ".cutover-snapshot")
        val journal = DatabaseCutover(file).journalFile
        val pref = NativePreferenceImport("global", "theme_mode", "string", "DARK", 5L)
        val favorite = FavoriteItem(SiteId.of("local"), "restored", FavoriteKind.COMIC, "Recovered", "", addedAt = 6)
        openLibraryDatabase(file).use { db ->
            db.snapshotTo(snapshot.absolutePath)
            assertEquals(1, db.importPreferences(listOf(pref)))
            val repository = BackupDataRepository(
                BackupDaos(),
                SettingsDataStore(SqlitePreferenceDataStore(db)),
                RustConnectionTransactionRunner(db),
            )
            runBlocking {
                repository.applyBackup(RavenBackupPayload(exportedAt = 7, favorites = listOf(favorite)))
                assertFalse(repository.recoverPendingSettings())
            }
        }
        journal.writeText("VERIFIED")
        repeat(2) {
            openLibraryDatabase(file).use { db ->
                db.assertRecords()
                assertEquals("SWITCHED", journal.readText())
                assertFalse(snapshot.exists())
                assertEquals("DARK", db.readPreferences("global", "theme_mode").single().value)
                assertEquals(listOf(listOf("Recovered")), db.query("SELECT title FROM favorites WHERE target_id='restored'"))
                assertEquals(
                    listOf(listOf(1L)),
                    db.query("SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:recovered*'"),
                )
            }
        }
    }

    @Test
    fun missingLibraryRecoversVerifiedSnapshotBeforeBootstrapAndKeepsLaterWrites() {
        for (phase in listOf("VERIFIED", "SWITCHING")) {
            withLibrary { file ->
                val cutover = DatabaseCutover(file)
                val snapshot = File("${file.path}.cutover-snapshot")
                NativeSqliteConnection.openForCutover(file.absolutePath).use { db ->
                    assertEquals(0, db.walCheckpointTruncate().first)
                    db.snapshotTo(snapshot.absolutePath)
                }
                cutover.journalFile.writeText(phase)
                check(file.delete())
                openLibraryDatabase(file).use { db ->
                    db.assertRecords()
                    assertFalse(snapshot.exists())
                    assertEquals("SWITCHED", cutover.journalFile.readText())
                    db.snapshotTo(snapshot.absolutePath)
                    db.execute("INSERT INTO favorites VALUES ('site','COMIC','new','Later','','',2,'{}')")
                }
                // Even a valid old snapshot left beside a SWITCHED journal is now stale.
                openLibraryDatabase(file).use { db ->
                    db.assertRecords()
                    assertEquals(listOf(listOf("Later")), db.query("SELECT title FROM favorites WHERE target_id='new'"))
                }
            }
        }
    }

    @Test
    fun schemaMismatchKeepsOriginalAndCheckpointedChangesSurviveAStaleSnapshot() = withLibrary { file ->
        val journal = DatabaseCutover(file).journalFile
        val snapshot = File("${file.path}.cutover-snapshot")
        NativeSqliteConnection.openForCutover(file.absolutePath).use { db ->
            db.snapshotTo(snapshot.absolutePath)
            db.execute("UPDATE watch_progress SET position_ms = 1800 WHERE media_id = 'movie'")
            assertEquals(0, db.walCheckpointTruncate().first)
        }
        val original = file.readBytes()
        val compatible = snapshot.readBytes()
        for ((phase, sql) in listOf(
            "VERIFIED" to "PRAGMA user_version = 21",
            "SWITCHING" to "UPDATE room_master_table SET identity_hash='bad' WHERE id = 42",
        )) {
            journal.writeText(phase)
            snapshot.writeBytes(compatible)
            NativeSqliteConnection.openForCutover(snapshot.absolutePath).use { it.execute(sql) }
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertEquals(phase, journal.readText())
            assertArrayEquals(original, file.readBytes())
            assertTrue(snapshot.isFile)
        }
        snapshot.writeBytes(compatible)
        assertEquals(0L, File("${file.path}-wal").length())
        repeat(2) {
            openLibraryDatabase(file).use { db ->
                db.assertRecords(positionMs = 1800L)
                assertEquals("SWITCHED", journal.readText())
                assertFalse(snapshot.exists())
            }
        }
    }

    @Test
    fun invalidRecoveryNeverReplacesTheLiveLibraryOrCreatesAnEmptyOne() = withLibrary { file ->
        val journal = DatabaseCutover(file).journalFile
        val snapshot = File("${file.path}.cutover-snapshot")
        journal.writeText("VERIFIED")
        snapshot.writeText("damaged")
        assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
        NativeSqliteConnection.openForCutover(file.absolutePath).use { it.assertRecords() }
        check(file.delete())
        for (phase in listOf("SWITCHING", "SWITCHED", "SEALED", "PREPARED", "invalid")) {
            journal.writeText(phase)
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertFalse(file.exists())
            assertEquals(phase, journal.readText())
            assertEquals("damaged", snapshot.readText())
        }
        check(snapshot.delete())
        journal.writeText("VERIFIED")
        assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
        assertFalse(file.exists())
        check(file.createNewFile())
        for (phase in listOf("PREPARED", "SEALED")) {
            journal.writeText(phase)
            assertThrows(IllegalStateException::class.java) { openLibraryDatabase(file).close() }
            assertTrue(file.isFile)
            assertEquals(0L, file.length())
            assertEquals(phase, journal.readText())
        }
    }

    private fun withLibrary(test: (File) -> Unit) {
        RustParsers.loadOrThrow()
        val directory = File(instrumentation.targetContext.cacheDir, "cutover-${System.nanoTime()}")
        check(directory.mkdir())
        try {
            val file = File(directory, "raven.db")
            openLibraryDatabase(file).use { db ->
                assertEquals(listOf(listOf(Shelf.WATCH_LATER_ID)), db.query("SELECT id FROM shelves"))
                db.execute("INSERT INTO favorites VALUES ('site','COMIC','book','Seedbook','','',1,'{}')")
                db.execute("INSERT INTO watch_progress VALUES ('site','movie','','Movie','',1200,2400,1,0,NULL)")
                db.execute("INSERT INTO reading_progress VALUES ('site','book','','Book','','COMIC',3,20,12,1,0,NULL,NULL,NULL)")
                db.execute(
                    "INSERT INTO shelves (id,name,note,is_pinned,is_system,created_at,modified_at) " +
                        "VALUES ('mine','Playlist','',0,0,1,1)",
                )
                db.execute(
                    "INSERT INTO shelf_items (shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed) " +
                        "VALUES ('mine','site','movie','','VIDEO','Movie','',0,1,0)",
                )
                db.execute(
                    "INSERT INTO download_items (id,site_id,media_id,url,title,cover_url,kind,status,group_name," +
                        "progress_fraction,completed_units,total_units,downloaded_bytes,selected_pages,priority," +
                        "storage_location,created_at,updated_at) VALUES " +
                        "('task','site','movie','','Movie','','VIDEO','PAUSED','',0.5,1,2,4096,'[]',0,'PRIVATE',1,1)",
                )
            }
            test(file)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun NativeSqliteConnection.assertRecords(positionMs: Long = 1200L) {
        assertEquals("ok", integrityCheck())
        assertTrue(query("PRAGMA foreign_key_check").isEmpty())
        assertEquals(listOf(listOf("Seedbook")), query("SELECT title FROM favorites WHERE target_id='book'"))
        assertEquals(listOf(listOf("movie", positionMs)), query("SELECT media_id,position_ms FROM watch_progress"))
        assertEquals(listOf(listOf("book", 3L, 12L)), query("SELECT media_id,current_page,scroll_offset_px FROM reading_progress"))
        assertEquals(
            listOf(listOf("mine", "Playlist", "movie")),
            query("SELECT shelf_id,name,media_id FROM shelf_items JOIN shelves ON shelves.id=shelf_id"),
        )
        assertEquals(
            listOf(listOf("task", "movie", "PAUSED", 4096L)),
            query("SELECT id,media_id,status,downloaded_bytes FROM download_items"),
        )
        assertEquals(
            listOf(listOf(1L)),
            query("SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:seedbook*'"),
        )
    }

    @Test
    fun freshSchema_rustBootstrap_installsShelfAndFtsTriggersIdempotently() {
        assertTrue("requires -Praven.rustPlugins=true -Praven.rustSqlite=true", RustParsers.load())
        val context = instrumentation.targetContext
        val name = "p4-cutover-bootstrap-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        assertFalse(file.exists())
        val room = buildTestRavenDatabase(context, name, seedWithRoomCallback = false)
        try {
            // Fresh install: Room only creates the schema (no Room callback write).
            room.openHelper.writableDatabase
            room.close()
            openLibraryDatabase(file).use { connection ->
                assertEquals(
                    listOf(listOf(Shelf.WATCH_LATER_ID)),
                    connection.query("SELECT id FROM shelves WHERE is_system = 1"),
                )
            }
            openLibraryDatabase(file).use { connection ->
                assertEquals(
                    "42",
                    connection.query(
                        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' " +
                            "AND name LIKE 'library_search_sync_%'",
                    ).single().single().toString(),
                )
                assertEquals("ok", connection.integrityCheck())
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun freshSchema_rustOnlyBootstrap_isValidForBothRustAndRoomRollback() {
        assertTrue("requires -Praven.rustPlugins=true -Praven.rustSqlite=true", RustParsers.load())
        val context = instrumentation.targetContext
        val name = "p4-cutover-bootstrap-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        assertFalse(file.exists())
        try {
            // Rust-only: Room is never opened for the schema bootstrap itself.
            openLibraryDatabase(file).use { connection ->
                assertEquals("up_to_date", connection.bootstrapSchema())
                assertEquals(
                    "42",
                    connection.query(
                        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' " +
                            "AND name LIKE 'library_search_sync_%'",
                    ).single().single().toString(),
                )
                assertEquals(
                    listOf(listOf(Shelf.WATCH_LATER_ID)),
                    connection.query("SELECT id FROM shelves"),
                )
                assertEquals("ok", connection.integrityCheck())
                assertEquals(
                    "20",
                    connection.query("PRAGMA user_version").single().single().toString(),
                )
            }
            // Rollback compatibility: Room opens the same file and reads the Rust-seeded shelf.
            val room = buildTestRavenDatabase(context, name, seedWithRoomCallback = false)
            try {
                val shelves = room.openHelper.readableDatabase
                    .query("SELECT id FROM shelves")
                    .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
                assertTrue(Shelf.WATCH_LATER_ID in shelves)
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
