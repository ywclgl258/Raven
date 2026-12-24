package com.raven.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
            assertEquals(legacyMigrations.size, versions.size)
            for ((index, step) in versions.withIndex()) {
                val legacy = legacyMigrations[index]
                assertEquals(legacy.startVersion, step.startVersion)
                assertEquals(legacy.endVersion, step.endVersion)
                val expected = mutableListOf<String>()
                legacy.execute { expected.add(it) }
                assertEquals(expected, checkNotNull(nativeSchemaStatements(step.startVersion, step.endVersion)))
                val executed = mutableListOf<String>()
                db.createStatement().use { statement ->
                    step.execute { sql ->
                        executed.add(sql)
                        statement.execute(sql)
                    }
                }
                assertEquals(expected, executed)
                database(step.endVersion) { exported ->
                    assertEquals("Version ${step.endVersion}", exported.structure(), db.structure())
                }
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
                db.commit()
            }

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

    @Test
    fun nativeFailureInTheMiddleOfAnUpgradeDoesNotReplayTheMigration() {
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

// Independent historical SQL for comparing the complete ordered Rust batches, including FTS.
private val legacyMigrations: List<Migration> = listOf(
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `tag_translations` (
                    `namespace` TEXT NOT NULL,
                    `raw_slug` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `chinese_name` TEXT NOT NULL,
                    `intro` TEXT NOT NULL,
                    `updated_at` INTEGER NOT NULL,
                    PRIMARY KEY(`source`, `namespace`, `raw_slug`)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_raw_slug` ON `tag_translations` (`raw_slug`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_chinese_name` ON `tag_translations` (`chinese_name`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_translations_source` ON `tag_translations` (`source`)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_tag_cache` (
                    `site_id` TEXT NOT NULL,
                    `media_id` TEXT NOT NULL,
                    `tags_json` TEXT NOT NULL,
                    `updated_at` INTEGER NOT NULL,
                    PRIMARY KEY(`site_id`, `media_id`)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_tag_cache_updated_at` ON `media_tag_cache` (`updated_at` DESC)")
        }
    },

    object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_shelf_items_site_id_media_id` ON `shelf_items` (`site_id`, `media_id`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_update_inbox_site_id_discovered_at` " +
                    "ON `update_inbox` (`site_id` ASC, `discovered_at` DESC)",
            )
        }
    },

    object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_likes` (
                    `site_id` TEXT NOT NULL,
                    `media_id` TEXT NOT NULL,
                    `kind` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `cover_url` TEXT NOT NULL,
                    `author_name` TEXT NOT NULL,
                    `tags_json` TEXT NOT NULL,
                    `liked_at` INTEGER NOT NULL,
                    PRIMARY KEY(`site_id`, `media_id`)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_likes_liked_at` ON `media_likes` (`liked_at` DESC)")
        }
    },

    object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Shelf manual-completion override timestamp; null means "never toggled", which
            // keeps legacy rows losing to any explicit choice during backup merge.
            db.execSQL("ALTER TABLE `shelf_items` ADD COLUMN `completion_changed_at` INTEGER")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `backup_restore_journal` (
                    `id` INTEGER NOT NULL,
                    `restore_id` TEXT NOT NULL,
                    `created_at` INTEGER NOT NULL,
                    `settings_json` TEXT NOT NULL,
                    `site_languages_json` TEXT NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
        }
    },

    object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `series_follows` (
                    `site_id` TEXT NOT NULL,
                    `series_id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `cover_url` TEXT NOT NULL,
                    `created_at` INTEGER NOT NULL,
                    `last_checked_at` INTEGER,
                    `seen_chapter_ids` TEXT NOT NULL,
                    PRIMARY KEY(`site_id`, `series_id`)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_follows_site_id` ON `series_follows` (`site_id`)")
        }
    },

    object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_id` TEXT")
            db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_title` TEXT")
            db.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series_url` TEXT")
            // Legacy serial chapters encode the work as `seriesId:chapterId`; keep upgrades
            // consistent with `ReadingProgress.workId`/`toEntity()` without guessing URLs.
            db.execSQL(
                """
                UPDATE `reading_progress`
                SET `series_id` = substr(`media_id`, 1, instr(`media_id`, ':') - 1)
                WHERE `series_id` IS NULL
                  AND `kind` = 'SERIAL_COMIC'
                  AND instr(`media_id`, ':') > 1
                """.trimIndent(),
            )
        }
    },

    object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `inbox_dismissed` (
                    `entry_key` TEXT NOT NULL,
                    `source_kind` TEXT NOT NULL,
                    `source_id` TEXT NOT NULL,
                    `item_key` TEXT NOT NULL,
                    `dismissed_at` INTEGER NOT NULL,
                    PRIMARY KEY(`entry_key`)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_inbox_dismissed_source_kind_source_id` " +
                    "ON `inbox_dismissed` (`source_kind`, `source_id`)",
            )
        }
    },

    object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter` TEXT NOT NULL DEFAULT 'NONE'")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `color_filter_intensity` INTEGER NOT NULL DEFAULT 100")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_trim_margins` INTEGER NOT NULL DEFAULT 0")
            LegacyKotlinIndex.migrateFrom8(db)
        }
    },

    object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `smart_shelves` ADD COLUMN `filter_json` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `time_bookmarks` ADD COLUMN `end_position_ms` INTEGER")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 80")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_page_offset` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_solo_wide_pages` INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `shelves` ADD COLUMN `is_hidden` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `auto_download` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `download_items` ADD COLUMN `pinned_keep` INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `local_media_metadata` (
                    `local_id` TEXT NOT NULL,
                    `title` TEXT,
                    `author` TEXT,
                    `series` TEXT,
                    `language` TEXT,
                    `tags_json` TEXT,
                    `custom_cover_page` INTEGER,
                    `updated_at` INTEGER,
                    PRIMARY KEY(`local_id`)
                )
                """.trimIndent(),
            )
            LegacyKotlinIndex.migrateFrom9(db)
        }
    },

    object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `last_checked_at` INTEGER")
            db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `avg_update_interval_ms` INTEGER")
            db.execSQL("ALTER TABLE `tag_subscriptions` ADD COLUMN `next_check_after_ms` INTEGER")
            db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `avg_update_interval_ms` INTEGER")
            db.execSQL("ALTER TABLE `series_follows` ADD COLUMN `next_check_after_ms` INTEGER")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `spread_page_shift` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `tap_zone_preset` TEXT NOT NULL DEFAULT 'CLASSIC'")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `strip_page_gap_dp` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `smart_edge_background` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `auto_webtoon_detect` INTEGER NOT NULL DEFAULT 1")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `series_skip_rules` (
                    `site_id` TEXT NOT NULL,
                    `series_key` TEXT NOT NULL,
                    `intro_start_ms` INTEGER NOT NULL DEFAULT 0,
                    `intro_end_ms` INTEGER NOT NULL DEFAULT 0,
                    `outro_start_ms` INTEGER NOT NULL DEFAULT 0,
                    `auto_skip` INTEGER NOT NULL DEFAULT 1,
                    `updated_at` INTEGER NOT NULL,
                    PRIMARY KEY(`site_id`, `series_key`)
                )
                """.trimIndent(),
            )
            LegacyKotlinIndex.migrateFrom10(db)
        }
    },

    object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE saved_searches ADD COLUMN baseline_site_ids TEXT NOT NULL DEFAULT '[]'")
            // A legacy multi-site timestamp proves only that at least one site succeeded.
            db.execSQL(
                "UPDATE saved_searches SET baseline_site_ids = site_ids " +
                    "WHERE last_checked_at IS NOT NULL AND instr(site_ids, ',') = 0",
            )
            LegacyKotlinIndex.migrateFrom11(db)
        }
    },

    object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `download_items` ADD COLUMN `is_site_download` INTEGER")
        }
    },

    object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `favorite_folders` (" +
                    "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorite_folders_position` ON `favorite_folders` (`position`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `favorite_folder_items` (" +
                    "`folder_id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`target_id` TEXT NOT NULL, `added_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`folder_id`, `site_id`, `kind`, `target_id`), " +
                    "FOREIGN KEY(`folder_id`) REFERENCES `favorite_folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                    "FOREIGN KEY(`site_id`, `kind`, `target_id`) REFERENCES `favorites`(`site_id`, `kind`, `target_id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_site_id_kind_target_id` " +
                    "ON `favorite_folder_items` (`site_id`, `kind`, `target_id`)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_folder_id` ON `favorite_folder_items` (`folder_id`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `media_author_overrides` (" +
                    "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                    "`authors_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`site_id`, `media_id`))",
            )
            db.execSQL("ALTER TABLE `media_tag_cache` ADD COLUMN `authors_json` TEXT NOT NULL DEFAULT '[]'")
        }
    },

    object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `media_tag_overrides` (" +
                    "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                    "`tags_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`site_id`, `media_id`))",
            )
        }
    },

    object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `playback_preferences` " +
                    "ADD COLUMN `subtitle_offset_ms` INTEGER NOT NULL DEFAULT 0",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `novel_preferences` (" +
                    "`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, " +
                    "`font_size_sp` INTEGER NOT NULL, `line_height` REAL NOT NULL, " +
                    "`paragraph_spacing_dp` INTEGER NOT NULL, " +
                    "`paragraph_indent_chars` INTEGER NOT NULL, " +
                    "`horizontal_margin_dp` INTEGER NOT NULL, " +
                    "`reading_direction` TEXT NOT NULL, `theme_id` TEXT NOT NULL, " +
                    "`keep_screen_on` INTEGER NOT NULL, " +
                    "`brightness_percent` INTEGER NOT NULL DEFAULT 100, " +
                    "`auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`site_id`, `media_id`))",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_novel_preferences_site_id` " +
                    "ON `novel_preferences` (`site_id`)",
            )
        }
    },

    object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_download_items_status_priority_created_at` " +
                    "ON `download_items` (`status` ASC, `priority` DESC, `created_at` DESC)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_favorites_site_id_kind_added_at` " +
                    "ON `favorites` (`site_id` ASC, `kind` ASC, `added_at` DESC)",
            )
        }
    },

    object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `novel_annotations` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`site_id` TEXT NOT NULL, " +
                    "`media_id` TEXT NOT NULL, " +
                    "`chapter_id` TEXT NOT NULL, " +
                    "`chapter_title` TEXT NOT NULL DEFAULT '', " +
                    "`chapter_index` INTEGER NOT NULL DEFAULT 0, " +
                    "`block_index` INTEGER NOT NULL DEFAULT 0, " +
                    "`start_offset` INTEGER NOT NULL DEFAULT -1, " +
                    "`end_offset` INTEGER NOT NULL DEFAULT -1, " +
                    "`text_excerpt` TEXT, " +
                    "`note` TEXT, " +
                    "`color` TEXT, " +
                    "`created_at` INTEGER NOT NULL DEFAULT 0, " +
                    "`updated_at` INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_novel_annotations_site_id_media_id_chapter_id` " +
                    "ON `novel_annotations` (`site_id`, `media_id`, `chapter_id`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_novel_annotations_created_at` " +
                    "ON `novel_annotations` (`created_at` DESC)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`site_id` TEXT NOT NULL, " +
                    "`media_id` TEXT NOT NULL, " +
                    "`media_title` TEXT NOT NULL DEFAULT '', " +
                    "`media_kind` TEXT NOT NULL, " +
                    "`started_at` INTEGER NOT NULL, " +
                    "`duration_ms` INTEGER NOT NULL, " +
                    "`pages_read` INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_reading_sessions_media_kind_started_at` " +
                    "ON `reading_sessions` (`media_kind` ASC, `started_at` DESC)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_reading_sessions_site_id_media_id_started_at` " +
                    "ON `reading_sessions` (`site_id` ASC, `media_id` ASC, `started_at` DESC)",
            )
            db.execSQL(
                "ALTER TABLE `reader_preferences` ADD COLUMN `background_palette` TEXT NOT NULL DEFAULT 'OBSIDIAN'",
            )
            db.execSQL(
                "ALTER TABLE `reader_preferences` ADD COLUMN `page_animation` TEXT NOT NULL DEFAULT 'SLIDE'",
            )
            db.execSQL("ALTER TABLE `reader_preferences` ADD COLUMN `tap_zone_actions` TEXT")
        }
    },

    object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `feed_events` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`site_id` TEXT NOT NULL, " +
                    "`media_id` TEXT NOT NULL, " +
                    "`event_type` TEXT NOT NULL, " +
                    "`occurred_at` INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_feed_events_site_id_media_id` " +
                    "ON `feed_events` (`site_id`, `media_id`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_feed_events_occurred_at` " +
                    "ON `feed_events` (`occurred_at`)",
            )
        }
    },

    object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `download_items` ADD COLUMN `tags_json` TEXT NOT NULL DEFAULT '[]'",
            )
        }
    },
)

