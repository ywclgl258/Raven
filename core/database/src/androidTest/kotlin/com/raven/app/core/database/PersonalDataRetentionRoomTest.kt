package com.raven.app.core.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.ImageFavoriteLimitReachedException
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.restoreFavorites
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalDataRetentionRoomTest {
    @Test
    fun pruningOlderAnchorsLeavesOtherSitesAndTheDefaultScope() = withDatabase { room ->
        val repo = BrowsePositionRepository(room.browsePositionDao(), RoomTransactionRunner(room), maxPositions = 1)
        val oldest = BrowsePosition("home:nhentai:ENGLISH", SiteId.NHENTAI, "42", 2, updatedAt = 3)
        val otherSite = oldest.copy(positionKey = "home:hitomi:ENGLISH", siteId = SiteId.HITOMI, updatedAt = 1)
        val default = oldest.copy(positionKey = "default:resume", siteId = null, updatedAt = 2)
        val newest = oldest.copy(positionKey = "home:nhentai:CHINESE", updatedAt = 4)
        repo.save(otherSite)
        repo.save(default)
        repo.save(oldest)
        repo.save(newest)

        assertNull(repo.get(oldest.positionKey))
        assertEquals(listOf(newest, default, otherSite), repo.observeAll().first())
    }

    @Test
    fun onlyOneWriterCanFillTheLastFavoriteSlot() = withDatabase { room ->
        val repo = BookmarkRepository(
            room.pageBookmarkDao(), room.timeBookmarkDao(), room.imageFavoriteDao(), RoomTransactionRunner(room),
            maxImageFavorites = 2,
        )
        val existing = ImageFavorite("existing", SiteId.NHENTAI, "42", "Gallery", "", "", pageIndex = 1, addedAt = 1)
        repo.saveImageFavorite(existing)
        val candidates = listOf(
            existing.copy(siteId = SiteId.HITOMI, addedAt = 2),
            existing.copy(siteId = SiteId.JMCOMIC, addedAt = 3),
        )

        withTimeout(5_000) {
            val results = candidates.map { candidate ->
                async { runCatching { repo.toggleImageFavorite(candidate) } }
            }.awaitAll()
            assertEquals(1, results.count { it.getOrNull() == true })
            assertEquals(listOf(2), results.mapNotNull { (it.exceptionOrNull() as? ImageFavoriteLimitReachedException)?.limit })

            val favorites = repo.observeImageFavorites().first()
            val winner = candidates[results.indexOfFirst { it.getOrNull() == true }]
            assertEquals(2, favorites.size)
            assertTrue(existing in favorites)
            assertEquals(winner.siteId, favorites.single { it.id != existing.id }.siteId)
        }
    }

    @Test
    fun restoringFavoritesKeepsLocalFolderMemberships() = withDatabase { room ->
        val favorite = FavoriteItem(SiteId.NHENTAI, "m", FavoriteKind.COMIC, "title", "", addedAt = 1)
        val folders = room.favoriteFolderDao()
        val dao = room.favoriteDao()
        dao.restoreFavorites(listOf(favorite))
        val members = listOf("a", "b").map { id ->
            folders.upsertFolder(FavoriteFolderEntity(id, id, 0, 1L, 1L))
            FavoriteFolderItemEntity(id, favorite.siteId.value, favorite.kind, favorite.targetId, 1L)
        }
        folders.insertMemberships(members)
        folders.upsertFolder(FavoriteFolderEntity("empty", "empty", 2, 1L, 1L))
        repeat(2) {
            RoomTransactionRunner(room).runWithoutFtsTriggers { dao.restoreFavorites(listOf(favorite.copy(title = "updated"))) }
        }
        assertEquals(setOf("a", "b", "empty"), folders.getFolders().map { it.id }.toSet())
        assertEquals(members.toSet(), folders.observeAllMemberships().first().toSet())
        assertEquals("updated", dao.getAll().single().title)
    }

    @Test
    fun readingTimesUseTheRequestedKindAndTimeWindowForBothTitleAndSum() = withDatabase { room ->
        val repo = ReadingSessionRepository(room.readingSessionDao())
        val site = SiteId.MANGACOPY
        repo.record(site, "book", "Before", ReadingSessionKind.COMIC, 99, 900)
        repo.record(site, "book", "Visible", ReadingSessionKind.COMIC, 100, 10)
        repo.record(site, "book", "", ReadingSessionKind.COMIC, 110, 20)
        repo.record(site, "book", "Novel", ReadingSessionKind.NOVEL, 120, 40)
        val comic = repo.topBooks(ReadingSessionKind.COMIC, since = 100).first().single()
        assertEquals(30L, comic.totalDurationMs)
        assertEquals("Visible", comic.mediaTitle)
        assertEquals("", repo.topBooks(ReadingSessionKind.COMIC, since = 110).first().single().mediaTitle)
    }

    private fun withDatabase(block: suspend (RavenDatabase) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            block(room)
        } finally {
            room.close()
        }
    }
}
