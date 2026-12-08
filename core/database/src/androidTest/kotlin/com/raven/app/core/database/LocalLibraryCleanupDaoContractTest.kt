package com.raven.app.core.database

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression tests for the atomic cascade delete used when removing an imported local book.
 * The DAO batch + transaction must remove every dangling reference, keep unrelated rows, touch only
 * affected shelves, and roll back completely when any statement fails.
 */
@RunWith(AndroidJUnit4::class)
class LocalLibraryCleanupDaoContractTest {

    private lateinit var room: RavenDatabase
    private val local = SiteId.LOCAL.value
    private val target = "book-1"
    private val other = "book-2"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        room.close()
    }

    private suspend fun seed() {
        room.favoriteDao().upsertAll(
            listOf(
                FavoriteEntity(local, FavoriteKind.COMIC, target, "target", "", "", 1, emptyMap()),
                FavoriteEntity(local, FavoriteKind.TAG, target, "tag", "", "", 2, emptyMap()),
                FavoriteEntity(local, FavoriteKind.COMIC, other, "other", "", "", 3, emptyMap()),
            ),
        )
        room.imageFavoriteDao().upsertAll(
            listOf(
                ImageFavoriteEntity("img-1", local, target, "target", "p", "i", 1, 1),
                ImageFavoriteEntity("img-2", local, other, "other", "p", "i", 1, 2),
            ),
        )
        room.pageBookmarkDao().upsertAll(
            listOf(
                PageBookmarkEntity("pb-1", local, target, "", "t", "", 1, 2, 0, "", 1),
                PageBookmarkEntity("pb-2", local, other, "", "t", "", 1, 2, 0, "", 2),
            ),
        )
        room.timeBookmarkDao().upsertAll(
            listOf(
                TimeBookmarkEntity("tb-1", local, target, "", "t", "", 1000, 2000, "a", "", 1),
                TimeBookmarkEntity("tb-2", local, other, "", "t", "", 1000, 2000, "b", "", 2),
            ),
        )
        room.watchProgressDao().upsertAll(
            listOf(
                WatchProgressEntity(local, target, "", "t", "", 1, 2, 1, false, null),
                WatchProgressEntity(local, other, "", "t", "", 1, 2, 2, false, null),
            ),
        )
        room.readingProgressDao().upsertAll(
            listOf(
                ReadingProgressEntity(local, target, "", "t", "", MediaKind.COMIC, 1, 2, 0, 1, false),
                ReadingProgressEntity(local, other, "", "t", "", MediaKind.COMIC, 1, 2, 0, 2, false),
            ),
        )
        room.shelfDao().upsertAll(
            listOf(
                ShelfEntity("s1", "one", "", false, false, null, 1, 10),
                ShelfEntity("s2", "two", "", false, false, null, 1, 20),
            ),
        )
        room.shelfItemDao().upsertAll(
            listOf(
                shelfItem("s1", target, 0),
                shelfItem("s2", other, 0),
            ),
        )
    }

    private fun shelfItem(shelfId: String, mediaId: String, position: Int) = ShelfItemEntity(
        shelfId = shelfId,
        siteId = local,
        mediaId = mediaId,
        url = "",
        kind = MediaKind.COMIC,
        title = mediaId,
        coverUrl = "",
        position = position,
        addedAt = 1,
        completed = false,
        durationSeconds = null,
        pageCount = 2,
    )

    private suspend fun runCleanup(touchAt: Long) {
        val dao = room.localLibraryCleanupDao()
        room.withTransaction {
            dao.deleteMediaFavorites(local, target)
            dao.deleteImageFavorites(local, target)
            dao.deletePageBookmarks(local, target)
            dao.deleteTimeBookmarks(local, target)
            dao.deleteWatchProgress(local, target)
            dao.deleteReadingProgress(local, target)
            val shelfIds = dao.containingShelfIds(local, target)
            if (dao.deleteShelfItems(local, target) > 0) {
                shelfIds.forEach { dao.touchShelfModifiedAt(it, touchAt) }
            }
        }
    }

    @Test
    fun cascadeRemovesEveryDanglingReferenceAndKeepsUnrelatedRows() = runBlocking {
        seed()

        runCleanup(touchAt = 123L)

        val favorites = room.favoriteDao().observeAll().first()
        assertEquals(
            "only the media-work favorite of the deleted book is removed",
            listOf(FavoriteKind.TAG to target, FavoriteKind.COMIC to other).sortedBy { it.first.name },
            favorites.map { it.kind to it.targetId }.sortedBy { it.first.name },
        )
        assertEquals(listOf("img-2"), room.imageFavoriteDao().observeAll().first().map { it.id })
        assertEquals(listOf("pb-2"), room.pageBookmarkDao().observeAll().first().map { it.id })
        assertEquals(listOf("tb-2"), room.timeBookmarkDao().observeAll().first().map { it.id })
        assertEquals(listOf(other), room.watchProgressDao().observeAll().first().map { it.mediaId })
        assertEquals(listOf(other), room.readingProgressDao().observeAll().first().map { it.mediaId })
        assertEquals(listOf("s2" to other), room.shelfItemDao().observeAll().first().map { it.shelfId to it.mediaId })

        assertEquals("only the affected shelf is touched", 123L, room.shelfDao().getById("s1")!!.modifiedAt)
        assertEquals("unaffected shelf keeps its timestamp", 20L, room.shelfDao().getById("s2")!!.modifiedAt)
    }

    @Test
    fun failureInsideTheTransactionRollsBackEveryDelete() = runBlocking {
        seed()
        val dao = room.localLibraryCleanupDao()

        val failure = runCatching {
            room.withTransaction {
                dao.deleteMediaFavorites(local, target)
                dao.deleteImageFavorites(local, target)
                dao.deletePageBookmarks(local, target)
                dao.deleteTimeBookmarks(local, target)
                dao.deleteWatchProgress(local, target)
                dao.deleteReadingProgress(local, target)
                error("simulated failure before shelf bookkeeping")
            }
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals(3, room.favoriteDao().observeAll().first().size)
        assertEquals(2, room.imageFavoriteDao().observeAll().first().size)
        assertEquals(2, room.pageBookmarkDao().observeAll().first().size)
        assertEquals(2, room.timeBookmarkDao().observeAll().first().size)
        assertEquals(2, room.watchProgressDao().observeAll().first().size)
        assertEquals(2, room.readingProgressDao().observeAll().first().size)
        assertEquals(2, room.shelfItemDao().observeAll().first().size)
        assertEquals(10L, room.shelfDao().getById("s1")!!.modifiedAt)
    }

    @Test
    fun mediaFavoriteDeleteOnlyCoversMediaWorkKinds() = runBlocking {
        room.favoriteDao().upsertAll(
            FavoriteKind.entries.map { kind ->
                FavoriteEntity(local, kind, target, kind.name, "", "", 1, emptyMap())
            },
        )

        val deleted = room.localLibraryCleanupDao().deleteMediaFavorites(local, target)

        assertEquals("VIDEO, COMIC, PHOTO, AUDIO and NOVEL only", 5, deleted)
        assertEquals(
            listOf(FavoriteKind.AUTHOR, FavoriteKind.CHARACTER, FavoriteKind.TAG),
            room.favoriteDao().observeAll().first().map { it.kind }.sortedBy { it.name },
        )
    }
}
