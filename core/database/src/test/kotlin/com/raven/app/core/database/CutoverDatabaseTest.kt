package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * P4 step 3 positive acceptance (`no_room_writer_after_cutover`): once the JVM/Room writer is
 * closed, the Rust connection layer is the sole writer on the database file — writes go through
 * [NativeSqliteConnection] with no JVM statement callbacks, and the row plus its FTS entry are
 * readable when the JVM side reopens the file.
 */
class CutoverDatabaseTest {
    @Test
    fun no_room_writer_after_cutover() {
        assumeTrue(RustParsers.available)
        val dir = Files.createTempDirectory("raven_cutover").toFile()
        val file = File(dir, "raven.db")
        try {
            // 1) Pre-cutover: the JVM writer creates the exported v20 schema, FTS triggers and a seed row.
            val jvm = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
            createSchema(jvm)
            jvm.createStatement().use { statement ->
                checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                    .forEach(statement::execute)
                statement.execute(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                        "VALUES ('nhentai', 'COMIC', 'seed', 'Seed Title', '', '', 1, '{}')",
                )
            }
            // 2) Cutover closes the JVM writer: a JVM write attempt after cutover must fail.
            jvm.close()
            assertTrue(
                runCatching {
                    jvm.createStatement().use {
                        it.executeUpdate(
                            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                                "VALUES ('nhentai', 'COMIC', 'jvm-after-cutover', 'JVM', '', '', 2, '{}')",
                        )
                    }
                }.isFailure,
            )

            // 3) Sole writer: Rust connection on the same file; no JVM statement takes part.
            NativeSqliteConnection.open(file.absolutePath).use { connection ->
                assertEquals(
                    1,
                    connection.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES (?1, ?2, ?3, ?4, '', '', ?5, '{}')",
                        listOf("r34v", "COMIC", "rust-write", "Rust Title", 2),
                    ),
                )
                assertEquals(listOf("favorites"), connection.takeCommittedChanges())
                assertEquals(0, connection.execute("DELETE FROM favorites WHERE target_id = 'ghost'"))
            }

            // 4) Restart: a fresh JVM connection reads the Rust-written row and its FTS entry.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { restarted ->
                assertEquals(
                    listOf(listOf("rust-write")),
                    restarted.rows("SELECT target_id FROM favorites WHERE site_id = 'r34v'"),
                )
                assertEquals(
                    "1",
                    restarted.scalar(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:rust*'",
                    ),
                )
                assertEquals("ok", restarted.scalar("PRAGMA integrity_check"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createSchema(db: Connection) {
        val stream = checkNotNull(javaClass.getResourceAsStream("/com.raven.app.core.database.RavenDatabase/20.json"))
        val schema = Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject
        db.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            schema.getValue("database").jsonObject.getValue("entities").jsonArray.forEach { item ->
                val entity = item.jsonObject
                val table = entity.getValue("tableName").jsonPrimitive.content
                statement.execute(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
    }

    private fun Connection.scalar(sql: String): String? = rows(sql).single().single()

    private fun Connection.rows(sql: String): List<List<String?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            val columns = 1..rows.metaData.columnCount
            buildList { while (rows.next()) add(columns.map(rows::getString)) }
        }
    }
}
