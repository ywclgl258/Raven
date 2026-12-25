package com.raven.app.core.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.model.FeedEvent
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the v18 -> v19 migration that adds the device-local `feed_events` log. */
@RunWith(AndroidJUnit4::class)
class FeedEventMigrationTest {
    @Test
    fun migrateFrom18AddsFeedEventsAndKeepsLibraryRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "feed-events-v18.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 18).use { db ->
                db.execSQL(
                    "INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at) " +
                        "VALUES ('s', '保留的片单', '', 0, 1, NULL, 1000, 1000)",
                )
            }
            helper.runMigrationsAndValidate(name, 19, true, MIGRATION_18_19).use { db ->
                db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'feed_events'")
                    .use { cursor ->
                        assertTrue("feed_events 表应存在", cursor.moveToFirst())
                    }
                db.query("SELECT name FROM shelves WHERE id = 's'")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals("保留的片单", cursor.getString(0))
                    }
            }

            val room = buildTestRavenDatabase(context, name)
            try {
                val repository = FeedEventRepository(
                    dao = room.feedEventDao(),
                    transactionRunner = TestRoomTransactionRunner(room),
                    clock = { 1_000L },
                )
                repository.record(FeedEvent(SiteId.R34V, "v1"))
                repository.flush()
                assertEquals(1, repository.count())
                assertEquals(setOf("r34v:v1"), repository.exposedKeys(since = 0L))
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private val helper: androidx.room.testing.MigrationTestHelper =
        androidx.room.testing.MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            RavenDatabase::class.java,
            emptyList(),
            androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory(),
        )
}