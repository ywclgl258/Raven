package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.common.RustParsers
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeSchemaMigrationTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun committedVersionsSurviveReopenAndInterruptedFtsReplacementRollsBackOnDisk() {
        val url = "jdbc:sqlite:${files.newFile("library.db").absolutePath}"
        database(1, url) { db ->
            db.createStatement().use { statement ->
                statement.execute("PRAGMA user_version = 1")
                statement.execute("INSERT INTO watch_progress VALUES ('a','track','','Legacy Track','',420,900,1,0,'track:2')")
                statement.execute("INSERT INTO reading_progress VALUES ('a','series:1','','Legacy Book','','SERIAL_COMIC',5,30,0,2,0)")
                statement.execute("INSERT INTO favorites VALUES ('b','COMIC','series:1','Legacy Favorite','','',3,'{}')")
                statement.execute("INSERT INTO saved_searches VALUES ('one','One','q','ALL','a',NULL,'DEFAULT','ALL','{}',1,1)")
                statement.execute("INSERT INTO saved_searches VALUES ('two','Two','q','ALL','a,b',NULL,'DEFAULT','ALL','{}',1,1)")
            }
        }
        for (migration in RavenDatabase.ALL_MIGRATIONS) {
            if (migration.startVersion == 10) {
                DriverManager.getConnection(url).use { db ->
                    db.autoCommit = false
                    val interrupt = IllegalStateException("Interrupted while replacing FTS")
                    val error = assertThrows(IllegalStateException::class.java) {
                        db.createStatement().use { statement ->
                            migration.execute { sql ->
                                statement.execute(sql)
                                if (sql == "DROP TABLE IF EXISTS `library_search_fts`") throw interrupt
                            }
                        }
                    }
                    assertSame(interrupt, error)
                    db.rollback()
                }
            }
            DriverManager.getConnection(url).use { db ->
                assertEquals(migration.startVersion.toString(), db.scalar("PRAGMA user_version"))
                if (migration.startVersion == 10) {
                    assertEquals("3", db.scalar("SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:legacy*'"))
                    assertEquals("42", db.scalar("SELECT COUNT(*) FROM sqlite_master WHERE type='trigger'"))
                    assertEquals("0", db.scalar("SELECT COUNT(*) FROM pragma_table_info('tag_subscriptions') WHERE name='last_checked_at'"))
                }
                db.createStatement().use { statement ->
                    statement.execute("PRAGMA foreign_keys = ON")
                    db.autoCommit = false
                    migration.execute { statement.execute(it) }
                    statement.execute("PRAGMA user_version = ${migration.endVersion}")
                    db.commit()
                }
            }
        }
        DriverManager.getConnection(url).use { db ->
            assertEquals(RavenDatabase.SCHEMA_VERSION.toString(), db.scalar("PRAGMA user_version"))
            assertEquals("ok", db.scalar("PRAGMA integrity_check"))
            assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
            assertEquals("series", db.scalar("SELECT series_id FROM reading_progress WHERE site_id='a'"))
            assertEquals("5", db.scalar("SELECT current_page FROM reading_progress WHERE media_id='series:1'"))
            assertEquals("420", db.scalar("SELECT position_ms FROM watch_progress WHERE site_id='a'"))
            assertEquals("a", db.scalar("SELECT baseline_site_ids FROM saved_searches WHERE id='one'"))
            assertEquals("[]", db.scalar("SELECT baseline_site_ids FROM saved_searches WHERE id='two'"))
            assertEquals("AUDIO", db.scalar("SELECT kind FROM library_search_fts WHERE source='watch_progress'"))
            assertEquals("b", db.scalar("SELECT site_id FROM library_search_fts WHERE source='favorites'"))
            db.createStatement().use { it.execute("UPDATE favorites SET title='Renamed' WHERE site_id='b'") }
            assertEquals("1", db.scalar("SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:renamed*'"))
            assertEquals("2", db.scalar("SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:legacy*'"))
        }
    }

    private fun Connection.scalar(sql: String) = rows(sql).single().single()

    @Test
    fun upgradesFromVersionOneMatchEveryExportedRoomSchemaAndTheFallbackStatementOrder() {
        val versions = RavenDatabase.ALL_MIGRATIONS
        assertEquals((1 until RavenDatabase.SCHEMA_VERSION).toList(), versions.map { it.startVersion })
        database(1) { db ->
            db.autoCommit = false
            for (step in versions) {
                val migration = step as NativeSchemaMigration
                assertEquals(migration.startVersion + 1, migration.endVersion)
                val expected = mutableListOf<String>()
                migration.fallback.execute { expected.add(it) }
                val native = nativeSchemaStatements(migration.startVersion, migration.endVersion)
                if (RustParsers.available) assertEquals(expected, checkNotNull(native))
                else assertEquals(null, native)
                val executed = mutableListOf<String>()
                db.createStatement().use { statement ->
                    migration.execute { sql ->
                        executed.add(sql)
                        statement.execute(sql)
                    }
                }
                assertEquals(expected, executed)
                database(migration.endVersion) { exported ->
                    assertEquals("Version ${migration.endVersion}", exported.structure(), db.structure())
                }
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
                db.commit()
            }
            if (RustParsers.available) {
                val seed = checkNotNull(nativeSchemaStatements(0, RavenDatabase.SCHEMA_VERSION)).single()
                db.prepareStatement(seed).use { insert ->
                    for (stamp in 1..2) {
                        insert.setString(1, "later")
                        insert.setString(2, "Later")
                        insert.setInt(3, stamp)
                        insert.setInt(4, stamp)
                        insert.executeUpdate()
                    }
                }
                assertEquals(listOf("1", "1"), db.rows("SELECT COUNT(*), MIN(created_at) FROM shelves").single())
                assertEquals("1", db.rows("SELECT COUNT(*) FROM library_search_fts").single().single())
            }
        }
    }

    @Test
    fun nativeFailureInTheMiddleOfAnUpgradeDoesNotReplayTheMigration() {
        assumeTrue(RustParsers.available)
        val migration = RavenDatabase.ALL_MIGRATIONS.first()
        checkNotNull(nativeSchemaStatements(migration.startVersion, migration.endVersion))
        val failure = IllegalStateException("Migration interrupted")
        var calls = 0
        val error = assertThrows(IllegalStateException::class.java) {
            migration.execute {
                calls++
                if (calls == 2) throw failure
            }
        }
        assertSame(failure, error)
        assertEquals(2, calls)
    }

    private fun Migration.execute(consume: (String) -> Unit) {
        val type = SupportSQLiteDatabase::class.java
        val connection = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            check(method.name == "execSQL" && args.size == 1)
            consume(args[0] as String)
            null
        } as SupportSQLiteDatabase
        migrate(connection)
    }

    private fun database(version: Int, url: String = "jdbc:sqlite::memory:", test: (Connection) -> Unit) {
        val path = "/com.raven.app.core.database.RavenDatabase/$version.json"
        val json = checkNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readText() }
        val schema = Json.parseToJsonElement(json).jsonObject.getValue("database").jsonObject
        DriverManager.getConnection(url).use { db ->
            db.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys = ON")
                for (row in schema.getValue("entities").jsonArray) {
                    val entity = row.jsonObject
                    val name = entity.getValue("tableName").jsonPrimitive.content
                    val parts = listOf(row) + entity["indices"]?.jsonArray.orEmpty()
                    for (part in parts) {
                        val sql = part.jsonObject.getValue("createSql").jsonPrimitive.content
                        statement.execute(sql.replace("\${TABLE_NAME}", name))
                    }
                }
            }
            test(db)
        }
    }

    private fun Connection.structure(): Map<String, Set<List<String?>>> {
        val tables = rows(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'library_search_fts_%'",
        )
        return tables.associate { table ->
            val name = checkNotNull(table.single())
            val columns = rows("SELECT name,type,[notnull],dflt_value,pk FROM pragma_table_info('$name')")
            val keys = rows("SELECT [table],[from],[to],on_update,on_delete FROM pragma_foreign_key_list('$name')")
            val indices = rows(
                "SELECT l.name,l.[unique],x.seqno,x.name,x.[desc] FROM pragma_index_list('$name') l, " +
                    "pragma_index_xinfo(l.name) x WHERE l.origin='c' AND x.[key]=1",
            )
            name to (columns + keys + indices)
        }
    }

    private fun Connection.rows(sql: String): Set<List<String?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            val columns = 1..rows.metaData.columnCount
            buildSet {
                while (rows.next()) add(columns.map(rows::getString))
            }
        }
    }
}
