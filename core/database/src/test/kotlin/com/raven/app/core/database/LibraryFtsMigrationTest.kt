package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.dao.HIDDEN_LIBRARY_CTE
import com.raven.app.core.database.dao.LIBRARY_INFIX_SQL
import com.raven.app.core.database.dao.LIBRARY_PREFIX_SQL
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.nativeLibraryPage
import com.raven.app.core.database.dao.nativeSearch
import com.raven.app.core.database.dao.LibrarySearchCandidate
import com.raven.app.core.database.dao.LibrarySearchRow
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfRule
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
    fun everyMaintenanceActionCanBeDecodedBeforeTheFirstDatabaseWrite() {
        if (RustParsers.available) {
            for (excluded in listOf(null, 0, 1, 200)) {
                val sql = requireNotNull(nativeLibraryPage(excluded, 4))
                assertEquals(8 + (excluded ?: 0), sql.count { it == '?' })
            }
            assertEquals(null, nativeLibraryPage(200, Int.MAX_VALUE))
            val sharedPrivacy = HIDDEN_LIBRARY_CTE.trimStart()
            val statements = listOf(
                Select.VisibleWatch to 2,
                Select.VisibleReading to 2,
                Select.VisibleUnread to 1,
                Select.VisibleUnreadKind to 2,
                Select.HiddenLibrary to 0,
            )
            statements.forEach { (select, count) ->
                assertTrue(select.name, requireNotNull(select.sql(count)).startsWith(sharedPrivacy))
            }
            assertTrue(requireNotNull(nativeLibraryPage(null, 0)).startsWith(sharedPrivacy))
        }
        LibrarySearchIndex.Batch.entries.forEach { batch ->
            val commands = LibrarySearchIndex.nativeStatements(batch)
            if (RustParsers.available) assertEquals(batch.statements, commands?.size)
            else assertEquals(null, commands)
        }
    }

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

            db.migrate(MIGRATION_9_10)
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
            db.migrate(MIGRATION_9_10)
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

    @Test
    fun `migration 10 to 11 adds v11 schema columns, series_skip_rules, fixes image favorite page offset, hides multi-site smart shelves and unread hidden serial parent`() = runTest {
        v10Database().use { db ->
            // Seed v10 data before migration
            db.execute(
                "INSERT INTO reader_preferences (site_id, media_id, mode, fit, start_position, crop_percent, " +
                    "combine_cover, prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, " +
                    "brightness_percent, color_filter, color_filter_intensity, auto_trim_margins, auto_scroll_speed_dp, " +
                    "spread_page_offset, spread_solo_wide_pages) " +
                    "VALUES ('*', '', 'STRIP', 'WIDTH', 'RESUME', 0, 0, 0, 0, 0, 1, -1, 'NONE', 100, 0, 80, 0, 1)",
            )
            db.execute(
                "INSERT INTO tag_subscriptions (site_id, slug, label, url, scope, sort_order, created_at) " +
                    "VALUES ('ehentai', 'elf', '精灵', 'https://e-hentai.org/tag/elf', 'TAG', 0, 100)",
            )
            db.execute(
                "INSERT INTO series_follows (site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download) " +
                    "VALUES ('mangacopy', 'series99', 'Secret Serial', 'https://mangacopy.com/s/99', '', 100, 200, '[]', 0)",
            )
            db.execute(
                "INSERT INTO image_favorites (id, site_id, media_id, media_title, page_url, image_url, page_index, added_at) " +
                    "VALUES ('img1', 'nhentai', 'g42', 'Moonlight Cover', 'https://nhentai.net/g/42/5/', 'https://i.nhentai.net/5.jpg', 5, 100)",
            )
            // Multi-site smart shelf whose site_id_filter is NULL and hidden site 'nhentai' is inside filter_json
            db.execute(
                "INSERT INTO smart_shelves (id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json) " +
                    "VALUES ('ss-multi', 'Vault Mix', 'RECENT', NULL, NULL, 0, 100, '{\"siteIds\":[\"ehentai\",\"nhentai\"]}')",
            )
            db.execute(
                "INSERT INTO smart_shelves (id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json) " +
                    "VALUES ('ss-public', 'Public Mix', 'RECENT', NULL, NULL, 0, 100, '{\"siteIds\":[\"ehentai\"]}')",
            )
            // Unread serial chapter added to hidden shelf (NO reading_progress row exists!)
            db.execute(
                "INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden) " +
                    "VALUES ('secret-shelf', 'Secret Shelf', '', 0, 0, NULL, 1, 1, 1)",
            )
            db.execute(
                "INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, completion_changed_at, duration_seconds, page_count) " +
                    "VALUES ('secret-shelf', 'mangacopy', 'series99:ch1', '', 'SERIAL_COMIC', 'Chapter 1', '', 0, 1, 0, NULL, NULL, NULL)",
            )

            db.migrate(MIGRATION_10_11)

            // Verify new columns & defaults on reader_preferences
            db.createStatement().use { st ->
                st.executeQuery(
                    "SELECT spread_page_shift, tap_zone_preset, strip_page_gap_dp, smart_edge_background, auto_webtoon_detect " +
                        "FROM reader_preferences WHERE site_id = '*'",
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt("spread_page_shift"))
                    assertEquals("CLASSIC", rs.getString("tap_zone_preset"))
                    assertEquals(0, rs.getInt("strip_page_gap_dp"))
                    assertEquals(0, rs.getInt("smart_edge_background"))
                    assertEquals(1, rs.getInt("auto_webtoon_detect"))
                }
            }

            // Verify new schedule columns on tag_subscriptions & series_follows and series_skip_rules table
            db.execute(
                "UPDATE tag_subscriptions SET last_checked_at = 500, avg_update_interval_ms = 3600, next_check_after_ms = 4100 WHERE slug = 'elf'",
            )
            db.execute(
                "UPDATE series_follows SET avg_update_interval_ms = 86400, next_check_after_ms = 90000 WHERE series_id = 'series99'",
            )
            db.execute(
                "INSERT INTO series_skip_rules (site_id, series_key, intro_start_ms, intro_end_ms, outro_start_ms, auto_skip, updated_at) " +
                    "VALUES ('hanime1', 'anime-1', 0, 90000, 1320000, 1, 1000)",
            )

            // Verify FTS4 table definition excludes sync_key from indexing
            db.createStatement().use { st ->
                st.executeQuery("SELECT sql FROM sqlite_master WHERE name = 'library_search_fts'").use { rs ->
                    assertTrue(rs.next())
                    assertTrue(rs.getString(1).contains("notindexed=`sync_key`"))
                }
            }

            val search = JdbcLibraryFtsDao(db)

            // ImageFavorite page_number MUST equal 5 (not 6!)
            val imgHit = search.search("Moonlight").single()
            assertEquals("image_favorites", imgHit.source)
            assertEquals(5, imgHit.pageNumber)

            // Update & delete triggers still work cleanly with notindexed=sync_key
            db.execute("UPDATE image_favorites SET media_title = 'Starlight Cover', page_index = 7 WHERE id = 'img1'")
            assertTrue(search.search("Moonlight").isEmpty())
            val updatedImgHit = search.search("Starlight").single()
            assertEquals(7, updatedImgHit.pageNumber)

            // Multi-site smart shelf referencing hidden site 'nhentai' in filter_json is blocked when locked
            val lockedSmartHits = search.search("Mix", hiddenSites = listOf("nhentai"), revealPrivate = false)
            assertEquals(listOf("ss-public"), lockedSmartHits.map { it.targetId })
            val unlockedSmartHits = search.search("Mix", hiddenSites = listOf("nhentai"), revealPrivate = true)
            assertEquals(setOf("ss-public", "ss-multi"), unlockedSmartHits.map { it.targetId }.toSet())

            // Unread hidden serial chapter 'series99:ch1' derives parent 'series99' and hides series_follows even without reading_progress!
            assertTrue(search.search("Secret Serial", revealPrivate = false).isEmpty())
            assertEquals("series99", search.search("Secret Serial", revealPrivate = true).single().mediaId)
        }
    }

    @Test
    fun visibilityHonorsSingleAndMultipleSitesAndDoesNotRevealDamagedFiltersWhileLocked() {
        fun row(id: String, single: String? = null, spec: String = "") =
            SmartShelfEntity(id, id, SmartShelfRule.RECENT, null, single, false, 1, spec)
        val rows = listOf(
            row("public"),
            row("single", " PRIVATE "),
            row("multi", "public", """{"siteIds":["Public"," pRivate "]}"""),
            row("unrelated", spec = """{"siteIds":["other"],"includeTags":["private"]}"""),
            row("broken", spec = """{"siteIds":["private"}"""),
            row("wrongType", spec = """{"siteIds":[42]}"""),
        )
        val hidden = setOf(SiteId.of("private"))
        val expected = listOf(rows[0], rows[3])
        if (RustParsers.available) {
            assertEquals(expected, rows.nativeVisibleSmartShelves(hidden))
            assertEquals(rows, rows.nativeVisibleSmartShelves(emptySet()))
        }
        assertEquals(expected, rows.visibleSmartShelves(hidden))
        assertEquals(rows, rows.visibleSmartShelves(emptySet()))
    }

    @Test
    fun searchFillsVisiblePrefixBeforeInfixWhenSmartShelvesAreHidden() = runTest {
        v10Database().use { db ->
            db.migrate(MIGRATION_10_11)
            fun insertSmartShelf(id: String, name: String, sites: String) {
                db.execute(
                    "INSERT INTO smart_shelves (id, name, rule, is_pinned, created_at, filter_json) " +
                        "VALUES ('$id', '$name', 'RECENT', 0, 100, '{\"siteIds\":[$sites]}')",
                )
            }
            insertSmartShelf("prefix", "Mix Public", "\"ehentai\"")
            insertSmartShelf("infix", "Remix Public", "\"ehentai\"")
            repeat(34) { index ->
                insertSmartShelf("hidden-prefix-$index", "Mix Private", "\"ehentai\",\"nhentai\"")
                insertSmartShelf("hidden-infix-$index", "Remix Private", "\"ehentai\",\"nhentai\"")
            }

            val search = JdbcLibraryFtsDao(db)
            val hidden = listOf("nhentai")
            assertEquals("prefix", search.search("Mix", limit = 1, hiddenSites = hidden).single().targetId)
            assertEquals(listOf("prefix", "infix"), search.search("Mix", limit = 2, hiddenSites = hidden).map { it.targetId })
            assertEquals("hidden-prefix-33", search.search("Mix", limit = 1, hiddenSites = hidden, revealPrivate = true).single().targetId)
            if (RustParsers.available) {
                for (reveal in listOf(false, true)) {
                    for (limit in listOf(0, 1, 2, 32, 250)) {
                        assertEquals(
                            search.search("Mix", limit, hidden, reveal),
                            checkNotNull(search.nativeSearch("Mix", limit, hidden, reveal)),
                        )
                    }
                }
                assertEquals(emptyList<LibrarySearchRow>(), search.nativeSearch("*?:", 2, hidden, false))
            }
        }
    }

    @Test
    fun version12PreservesLegacySearchBaselinesAndReindexesAudioProgress() {
        v10Database().use { db ->
            db.migrate(MIGRATION_10_11)
            val sites = """["site-a","site-b"]"""
            db.execute("INSERT INTO saved_searches VALUES ('done','n','q','ALL','$sites',NULL,'NEWEST','ALL','{}',0,50)")
            db.execute("INSERT INTO saved_searches VALUES ('fresh','n','q','ALL','$sites',NULL,'NEWEST','ALL','{}',0,NULL)")
            val single = """["site-a"]"""
            db.execute("INSERT INTO saved_searches VALUES ('single','n','q','ALL','$single',NULL,'NEWEST','ALL','{}',0,50)")
            db.execute("INSERT INTO watch_progress VALUES ('site-a','work','u','work','',500,9000,1,0,'track:2')")
            db.migrate(MIGRATION_11_12)
            db.createStatement().use { st ->
                st.executeQuery("SELECT baseline_site_ids FROM saved_searches ORDER BY id").use { rows ->
                    assertTrue(rows.next())
                    assertEquals("[]", rows.getString(1))
                    assertTrue(rows.next())
                    assertEquals("[]", rows.getString(1))
                    assertTrue(rows.next())
                    assertEquals(single, rows.getString(1))
                }
                fun indexedKind() = st.executeQuery("SELECT kind FROM library_search_fts WHERE source='watch_progress'").use {
                    assertTrue(it.next())
                    it.getString(1)
                }
                assertEquals("AUDIO", indexedKind())
                db.execute("UPDATE watch_progress SET quality='track:3x'")
                assertEquals("VIDEO", indexedKind())
            }
        }
    }

    private fun v10Database(): Connection {
        val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        try {
            db.execute("PRAGMA foreign_keys = ON")
            val resource = checkNotNull(javaClass.getResourceAsStream("/com.raven.app.core.database.RavenDatabase/10.json"))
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

    private fun Connection.migrateTo9() = migrate(MIGRATION_8_9)

    private fun Connection.migrate(migration: Migration) {
        val databaseType = SupportSQLiteDatabase::class.java
        val migrationDatabase = Proxy.newProxyInstance(databaseType.classLoader, arrayOf(databaseType)) { _, method, args ->
            check(method.name == "execSQL" && args.size == 1) { "Unexpected migration call ${method.name}" }
            execute(args[0] as String)
            null
        } as SupportSQLiteDatabase
        migration.migrate(migrationDatabase)
    }

    private class JdbcLibraryFtsDao(private val db: Connection) : RoomLibraryFtsDao() {
        override suspend fun searchCandidates(query: SupportSQLiteQuery): List<LibrarySearchCandidate> =
            query(query.sql, query.values()) { hit, row ->
                LibrarySearchCandidate(hit, row.getString("shelf_site"), row.getString("shelf_filter"))
            }

        override suspend fun searchRows(query: SupportSQLiteQuery): List<LibrarySearchRow> =
            query(query.sql, query.values())

        override suspend fun smartShelves(query: SupportSQLiteQuery): List<SmartShelfEntity> =
            loadShelves(query.sql, query.values().map { it as String })

        private fun SupportSQLiteQuery.values(): List<Any> {
            val bindings = sortedMapOf<Int, Any>()
            val type = SupportSQLiteProgram::class.java
            val program = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                check(method.name == "bindLong" || method.name == "bindString")
                bindings[args[0] as Int] = args[1]
                null
            } as SupportSQLiteProgram
            bindTo(program)
            assertEquals(argCount, bindings.size)
            return bindings.values.toList()
        }

        override suspend fun loadSmartShelvesByIds(ids: List<String>): List<SmartShelfEntity> {
            check(!RustParsers.available) { "Native smart-shelf SQL unexpectedly fell back to Room" }
            if (ids.isEmpty()) return emptyList()
            val placeholders = ids.joinToString(",") { "?" }
            val sql = "SELECT id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json " +
                "FROM smart_shelves WHERE id IN ($placeholders)"
            return loadShelves(sql, ids)
        }

        private fun loadShelves(sql: String, ids: List<String>): List<SmartShelfEntity> {
            return db.prepareStatement(sql).use { statement ->
                ids.forEachIndexed { index, id -> statement.setString(index + 1, id) }
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                SmartShelfEntity(
                                    id = rows.getString("id"),
                                    name = rows.getString("name"),
                                    rule = SmartShelfRule.valueOf(rows.getString("rule")),
                                    mediaKindFilter = rows.getString("media_kind_filter")?.let(MediaKind::valueOf),
                                    siteIdFilter = rows.getString("site_id_filter"),
                                    isPinned = rows.getInt("is_pinned") != 0,
                                    createdAt = rows.getLong("created_at"),
                                    filterJson = rows.getString("filter_json") ?: "",
                                ),
                            )
                        }
                    }
                }
            }
        }

        override suspend fun searchPrefix(
            matchQuery: String,
            maxRowId: Long,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchRow> = fallback(
            LIBRARY_PREFIX_SQL.replace(":matchQuery", "?").replace(":maxRowId", "?")
                .bindVisibility(hiddenSites).replace(":limit", "?"),
            listOf(matchQuery, maxRowId, revealPrivate) + hiddenSites + listOf(limit),
        )

        override suspend fun searchInfix(
            fragment: String,
            excluded: List<Long>,
            maxRowId: Long,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchRow> = fallback(
            LIBRARY_INFIX_SQL.replace(":excluded", excluded.joinToString(",") { "?" })
                .replace(":fragment", "?").replace(":maxRowId", "?")
                .bindVisibility(hiddenSites).replace(":limit", "?"),
            excluded + listOf(fragment, maxRowId, revealPrivate) + hiddenSites + listOf(limit),
        )

        private fun fallback(sql: String, values: List<Any>): List<LibrarySearchRow> {
            check(!RustParsers.available) { "Native FTS SQL unexpectedly fell back to Room" }
            return query(sql, values)
        }

        private fun String.bindVisibility(hiddenSites: List<String>): String =
            replace(":revealPrivate", "?").replace(":hiddenSites", hiddenSites.joinToString(",") { "?" })

        private fun query(sql: String, values: List<Any>): List<LibrarySearchRow> =
            query(sql, values) { hit, _ -> hit }

        private fun <R> query(
            sql: String,
            values: List<Any>,
            project: (LibrarySearchRow, java.sql.ResultSet) -> R,
        ): List<R> =
            db.prepareStatement(sql).use { statement ->
                values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            val hit = LibrarySearchRow(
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
                            )
                            add(project(hit, rows))
                        }
                    }
                }
            }
    }
}