private object LegacyKotlinIndex {
    // Room creates the current (v11) virtual table on fresh installs. Migrations create the
    // historical variant explicitly so every exported schema validates at its own version.
    private const val TOKENIZER = "unicode" + "61"
    private const val CREATE_TABLE_BASE = "CREATE VIRTUAL TABLE IF NOT EXISTS `library_search_fts` USING FTS4(" +
        "`source` TEXT NOT NULL, `site_id` TEXT NOT NULL, `target_id` TEXT NOT NULL, " +
        "`media_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, " +
        "`url` TEXT NOT NULL, `page_number` INTEGER NOT NULL, `position_ms` INTEGER NOT NULL, " +
        "`search_text` TEXT NOT NULL, `sync_key` TEXT NOT NULL, tokenize=$TOKENIZER, " +
        "notindexed=`source`, notindexed=`site_id`, notindexed=`target_id`, notindexed=`media_id`, " +
        "notindexed=`kind`, notindexed=`title`, notindexed=`subtitle`, notindexed=`url`, " +
        "notindexed=`page_number`, notindexed=`position_ms`"

    // v9/v10 exported schemas predate the sync_key notindexed option; MIGRATION_10_11 rebuilds the index.
    private const val CREATE_TABLE_V9 = "$CREATE_TABLE_BASE, prefix=`2,3,4`)"
    private const val CREATE_TABLE_V11 = "$CREATE_TABLE_BASE, notindexed=`sync_key`, prefix=`2,3,4`)"

