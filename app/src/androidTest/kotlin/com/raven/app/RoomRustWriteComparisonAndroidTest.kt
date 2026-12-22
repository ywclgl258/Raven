package com.raven.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.RoomTransactionRunner
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P4 step 3: compare the Room write path with the Rust-owned SQLite connection on the same
 * database file. Requires `-Praven.rustPlugins=true -Praven.rustSqlite=true`.
 */
@RunWith(AndroidJUnit4::class)
class RoomRustWriteComparisonAndroidTest {
    private val selectFavorites =
        "SELECT site_id, kind, target_id, title, url, cover_url, added_at, extra FROM favorites ORDER BY added_at"

    private fun roomRows(room: RavenDatabase): List<List<String?>> =
        room.openHelper.readableDatabase.query(selectFavorites).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(List(cursor.columnCount) { index ->
                        if (cursor.isNull(index)) null else cursor.getString(index)
                    })
                }
            }
        }

    @Test
    fun room_and_rust_connection_see_the_same_favorite_rows() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "p4-room-rust-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        try {
            val favorite = FavoriteItem(
                siteId = SiteId.NHENTAI,
                targetId = "a",
                kind = FavoriteKind.COMIC,
                title = "Orbit",
                url = "https://example.invalid/a",
                coverUrl = "https://example.invalid/a.jpg",
                addedAt = 1,
                extra = mapOf("a" to "b"),
            )
            val before = runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    FavoriteRepository(room.favoriteDao(), RoomTransactionRunner(room)).add(favorite)
                    roomRows(room)
                } finally {
                    room.close()
                }
            }
            assertEquals(1, before.size)
            assertEquals(
                listOf(
                    "nhentai",
                    "COMIC",
                    "a",
                    "Orbit",
                    "https://example.invalid/a",
                    "https://example.invalid/a.jpg",
                    "1",
                ),
                before.single().take(7),
            )

            NativeSqliteConnection.open(file.absolutePath).use { rust ->
                assertEquals(before, rust.query(selectFavorites).map { row -> row.map { it?.toString() } })
                val changed = rust.execute(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                    listOf("nhentai", "COMIC", "b", "From Rust", "", "", 2L, "{}"),
                )
                assertEquals(1, changed)
                assertEquals(listOf("favorites"), rust.takeCommittedChanges())
                assertEquals(2, rust.query(selectFavorites).size)
            }

            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    val favorites = FavoriteRepository(room.favoriteDao(), RoomTransactionRunner(room))
                        .observeBySiteAndKind(SiteId.NHENTAI, FavoriteKind.COMIC)
                        .first()
                    assertEquals(listOf("b", "a"), favorites.map { it.targetId })
                    assertEquals("From Rust", favorites.first().title)
                    assertTrue(favorites.first().extra.isEmpty())
                } finally {
                    room.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
