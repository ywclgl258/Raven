package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.database.dao.LIBRARY_INFIX_SQL
import com.raven.app.core.database.dao.LIBRARY_PREFIX_SQL
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchHit
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFtsMigrationTest {
    @Test
    fun `migration adds safe defaults to every reader scope and indexes legacy content`() = runTest {
        v8Database().use { db ->
            db.execute(
                """
                INSERT INTO reader_preferences VALUES
                  ('*', '', 'STRIP', 'WIDTH', 'RESUME', 0, 0, 0, 0, 0, 1, -1),
                  ('ehentai', '', 'RTL', 'WIDTH', 'RESUME', 4, 0, 0, 0, 0, 1, -1),
                  ('ehentai', 'book', 'LTR', 'WIDTH', 'RESUME', 8, 0, 0, 0, 0, 1, -1)
                """.trimIndent(),
            )
            db.insertShelf("s1", "星之海岸")
            db.execute("INSERT INTO media_likes VALUES ('ehentai', 'book', 'COMIC', 'Star Fable', '', '', 'Oracle', '[]', 1)")
            db.execute(
                "INSERT INTO tag_translations (source, namespace, raw_slug, chinese_name, intro, updated_at) " +
                    "VALUES ('CUSTOM', 'genre', 'rock-and-roll', '摇滚乐', '', 1)",
            )
            db.execute("INSERT INTO watch_progress VALUES ('ehentai', 'video', '', 'Falling Snow', '', 1000, 8000, 1, 0, NULL)")
            db.execute(
                """
                INSERT INTO page_bookmarks VALUES
                  ('b1', 'ehentai', 'book', 'https://example.com/book', 'Star Fable', '', 7, 12, 0, 'A river crossing', 1),
                  ('b2', 'local', 'local-book', 'file:///private/book.cbz', 'Local novel', '', 3, 12, 0, '', 1)
                """.trimIndent(),
            )
            db.migrateTo9()

            db.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT crop_percent, color_filter, color_filter_intensity, auto_trim_margins " +
                        "FROM reader_preferences ORDER BY crop_percent",
                ).use { rows ->
                    for (crop in listOf(0, 4, 8)) {
                        assertTrue(rows.next())
                        assertEquals(crop, rows.getInt("crop_percent"))
                        assertEquals("NONE", rows.getString("color_filter"))
                        assertEquals(100, rows.getInt("color_filter_intensity"))
                        assertEquals(0, rows.getInt("auto_trim_margins"))
                    }
                    assertFalse(rows.next())
                }
            }

            db.migrate(RavenDatabase.MIGRATION_9_10)
            val search = JdbcLibraryFtsDao(db)
            assertEquals("s1", search.search("之海").single().targetId)
            assertEquals("book", search.search("fab ora").single().mediaId)
            assertEquals("rock-and-roll", search.search("滚乐").single().subtitle)
            val bookmark = search.search("river cr").single()
            assertEquals("page_bookmarks", bookmark.source)
            assertEquals("b1", bookmark.targetId)
            assertEquals("book", bookmark.mediaId)
            assertEquals(7, bookmark.pageNumber)
            assertEquals("https://example.com/book", bookmark.url)
            assertEquals("", search.search("local nov").single().url)
            assertEquals(1000L, search.search("fall sno").single().positionMs)
            db.execute("UPDATE watch_progress SET position_ms = 1600 WHERE media_id = 'video'")
            assertEquals(1600L, search.search("fall sno").single().positionMs)
        }
    }

    @Test
    fun `search prioritizes prefixes and reflects inserts updates replacements deletes and rollback`() = runTest {
        v8Database().use { db ->
            db.migrateTo9()
            db.insertShelf("s1", "Orbital")
            db.insertShelf("s2", "Suborbital")
            db.insertShelf("s3", "Rock and Roll")
            db.execute("INSERT INTO shelf_items VALUES ('s3', 'local', 'work', '', 'COMIC', 'Saturn', '', 0, 1, 0, NULL, NULL, NULL)")
            db.migrate(RavenDatabase.MIGRATION_9_10)
            val search = JdbcLibraryFtsDao(db)
            assertEquals(listOf("s1", "s2"), search.search("Orbi").map { it.targetId })
            assertEquals(listOf("s1"), search.search("orbi", limit = 1).map { it.targetId })
            assertEquals("s3", search.search("\"Rock AND roll*\"").single().targetId)
            assertTrue(search.search("*?:").isEmpty())

            db.execute("UPDATE shelves SET name = 'Lunar' WHERE id = 's1'")
            db.insertShelf("s2", "Solar")
            assertTrue(search.search("orbi").isEmpty())
            assertEquals("s1", search.search("Lun").single().targetId)
            assertEquals("s2", search.search("Sol").single().targetId)

            db.autoCommit = false
            db.execute("DELETE FROM shelves WHERE id = 's3'")
            assertTrue(search.search("Sat").isEmpty())
            db.rollback()
            db.autoCommit = true
            assertEquals("work", search.search("Sat").single().targetId)
            assertTrue(search.search("Atur", hiddenSites = listOf("local")).isEmpty())
            db.execute("UPDATE shelves SET is_hidden = 1 WHERE id = 's3'")
            assertTrue(search.search("rock").isEmpty())
            assertTrue(search.search("atur").isEmpty())
            assertEquals("work", search.search("sat", revealPrivate = true).single().targetId)
            db.execute("DELETE FROM shelves WHERE id = 's3'")
            assertTrue(search.search("Sat").isEmpty())
        }
    }

    private fun v8Database(): Connection {
        val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        try {
            db.execute("PRAGMA foreign_keys = ON")
            val resource = checkNotNull(javaClass.getResourceAsStream("/com.raven.app.core.database.RavenDatabase/8.json"))
            val schema = Json.parseToJsonElement(resource.bufferedReader().use { it.readText() }).jsonObject
            val entities = schema.getValue("database").jsonObject.getValue("entities").jsonArray
            for (item in entities) {
                val entity = item.jsonObject
                val table = entity.getValue("tableName").jsonPrimitive.content
                db.execute(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
            return db
        } catch (error: Throwable) {
            db.close()
            throw error
        }
    }

    private fun Connection.execute(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.insertShelf(id: String, name: String) {
        prepareStatement(
            "INSERT OR REPLACE INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at) " +
                "VALUES (?, ?, '', 0, 0, NULL, 1, 1)",
        ).use {
            it.setString(1, id)
            it.setString(2, name)
            it.executeUpdate()
        }
    }

    private fun Connection.migrateTo9() = migrate(RavenDatabase.MIGRATION_8_9)

    private fun Connection.migrate(migration: Migration) {
        val databaseType = SupportSQLiteDatabase::class.java
        val migrationDatabase = Proxy.newProxyInstance(databaseType.classLoader, arrayOf(databaseType)) { _, method, args ->
            check(method.name == "execSQL" && args.size == 1) { "Unexpected migration call ${method.name}" }
            execute(args[0] as String)
            null
        } as SupportSQLiteDatabase
        migration.migrate(migrationDatabase)
    }

    private class JdbcLibraryFtsDao(private val db: Connection) : LibraryFtsDao() {
        override suspend fun searchPrefix(
            matchQuery: String,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchHit> = query(
            LIBRARY_PREFIX_SQL.replace(":matchQuery", "?").bindVisibility(hiddenSites).replace(":limit", "?"),
            listOf(matchQuery, revealPrivate) + hiddenSites + listOf(limit),
        )

        override suspend fun searchInfix(
            fragment: String,
            excluded: List<Long>,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchHit> = query(
            LIBRARY_INFIX_SQL.replace(":excluded", excluded.joinToString(",") { "?" })
                .replace(":fragment", "?").bindVisibility(hiddenSites).replace(":limit", "?"),
            excluded + listOf(fragment, revealPrivate) + hiddenSites + listOf(limit),
        )

        private fun String.bindVisibility(hiddenSites: List<String>): String =
            replace(":revealPrivate", "?").replace(":hiddenSites", hiddenSites.joinToString(",") { "?" })

        private fun query(sql: String, values: List<Any>): List<LibrarySearchHit> =
            db.prepareStatement(sql).use { statement ->
                values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(LibrarySearchHit(
                                rowId = rows.getLong("rowid"),
                                source = rows.getString("source"),
                                siteId = rows.getString("site_id"),
                                targetId = rows.getString("target_id"),
                                mediaId = rows.getString("media_id"),
                                kind = rows.getString("kind"),
                                title = rows.getString("title"),
                                subtitle = rows.getString("subtitle"),
                                url = rows.getString("url"),
                                pageNumber = rows.getInt("page_number"),
                                positionMs = rows.getLong("position_ms"),
                            ))
                        }
                    }
                }
            }
    }
}
