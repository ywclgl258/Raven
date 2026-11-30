package com.raven.app.core.database

import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RavenDatabaseMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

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

    private fun verifyUpgrade(oldVersion: Int) {
        val name = "raven-upgrade-from-$oldVersion.db"
        val context = instrumentation.targetContext
        context.deleteDatabase(name)
        try {
            val oldDb = if (oldVersion == 9) {
                // The exported schema omits custom FTS triggers. Run the real v9 index setup.
                helper.createDatabase(name, 8).close()
                helper.runMigrationsAndValidate(name, 9, true, RavenDatabase.MIGRATION_8_9)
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
            helper.runMigrationsAndValidate(
                name, RavenDatabase.SCHEMA_VERSION, true,
                RavenDatabase.MIGRATION_1_2, RavenDatabase.MIGRATION_2_3,
                RavenDatabase.MIGRATION_3_4, RavenDatabase.MIGRATION_4_5, RavenDatabase.MIGRATION_5_6, RavenDatabase.MIGRATION_6_7, RavenDatabase.MIGRATION_7_8,
                RavenDatabase.MIGRATION_8_9, RavenDatabase.MIGRATION_9_10,
                RavenDatabase.MIGRATION_10_11,
            ).close()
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

    private fun insertLegacyRows(db: SupportSQLiteDatabase, oldVersion: Int) {
        db.execSQL(
            """
            INSERT INTO smart_shelves (id, name, rule, is_pinned, created_at)
            VALUES ('legacy-smart', 'Recent works', 'RECENT', 0, 1000)
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO time_bookmarks (id, site_id, media_id, url, title, cover_url, position_ms,
                                        duration_ms, label, group_name, created_at)
            VALUES ('legacy-bookmark', 'r34v', 'v1', '', 'Saved clip', '', 500, 1000, '', '', 1000)
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO download_items (id, site_id, media_id, url, title, cover_url, kind, status,
                                        group_name, progress_fraction, completed_units, total_units,
                                        downloaded_bytes, selected_pages, priority, storage_location,
                                        created_at, updated_at)
            VALUES ('legacy-download', 'r34v', 'v1', '', 'Offline clip', '', 'VIDEO', 'COMPLETED',
                    '', 1.0, 1, 1, 100, '[]', 0, 'PRIVATE', 1000, 1000)
            """.trimIndent(),
        )
        if (oldVersion >= 6) {
            db.execSQL(
                """
                INSERT INTO series_follows (site_id, series_id, title, url, cover_url, created_at, seen_chapter_ids)
                VALUES ('r34v', 'series-1', 'Followed series', '', '', 1000, '["chapter-1"]')
                """.trimIndent(),
            )
        }
    }

    private suspend fun verifyLegacyDefaults(room: RavenDatabase, oldVersion: Int) {
        val smartShelf = requireNotNull(room.smartShelfDao().getById("legacy-smart"))
        assertEquals("", smartShelf.filterJson)
        assertTrue(smartShelf.toDomain().filterSpec.isEmpty)
        val bookmark = requireNotNull(room.timeBookmarkDao().getById("legacy-bookmark"))
        assertEquals(500L, bookmark.positionMs)
        assertNull(bookmark.endPositionMs)
        val download = requireNotNull(room.downloadItemDao().getById("legacy-download"))
        assertFalse(download.pinnedKeep)
        if (oldVersion >= 6) {
            val dao = room.seriesFollowDao()
            val follow = requireNotNull(dao.getOne("r34v", "series-1"))
            assertFalse(follow.autoDownload)
            assertEquals(listOf("chapter-1"), follow.seenChapterIds)
            dao.setAutoDownload("r34v", "series-1", true)
            assertEquals(follow.copy(autoDownload = true), dao.getOne("r34v", "series-1"))
        }
    }

    private suspend fun verifyLocalMetadataIndex(room: RavenDatabase) {
        val metadata = LocalMediaMetadata(
            localId = "local-book",
            title = "Winter Archive",
            author = "Mira Jones",
            series = "Night Garden",
            language = "Japanese",
            tags = listOf("full color", "凌空决战"),
            customCoverPage = 3,
            updatedAt = 1200,
        )
        val dao = room.localMediaMetadataDao()
        val search = room.libraryFtsDao()
        dao.upsert(metadata.toEntity())
        assertEquals(metadata, dao.getById(metadata.localId)?.toDomain())
        for (query in listOf("winter arc", "mira jo", "night gar", "japan", "full col", "空决")) {
            val hit = search.search(query).single()
            assertEquals("local_media_metadata", hit.source)
            assertEquals(SiteId.LOCAL.value, hit.siteId)
            assertEquals(metadata.localId, hit.mediaId)
            assertEquals("", hit.url)
        }
        dao.upsert(metadata.copy(author = null, tags = listOf("moonscape")).toEntity())
        assertTrue(search.search("mira jo").isEmpty())
        assertTrue(search.search("空决").isEmpty())
        assertEquals(metadata.localId, search.search("moonsc").single().targetId)
        dao.deleteById(metadata.localId)
        assertTrue(search.search("moonsc").isEmpty())
    }

    private suspend fun verifyReaderScopes(room: RavenDatabase) {
        val dao = room.readerPreferencesDao()
        val global = ReaderPreferences(autoScrollSpeedDp = 100, spreadSoloWidePages = false)
        val site = global.copy(siteId = SiteId.R34V, autoScrollSpeedDp = 120, spreadPageOffset = 1)
        val book = site.copy(mediaId = "book", autoScrollSpeedDp = 160, spreadSoloWidePages = true)
        dao.upsertAll(listOf(global, site, book).map { it.toEntity() })

        assertEquals(global, dao.getEffective(SiteId.EHENTAI.value, "other")?.toDomain())
        assertEquals(site, dao.getEffective(SiteId.R34V.value, "other")?.toDomain())
        assertEquals(book, dao.getEffective(SiteId.R34V.value, "book")?.toDomain())
    }
}
