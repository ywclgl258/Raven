package com.raven.app.core.database

import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RavenDatabaseMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun ensureRustLoaded() {
        RustParsers.loadOrThrow()
    }

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        RavenDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun migrateFrom1() = verifyUpgrade(1)
    @Test fun migrateFrom2() = verifyUpgrade(2)
    @Test fun migrateFrom3() = verifyUpgrade(3)
    @Test fun migrateFrom4() = verifyUpgrade(4)
    @Test fun migrateFrom5() = verifyUpgrade(5)
    @Test fun migrateFrom6() = verifyUpgrade(6)
    @Test fun migrateFrom7() = verifyUpgrade(7)
    @Test fun migrateFrom8() = verifyUpgrade(8)
    @Test fun migrateFrom9() = verifyUpgrade(9)
    @Test fun migrateFrom10() = verifyRecentSavedSearchUpgrade(10)
    @Test fun migrateFrom11() = verifyRecentSavedSearchUpgrade(11)

    @Test
    fun migrateFrom13AddsFavoritesFoldersOverridesAndAuthorColumn() {
        val context = instrumentation.targetContext
        val name = "favorites-folders-v13.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 13).use { db ->
                db.execSQL(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                        "VALUES ('r34v', 'VIDEO', 'v1', 'Saved', 'https://example/v1', '', 1, '{}')",
                )
                db.execSQL(
                    "INSERT INTO media_tag_cache (site_id, media_id, tags_json, updated_at) " +
                        "VALUES ('r34v', 'v1', '[]', 1)",
                )
            }
            helper.runMigrationsAndValidate(name, 14, true, MIGRATION_13_14).use { db ->
                db.query("SELECT COUNT(*) FROM favorite_folders").use { c -> assertTrue(c.moveToFirst()) }
                db.query("SELECT COUNT(*) FROM favorite_folder_items").use { c -> assertTrue(c.moveToFirst()) }
                db.query("SELECT COUNT(*) FROM media_author_overrides").use { c -> assertTrue(c.moveToFirst()) }
                db.query("SELECT authors_json FROM media_tag_cache WHERE media_id = 'v1'").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("[]", c.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }


    @Test
    fun migrateFrom12PreservesDownloadsAndTheirNewSourceChoices() = runBlocking {
        val context = instrumentation.targetContext
        val name = "download-method-v12.db"
        val legacyId = "r34v:demo:720p"
        val otherId = "iwara:demo:720p"
        try {
            helper.createDatabase(name, 12).use { db ->
                db.execSQL(
                    """
                    INSERT INTO download_items
                    (id, site_id, media_id, url, title, cover_url, kind, status, quality, group_name,
                     progress_fraction, completed_units, total_units, downloaded_bytes, selected_pages,
                     priority, storage_location, created_at, updated_at)
                    VALUES (?, 'r34v', 'demo', 'https://video.example/demo', 'Saved video', '',
                            'VIDEO', 'FAILED', '720p', '', 0, 0, 1, 0, '[]', 0, 'PRIVATE', 1, 1)
                    """.trimIndent(),
                    arrayOf(legacyId),
                )
            }
            val room = RavenDatabase.build(context, name)
            try {
                val repository = DownloadStateRepository(room.downloadItemDao())
                val legacy = requireNotNull(repository.getById(legacyId))
                assertEquals("Saved video", legacy.title)
                assertEquals("720p", legacy.quality)
                assertNull(legacy.isSiteDownload)
                repository.upsert(legacy.copy(isSiteDownload = true))
                repository.upsert(legacy.copy(id = otherId, siteId = SiteId.IWARA, isSiteDownload = false))
            } finally {
                room.close()
            }
            val reopened = RavenDatabase.build(context, name)
            try {
                val repository = DownloadStateRepository(reopened.downloadItemDao())
                assertEquals(true, repository.getById(legacyId)?.isSiteDownload)
                assertEquals(false, repository.getById(otherId)?.isSiteDownload)
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun verifyRecentSavedSearchUpgrade(oldVersion: Int) {
        val context = instrumentation.targetContext
        val name = "saved-search-v$oldVersion.db"
        val singleSite = """["site-a"]"""
        val multipleSites = """["site-a","site-b"]"""
        try {
            helper.createDatabase(name, oldVersion).use { db ->
                for ((id, sites) in listOf("single" to singleSite, "multiple" to multipleSites)) {
                    db.execSQL(
                        "INSERT INTO saved_searches VALUES (?, 'name', 'query', 'ALL', ?, NULL, 'NEWEST', 'ALL', '{}', 0, 50)",
                        arrayOf(id, sites),
                    )
                }
            }
            val room = RavenDatabase.build(context, name)
            try {
                room.openHelper.writableDatabase.query(
                    "SELECT baseline_site_ids FROM saved_searches ORDER BY id",
                ).use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals("[]", rows.getString(0))
                    assertTrue(rows.moveToNext())
                    assertEquals(singleSite, rows.getString(0))
                    assertFalse(rows.moveToNext())
                }
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun freshInstallIndexesTheSystemShelfAndNewWrites() = runBlocking {
        val context = instrumentation.targetContext
        val name = "raven-fresh-v10.db"
        context.deleteDatabase(name)
        val room = RavenDatabase.build(context, name)
        try {
            val search = room.libraryFtsDao()
            assertEquals("watch-later", search.search(RavenDatabase.DEFAULT_WATCH_LATER_NAME).single().targetId)
            room.openHelper.writableDatabase.execSQL(
                "INSERT INTO shelves (id, name, note, is_pinned, is_system, created_at, modified_at) " +
                    "VALUES ('s', 'Fresh shelf', '', 0, 0, 1, 1)",
            )
            assertEquals("s", search.search("fresh she").single().targetId)
            verifyLocalMetadataIndex(room)
            verifyReaderScopes(room)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun searchesTenThousandRecordsByPrefixAndChineseInfix() = runBlocking {
        val room = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, RavenDatabase::class.java).build()
        try {
            val db = room.openHelper.writableDatabase
            LibrarySearchIndex.installTriggers(db)
            db.execSQL(
                """WITH RECURSIVE rows(n) AS (VALUES (1) UNION ALL SELECT n + 1 FROM rows WHERE n < 10000)
                    INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at)
                    SELECT 's' || n, CASE n WHEN 10000 THEN '星海旅行记录' WHEN 9999 THEN 'Amber Observatory'
                        ELSE 'Collection ' || n END, '', 0, 0, NULL, 1, 1 FROM rows""".trimIndent(),
            )
            val search = room.libraryFtsDao()
            for ((query, expected) in listOf("amb obse" to "s9999", "海旅行" to "s10000")) {
                assertEquals(expected, search.search(query).single().targetId)
                val samples = LongArray(15) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val hits = search.search(query)
                    val elapsed = SystemClock.elapsedRealtimeNanos() - start
                    assertEquals(expected, hits.single().targetId)
                    elapsed
                }
                samples.sort()
                Log.i("RavenFtsTiming", "query=$query medianMs=${samples[7] / 1_000_000.0} maxMs=${samples.last() / 1_000_000.0}")
            }
        } finally {
            room.close()
        }
    }

    @Test
    fun migrateFrom16AddsQueryAlignedIndexes() {
        val context = instrumentation.targetContext
        val name = "query-indexes-v16.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 16).use { db ->
                db.execSQL(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                        "VALUES ('r34v', 'VIDEO', 'v1', 'Saved', 'https://example/v1', '', 1, '{}')",
                )
            }
            helper.runMigrationsAndValidate(name, 17, true, MIGRATION_16_17).use { db ->
                db.query("SELECT COUNT(*) FROM favorites").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(1, cursor.getInt(0))
                }
                db.query(
                    "SELECT name FROM sqlite_master WHERE type='index' " +
                        "AND name IN (?, ?) ORDER BY name",
                    arrayOf(
                        "index_download_items_status_priority_created_at",
                        "index_favorites_site_id_kind_added_at",
                    ),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("index_download_items_status_priority_created_at", cursor.getString(0))
                    assertTrue(cursor.moveToNext())
                    assertEquals("index_favorites_site_id_kind_added_at", cursor.getString(0))
                    assertFalse(cursor.moveToNext())
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun schemaCalls(): Int {
        val counts = checkNotNull(RustParsers.operationCounts()) { "Expected device-metrics" }
        val (returned, missing) = counts[507] ?: (0 to 0)
        assertEquals(0, missing)
        assertEquals(0, RustParsers.rejectedFrames()[507] ?: 0)
        return returned
    }

    private fun verifyUpgrade(oldVersion: Int) {
        val name = "raven-upgrade-from-$oldVersion.db"
        val context = instrumentation.targetContext
        context.deleteDatabase(name)
        try {
            val oldDb = if (oldVersion == 9) {
                // The exported schema omits custom FTS triggers. Run the real v9 index setup.
                helper.createDatabase(name, 8).close()
                helper.runMigrationsAndValidate(name, 9, true, MIGRATION_8_9)
            } else {
                helper.createDatabase(name, oldVersion)
            }
            oldDb.use { db ->
                db.execSQL("""
                    INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at)
                    VALUES ('s', '保留的片单', '', 0, 0, NULL, 1000, 1000)
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count)
                    VALUES ('s', 'r34v', 'v1', 'https://rule34video.com/v1', 'VIDEO', 'Demo', '', 0, 1000, 1, NULL, NULL)
                """.trimIndent())
                insertLegacyRows(db, oldVersion)
                db.execSQL("""
                    INSERT INTO reader_preferences
                    (site_id, media_id, mode, fit, start_position, crop_percent, combine_cover,
                     prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, brightness_percent)
                    VALUES ('*', '', 'STRIP', 'WIDTH', 'RESUME', 0, 0, 0, 0, 0, 1, -1),
                           ('r34v', '', 'STRIP', 'WIDTH', 'RESUME', 1, 0, 0, 0, 0, 1, -1),
                           ('r34v', 'v1', 'STRIP', 'WIDTH', 'RESUME', 2, 0, 0, 0, 0, 1, -1)
                """.trimIndent())
                if (oldVersion >= 4) {
                    db.execSQL("INSERT INTO media_likes VALUES ('r34v', 'v1', 'VIDEO', 'Demo', '', '', '', '[]', 1234)")
                }
                if (oldVersion == 6) {
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed) VALUES ('r34v', 'series-1:chapter-2', 'https://rule34video.com/g/1/', 'Serial', '', 'SERIAL_COMIC', 1, 2, 0, 1000, 0)")
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed) VALUES ('r34v', 'plain-serial', 'https://rule34video.com/g/2/', 'Plain', '', 'SERIAL_COMIC', 0, 0, 0, 1001, 0)")
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed) VALUES ('r34v', 'gallery:1', 'https://rule34video.com/g/3/', 'Gallery', '', 'COMIC', 1, 2, 0, 1002, 0)")
                } else if (oldVersion >= 7) {
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id) VALUES ('r34v', 'series-1:chapter-2', 'https://rule34video.com/g/1/', 'Serial', '', 'SERIAL_COMIC', 1, 2, 0, 1000, 0, 'series-1')")
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id) VALUES ('r34v', 'plain-serial', 'https://rule34video.com/g/2/', 'Plain', '', 'SERIAL_COMIC', 0, 0, 0, 1001, 0, NULL)")
                    db.execSQL("INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id) VALUES ('r34v', 'gallery:1', 'https://rule34video.com/g/3/', 'Gallery', '', 'COMIC', 1, 2, 0, 1002, 0, NULL)")
                }
            }
            val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
            if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
            val before = if (strict) schemaCalls() else 0
            helper.runMigrationsAndValidate(
                name, RavenDatabase.SCHEMA_VERSION, true,
                *RavenDatabase.ALL_MIGRATIONS,
            ).close()
            if (strict) assertEquals(RavenDatabase.SCHEMA_VERSION - oldVersion, schemaCalls() - before)
            val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
            try {
                val db = room.openHelper.writableDatabase
                db.query("SELECT name, title, completed, completion_changed_at, is_hidden FROM shelves JOIN shelf_items ON shelves.id = shelf_items.shelf_id").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("保留的片单", it.getString(0))
                    assertEquals("Demo", it.getString(1))
                    assertEquals(1, it.getInt(2))
                    assertTrue(it.isNull(3))
                    assertEquals(0, it.getInt(4))
                    assertFalse(it.moveToNext())
                }
                db.query("SELECT liked_at FROM media_likes").use {
                    assertEquals(oldVersion >= 4, it.moveToFirst())
                    if (oldVersion >= 4) assertEquals(1234L, it.getLong(0))
                }
                db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='series_follows'").use {
                    assertTrue(it.moveToFirst())
                }
                db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='inbox_dismissed'").use {
                    assertTrue("迁移后应存在 inbox_dismissed 墓碑表", it.moveToFirst())
                }
                db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='media_tag_overrides'").use {
                    assertTrue("迁移后应存在 media_tag_overrides 表", it.moveToFirst())
                }
                db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='novel_preferences'").use {
                    assertTrue("迁移后应存在 novel_preferences 表", it.moveToFirst())
                }
                db.query(
                    "SELECT subtitle_offset_ms FROM playback_preferences",
                ).use {
                    while (it.moveToNext()) assertEquals(0, it.getInt(0))
                }
                db.query("SELECT * FROM reader_preferences ORDER BY crop_percent").use {
                    repeat(3) { level ->
                        assertTrue(it.moveToNext())
                        assertEquals("NONE", it.getString(it.getColumnIndexOrThrow("color_filter")))
                        assertEquals(100, it.getInt(it.getColumnIndexOrThrow("color_filter_intensity")))
                        assertEquals(0, it.getInt(it.getColumnIndexOrThrow("auto_trim_margins")))
                        assertEquals(level, it.getInt(it.getColumnIndexOrThrow("crop_percent")))
                        assertEquals(80, it.getInt(it.getColumnIndexOrThrow("auto_scroll_speed_dp")))
                        assertEquals(0, it.getInt(it.getColumnIndexOrThrow("spread_page_offset")))
                        assertEquals(1, it.getInt(it.getColumnIndexOrThrow("spread_solo_wide_pages")))
                    }
                    assertFalse(it.moveToNext())
                }
                runBlocking {
                    verifyLegacyDefaults(room, oldVersion)
                    val search = room.libraryFtsDao()
                    assertEquals("s", search.search("的片单").single().targetId)
                    assertTrue(search.search("dem").any { it.source == "shelf_items" && it.targetId == "v1" })
                    db.execSQL("UPDATE shelves SET name = 'Updated Shelf' WHERE id = 's'")
                    assertTrue(search.search("的片单").isEmpty())
                    assertEquals("s", search.search("upd she").single().targetId)
                    if (oldVersion == 9) verifyLocalMetadataIndex(room)
                }
                if (oldVersion >= 6) {
                    db.query("SELECT series_id FROM reading_progress WHERE media_id = 'series-1:chapter-2'").use {
                        assertTrue(it.moveToFirst())
                        assertEquals("series-1", it.getString(0))
                    }
                    db.query("SELECT series_id FROM reading_progress WHERE media_id = 'plain-serial'").use {
                        assertTrue(it.moveToFirst())
                        assertTrue(it.isNull(0))
                    }
                    db.query("SELECT series_id FROM reading_progress WHERE media_id = 'gallery:1'").use {
                        assertTrue(it.moveToFirst())
                        assertTrue(it.isNull(0))
                    }
                }
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
    @Test
    fun migrateFrom17AddsNovelAnnotationsReadingSessionsAndReaderPaletteAnimation() {
        val context = instrumentation.targetContext
        val name = "migrate-from-17.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 17).use { db ->
                db.execSQL(
                    "INSERT INTO reader_preferences (site_id, media_id, mode, fit, start_position, crop_percent, " +
                        "combine_cover, prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, " +
                        "brightness_percent, color_filter, color_filter_intensity, auto_trim_margins, auto_scroll_speed_dp, " +
                        "spread_page_offset, spread_solo_wide_pages, spread_page_shift, tap_zone_preset, " +
                        "strip_page_gap_dp, smart_edge_background, auto_webtoon_detect) " +
                        "VALUES ('*', '', 'STRIP', 'WIDTH', 'RESUME', 0, 0, 0, 0, 0, 1, -1, 'NONE', 100, 0, 80, 0, 1, 0, 'CLASSIC', 0, 0, 1)"
                )
            }
            helper.runMigrationsAndValidate(name, 18, true, MIGRATION_17_18).use { db ->
                // Verify new columns with defaults
                db.query("SELECT background_palette, page_animation, tap_zone_actions FROM reader_preferences WHERE site_id = '*'").use { rs ->
                    assertTrue(rs.moveToFirst())
                    assertEquals("OBSIDIAN", rs.getString(0))
                    assertEquals("SLIDE", rs.getString(1))
                    assertNull(rs.getString(2))
                }
                // Verify new tables exist
                db.query("SELECT COUNT(*) FROM novel_annotations").use { rs ->
                    assertTrue(rs.moveToFirst())
                    assertEquals(0, rs.getInt(0))
                }
                db.query("SELECT COUNT(*) FROM reading_sessions").use { rs ->
                    assertTrue(rs.moveToFirst())
                    assertEquals(0, rs.getInt(0))
                }
                // Verify indexes
                db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_novel_annotations%'").use { rs ->
                    var count = 0
                    while (rs.moveToNext()) count++
                    assertEquals(2, count) // site_id_media_id_chapter_id + created_at
                }
                db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_reading_sessions%'").use { rs ->
                    var count = 0
                    while (rs.moveToNext()) count++
                    assertEquals(2, count) // media_kind_started_at + site_id_media_id_started_at
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrateFrom19AddsDownloadTagSnapshotColumn() {
        val context = instrumentation.targetContext
        val name = "download-tags-v19.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 19).use { db ->
                db.execSQL(
                    "INSERT INTO download_items (id, site_id, media_id, url, title, cover_url, kind, status, " +
                        "quality, group_name, progress_fraction, completed_units, total_units, downloaded_bytes, " +
                        "selected_pages, priority, storage_location, created_at, updated_at) " +
                        "VALUES ('r34v:v1:720p', 'r34v', 'v1', 'https://example/v1', 'Saved', '', 'VIDEO', 'COMPLETED', " +
                        "'720p', '', 1, 1, 1, 1, '[]', 0, 'PRIVATE', 1, 1)",
                )
            }
            helper.runMigrationsAndValidate(name, 20, true, MIGRATION_19_20).use { db ->
                db.query("SELECT tags_json FROM download_items WHERE id = 'r34v:v1:720p'").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("[]", cursor.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun copyDatabaseFamily(context: android.content.Context, from: String, to: String) {
        context.deleteDatabase(to)
        val source = context.getDatabasePath(from)
        val target = context.getDatabasePath(to)
        target.parentFile?.mkdirs()
        listOf("", "-wal", "-shm").forEach { suffix ->
            val file = java.io.File(source.absolutePath + suffix)
            if (file.exists()) file.copyTo(java.io.File(target.absolutePath + suffix), overwrite = true)
        }
    }

    @Test
    fun power_loss_keeps_one_complete_state() = runBlocking {
        val context = instrumentation.targetContext
        val name = "power-loss-state.db"
        val snapshot = "power-loss-snapshot.db"
        context.deleteDatabase(name)
        context.deleteDatabase(snapshot)
        fun favorites(room: RavenDatabase): List<String> =
            room.openHelper.readableDatabase.query("SELECT target_id FROM favorites ORDER BY target_id").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
        fun insert(db: androidx.sqlite.db.SupportSQLiteDatabase, id: String) {
            db.execSQL(
                "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                    "VALUES ('s', 'COMIC', '$id', '', '', '', 1, '{}')",
            )
        }
        try {
            val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
            try {
                val db = room.openHelper.writableDatabase
                insert(db, "old-a")
                insert(db, "old-b")
                assertEquals(listOf("old-a", "old-b"), favorites(room))
                db.beginTransaction()
                try {
                    insert(db, "mid-a")
                    insert(db, "mid-b")
                    // Simulated power loss before commit: the snapshot reopens as the complete old state.
                    copyDatabaseFamily(context, name, snapshot)
                    val recovered = Room.databaseBuilder(context, RavenDatabase::class.java, snapshot).build()
                    try {
                        assertEquals(listOf("old-a", "old-b"), favorites(recovered))
                    } finally {
                        recovered.close()
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                // Committed batch: the snapshot now reopens as the complete new state.
                copyDatabaseFamily(context, name, snapshot)
                val recovered = Room.databaseBuilder(context, RavenDatabase::class.java, snapshot).build()
                try {
                    assertEquals(listOf("mid-a", "mid-b", "old-a", "old-b"), favorites(recovered))
                } finally {
                    recovered.close()
                }
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
            context.deleteDatabase(snapshot)
        }
    }
}
