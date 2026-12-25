package com.raven.app.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                seedCutoverDatabase(connection)
                seedCutoverDatabase(connection)
                assertEquals(
                    listOf(listOf(Shelf.WATCH_LATER_ID)),
                    connection.query("SELECT id FROM shelves WHERE is_system = 1"),
                )
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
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
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                assertEquals("created", connection.bootstrapSchema())
                seedCutoverDatabase(connection)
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