    private const val INSERT = "INSERT INTO library_search_fts " +
        "(source, site_id, target_id, media_id, kind, title, subtitle, url, page_number, position_ms, search_text, sync_key)"

    private const val REMOTE_URL = "CASE WHEN src.site_id <> 'local' AND " +
        "(src.url LIKE 'https://%' OR src.url LIKE 'http://%') THEN src.url ELSE '' END"

    private val sourceColumn = Regex("src\\.([a-z_]+)")

    // Keep each table's primary key distinct, even when several records point to the same work.
    private data class Source(
        val table: String,
        val key: List<String>,
        val target: String = "src.media_id",
        val site: String = "src.site_id",
        val media: String = "src.media_id",
        val kind: String = "''",
        val title: String = "src.title",
        val subtitle: String = "''",
        val url: String = REMOTE_URL,
        val page: String = "0",
        val position: String = "-1",
        val searchText: String = "$title || ' ' || $subtitle",
    ) {
        // The indexed key uses the source's actual primary key, so VACUUM cannot invalidate it.
        val syncKey = (listOf("hex('$table')") + key.map { "hex(src.$it)" }).joinToString(" || 'x' || ")
        val projection = listOf(
            "'$table'", site, target, media, kind, title, subtitle, url, page, position,
            searchText, syncKey,
        ).joinToString(", ")

        val updateCondition = sourceColumn.findAll(projection).map { it.groupValues[1] }.distinct()
            .joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }
    }

    private val legacySources = listOf(
        Source(
            "favorites", listOf("site_id", "kind", "target_id"),
            target = "src.target_id", media = "src.target_id", kind = "src.kind",
        ),
        Source(
            "watch_progress", listOf("site_id", "media_id"),
            kind = "CASE WHEN src.quality GLOB 'track:[0-9]*' AND substr(src.quality, 7) NOT GLOB '*[^0-9]*' " +
                "THEN 'AUDIO' ELSE 'VIDEO' END",
        ),
        Source(
            "reading_progress", listOf("site_id", "media_id"),
            kind = "src.kind", subtitle = "COALESCE(src.series_title, '')",
        ),
        Source("shelves", listOf("id"), target = "src.id", site = "''", media = "''", title = "src.name", url = "''"),
        Source("smart_shelves", listOf("id"), target = "src.id", site = "''", media = "''", title = "src.name", url = "''"),
        Source("shelf_items", listOf("shelf_id", "site_id", "media_id"), kind = "src.kind"),
        Source("page_bookmarks", listOf("id"), target = "src.id", subtitle = "src.note", page = "src.page"),
        Source("time_bookmarks", listOf("id"), target = "src.id", kind = "'VIDEO'", subtitle = "src.label", position = "src.position_ms"),
        Source("image_favorites", listOf("id"), target = "src.id", title = "src.media_title", url = "''", page = "src.page_index"),
        Source("download_items", listOf("id"), target = "src.id", kind = "src.kind"),
        Source("media_likes", listOf("site_id", "media_id"), kind = "src.kind", subtitle = "src.author_name"),
        Source(
            "tag_translations", listOf("source", "namespace", "raw_slug"),
            target = "src.raw_slug", site = "''", media = "''", title = "src.chinese_name",
            subtitle = "src.raw_slug", url = "''",
        ),
        Source("series_follows", listOf("site_id", "series_id"), target = "src.series_id", media = "src.series_id", kind = "'SERIAL_COMIC'"),
    )

    private val localMetadataSource = Source(
        table = "local_media_metadata",
        key = listOf("local_id"),
        target = "src.local_id",
        site = "'local'",
        media = "src.local_id",
        kind = "'COMIC'",
        title = "COALESCE(src.title, '')",
        subtitle = "COALESCE(src.author, '')",
        url = "''",
        // The tokenizer skips JSON punctuation. This keeps tags searchable on SQLite builds without JSON1.
        searchText = "COALESCE(src.title, '') || ' ' || COALESCE(src.author, '') || ' ' || " +
            "COALESCE(src.series, '') || ' ' || COALESCE(src.language, '') || ' ' || COALESCE(src.tags_json, '')",
    )

    private val allSources: List<Source> = legacySources + localMetadataSource

    fun migrateFrom8(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_TABLE_V9)
        for (source in legacySources) {
            installSource(db, source)
            db.execSQL("$INSERT SELECT ${source.projection} FROM `${source.table}` AS src")
        }
    }

    fun migrateFrom9(db: SupportSQLiteDatabase) {
        installSource(db, localMetadataSource)
    }

    fun migrateFrom10(db: SupportSQLiteDatabase) {
        dropTriggers(db)
        db.execSQL("DROP TABLE IF EXISTS `library_search_fts`")
        db.execSQL(CREATE_TABLE_V11)
        installTriggers(db)
        rebuildIndex(db)
    }

    fun migrateFrom11(db: SupportSQLiteDatabase) {
        val watch = legacySources.first { it.table == "watch_progress" }
        dropSourceTriggers(db, watch)
        installSource(db, watch)
        db.execSQL("DELETE FROM library_search_fts WHERE source = 'watch_progress'")
        db.execSQL("$INSERT SELECT ${watch.projection} FROM `watch_progress` AS src")
    }

    fun installTriggers(db: SupportSQLiteDatabase) {
        allSources.forEach { installSource(db, it) }
    }

    fun dropTriggers(db: SupportSQLiteDatabase) {
        allSources.forEach { dropSourceTriggers(db, it) }
    }

    private fun dropSourceTriggers(db: SupportSQLiteDatabase, source: Source) {
        val trigger = "library_search_sync_${source.table}"
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_insert")
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_update")
        db.execSQL("DROP TRIGGER IF EXISTS ${trigger}_delete")
    }

    fun rebuildIndex(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM `library_search_fts`")
        for (source in allSources) {
            db.execSQL("$INSERT SELECT ${source.projection} FROM `${source.table}` AS src")
        }
    }

    private fun installSource(db: SupportSQLiteDatabase, source: Source) {
        val trigger = "library_search_sync_${source.table}"
        val table = "`${source.table}`"
        val insert = "$INSERT VALUES (${source.projection.replace("src.", "NEW.")});"
        fun delete(row: String): String {
            val key = source.syncKey.replace("src.", "$row.")
            return "DELETE FROM library_search_fts WHERE sync_key = $key;"
        }
        // An INSERT OR REPLACE may skip the source's DELETE trigger with recursive triggers off.
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_insert AFTER INSERT ON $table " +
                "BEGIN ${delete("NEW")} $insert END",
        )
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_update AFTER UPDATE ON $table WHEN ${source.updateCondition} " +
                "BEGIN ${delete("OLD")} $insert END",
        )
        db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS ${trigger}_delete AFTER DELETE ON $table " +
                "BEGIN ${delete("OLD")} END",
        )
    }
}
