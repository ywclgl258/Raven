package com.raven.app.core.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineCleanupQueryTest {
    @Test
    fun protectsEveryOptedOutDownload() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            val db = room.openHelper.writableDatabase
            val ids = listOf("eligible", "favorite", "pinned-shelf", "hidden-shelf", "pinned-download", "hidden-site", "recent", "unfinished")
            for (id in ids) {
                val site = if (id == "hidden-site") "private-site" else "example"
                val pinned = if (id == "pinned-download") 1 else 0
                val updatedAt = if (id == "recent") 3_000 else 1_000
                val completed = if (id == "unfinished") 0 else 1
                db.execSQL(
                    """INSERT INTO download_items (id, site_id, media_id, url, title, cover_url, kind, status,
                        group_name, progress_fraction, completed_units, total_units, downloaded_bytes, selected_pages,
                        priority, storage_location, created_at, updated_at, pinned_keep)
                        VALUES (?, ?, ?, '', '', '', 'VIDEO', 'COMPLETED', '', 1, 1, 1, 100, '[]', 0, 'PRIVATE', 1, ?, ?)""",
                    arrayOf<Any?>(id, site, id, updatedAt, pinned),
                )
                db.execSQL(
                    """INSERT INTO watch_progress (site_id, media_id, url, title, cover_url, position_ms,
                        duration_ms, updated_at, completed) VALUES (?, ?, '', '', '', 100, 100, 1000, ?)""",
                    arrayOf<Any?>(site, id, completed),
                )
            }
            db.execSQL("INSERT INTO favorites VALUES ('example', 'VIDEO', 'favorite', '', '', '', 1, '{}')")
            db.execSQL(
                """INSERT INTO shelves (id, name, note, is_pinned, is_system, created_at, modified_at, is_hidden)
                    VALUES ('pinned', 'Keep', '', 1, 0, 1, 1, 0), ('hidden', 'Private', '', 0, 0, 1, 1, 1)""",
            )
            db.execSQL(
                """INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position,
                    added_at, completed) VALUES ('pinned', 'example', 'pinned-shelf', '', 'VIDEO', '', '', 0, 1, 1),
                    ('hidden', 'example', 'hidden-shelf', '', 'VIDEO', '', '', 0, 1, 1)""",
            )
            val dao = room.downloadItemDao()
            assertEquals(listOf("eligible"), dao.autoCleanupCandidates(2_000, listOf("private-site")).map { it.id })
            assertEquals(emptyList<String>(), dao.autoCleanupCandidates(2_000, listOf("private-site"), "hidden-shelf").map { it.id })
        } finally {
            room.close()
        }
    }
}
