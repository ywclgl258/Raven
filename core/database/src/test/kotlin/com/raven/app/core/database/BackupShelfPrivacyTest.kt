package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class BackupShelfPrivacyTest {
    private val item = ShelfItem("private", SiteId.NHENTAI, "book", "url", MediaKind.COMIC, "Book")
    private val incoming = RavenBackupPayload(
        exportedAt = 1L,
        shelves = listOf(Shelf(item.shelfId, "Private", isHidden = true)),
        shelfItems = listOf(item),
        favorites = listOf(FavoriteItem(item.siteId, item.mediaId, FavoriteKind.COMIC, item.title, item.url, addedAt = 1L)),
    )

    private fun fullLibrary() = RavenBackupPayload(
        exportedAt = 1L,
        shelves = listOf(Shelf(Shelf.WATCH_LATER_ID, "稍后看", isSystem = true)) +
            List(RavenBackupPayload.MAX_SHELVES - 1) { Shelf("local-$it", "Local") },
    )

    @Test
    fun lastSlotProtectsPrivateMembershipBeforePinnedPublicShelf() {
        assumeTrue(RustParsers.load())
        val full = fullLibrary()
        assertThrows(IllegalArgumentException::class.java) { BackupMerger.merge(full, incoming) }
        val merged = BackupMerger.merge(
            full.copy(shelves = full.shelves.dropLast(1)),
            incoming.copy(shelves = incoming.shelves + Shelf("pinned", "Pinned", isPinned = true)),
        )
        assertTrue(merged.shelves.single { it.id == item.shelfId }.isHidden)
        assertFalse(merged.shelves.any { it.id == "pinned" })
        assertEquals(incoming.shelfItems, merged.shelfItems)
    }

    @Test
    fun hiddenMembershipOverflowRejectsBothPacketAndLargeCollectionMerges() {
        assumeTrue(RustParsers.load())
        val items = List(RavenBackupPayload.MAX_ITEMS_PER_SHELF) { item.copy(mediaId = "local-$it", position = it) }
        val local = RavenBackupPayload(
            exportedAt = 1L,
            shelves = listOf(Shelf(item.shelfId, "Local", modifiedAt = 2L)),
            shelfItems = items,
        )
        assertThrows(IllegalArgumentException::class.java) { BackupMerger.merge(local, incoming) }
        val over = incoming.copy(shelfItems = items.dropLast(1) + item)
        assertThrows(IllegalArgumentException::class.java) { BackupMerger.merge(local, over) }
        val replay = BackupMerger.merge(local, incoming.copy(shelfItems = items))
        assertTrue(replay.shelves.single { it.id == item.shelfId }.isHidden)
        assertEquals(items, replay.shelfItems)
    }

    @Test
    fun nativeFailureToKeepHiddenShelfRollsBackFavoriteAndJournal() {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val repository = BackupDataRepository(
                BackupDaos(),
                SettingsDataStore(InMemoryPreferencesDataStore()),
                RustConnectionTransactionRunner(connection),
            )
            val full = fullLibrary()
            runBlocking { repository.applyBackup(full) }
            assertThrows(IllegalStateException::class.java) { runBlocking { repository.applyBackup(incoming) } }
            runBlocking {
                assertFalse(repository.recoverPendingSettings())
                val snapshot = repository.exportPayload()
                assertEquals(full.shelves.map { it.id }.toSet(), snapshot.shelves.map { it.id }.toSet())
                assertTrue(snapshot.favorites.isEmpty())
                assertTrue(snapshot.shelfItems.isEmpty())
            }
        }
    }
}
