package com.raven.app.core.database

import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.ImageFavoriteLimitReachedException
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalDataRetentionTest {
    @Test
    fun `new anchors prune only their site and keep distinct language keys`() = runTest {
        val db = FakeRavenDb()
        val repo = BrowsePositionRepository(db.browsePositions, db.transactionRunner)
        val otherSite = BrowsePosition("home:hitomi:ENGLISH", SiteId.HITOMI, "42", 2, updatedAt = 1)
        val default = BrowsePosition("default:resume", workId = "42", throughPage = 2, updatedAt = 2)
        repo.save(otherSite)
        repo.save(default)

        repeat(31) { index ->
            repo.save(BrowsePosition("browse:nhentai:$index", SiteId.NHENTAI, "42", 2, updatedAt = 3L + index))
        }
        val english = otherSite.copy(positionKey = "home:nhentai:ENGLISH", siteId = SiteId.NHENTAI, updatedAt = 34)
        val chinese = english.copy(positionKey = "home:nhentai:CHINESE", throughPage = 4, updatedAt = 35)
        repo.save(english)
        repo.save(chinese)

        assertEquals(32, repo.observeAll().first().count { it.siteId == SiteId.NHENTAI })
        assertEquals(english, repo.get(english.positionKey))
        assertEquals(chinese, repo.get(chinese.positionKey))
        assertEquals(otherSite, repo.get(otherSite.positionKey))
        assertEquals(default, repo.get(default.positionKey))
        assertNull(repo.get("browse:nhentai:0"))
    }

    @Test
    fun `default and local anchors each use a separate retention scope`() = runTest {
        val db = FakeRavenDb()
        val repo = BrowsePositionRepository(db.browsePositions, db.transactionRunner, maxPositions = 1)
        val live = BrowsePosition("home:hitomi:ENGLISH", SiteId.HITOMI, "42", 2, updatedAt = 1)
        val local = live.copy(positionKey = "local:resume", siteId = SiteId.LOCAL, updatedAt = 2)
        val default = live.copy(positionKey = "default:resume", siteId = null, updatedAt = 3)
        repo.save(live)
        repo.save(local)
        repo.save(default)

        val nextDefault = default.copy(positionKey = "default:recent", updatedAt = 4)
        repo.save(nextDefault)
        assertEquals(listOf(nextDefault, local, live), repo.observeAll().first())

        val nextLocal = local.copy(positionKey = "local:recent", updatedAt = 5)
        repo.save(nextLocal)
        assertEquals(listOf(nextLocal, nextDefault, live), repo.observeAll().first())
    }

    @Test
    fun `a full image collection rejects new pages and permits edits and removal`() = runTest {
        val db = FakeRavenDb()
        val repo = BookmarkRepository(db.pageBookmarks, db.timeBookmarks, db.imageFavorites, db.transactionRunner, maxImageFavorites = 2)
        val oldest = repo.saveImageFavorite(favorite("shared-id", SiteId.NHENTAI, addedAt = 1))
        val otherSite = repo.saveImageFavorite(oldest.copy(siteId = SiteId.HITOMI, addedAt = 2))
        assertNotEquals(oldest.id, otherSite.id)
        assertEquals(listOf(otherSite, oldest), repo.observeImageFavorites().first())

        val rejected = oldest.copy(siteId = SiteId.JMCOMIC, addedAt = 3)
        val saveError = runCatching { repo.saveImageFavorite(rejected) }.exceptionOrNull()
        assertEquals(2, (saveError as? ImageFavoriteLimitReachedException)?.limit)
        val toggleError = runCatching { repo.toggleImageFavorite(rejected) }.exceptionOrNull()
        assertEquals(2, (toggleError as? ImageFavoriteLimitReachedException)?.limit)
        assertEquals(listOf(otherSite, oldest), repo.observeImageFavorites().first())

        val edit = oldest.copy(id = otherSite.id, mediaTitle = "Edited title", pageIndex = 0, addedAt = 4)
        val edited = repo.saveImageFavorite(edit)
        assertEquals(edit.copy(id = oldest.id, pageIndex = 1), edited)
        assertEquals(listOf(edited, otherSite), repo.observeImageFavorites().first())

        assertFalse(repo.toggleImageFavorite(otherSite.copy(id = oldest.id)))
        assertEquals(listOf(edited), repo.observeImageFavorites().first())
        assertTrue(repo.toggleImageFavorite(rejected))
        val added = repo.observeImageFavoritesForMedia(rejected.siteId, rejected.mediaId).first().single()
        assertNotEquals(edited.id, added.id)
        assertEquals(rejected.copy(id = added.id), added)
        assertEquals(listOf(edited, added), repo.observeImageFavorites().first())
    }

    @Test
    fun `restore keeps old local favorites and fills the remaining space with the newest incoming page`() {
        val oldest = favorite("shared-id", SiteId.NHENTAI, addedAt = 1)
        val limit = RavenBackupPayload.MAX_IMAGE_FAVORITES
        val localRows = List(limit - 1) { index ->
            if (index == 0) oldest else oldest.copy(id = "local-$index", mediaId = "media-$index", addedAt = 1L + index)
        }
        val update = localRows[1].copy(id = "backup-update", mediaTitle = "Updated title", addedAt = 30_000)
        val otherSite = oldest.copy(siteId = SiteId.HITOMI, addedAt = 30_002)
        val overflow = oldest.copy(id = "backup-overflow", siteId = SiteId.JMCOMIC, addedAt = 30_001)
        val merged = BackupMerger.merge(
            local = RavenBackupPayload(exportedAt = 1, imageFavorites = localRows),
            incoming = RavenBackupPayload(exportedAt = 2, imageFavorites = listOf(update, otherSite, overflow)),
            now = 3,
        ).imageFavorites

        assertEquals(limit, merged.size)
        val byId = merged.associateBy(ImageFavorite::id)
        assertEquals(limit, byId.size)
        assertTrue(localRows.all { it.id in byId })
        assertEquals(oldest, byId[oldest.id])
        assertEquals(update.copy(id = localRows[1].id), byId[localRows[1].id])
        assertFalse(merged.any { it.siteId == overflow.siteId })
        val imported = merged.single { it.siteId == otherSite.siteId }
        assertNotEquals(oldest.id, imported.id)
        assertEquals(otherSite.copy(id = imported.id), imported)
    }

    private fun favorite(id: String, siteId: SiteId, addedAt: Long) = ImageFavorite(
        id = id,
        siteId = siteId,
        mediaId = "42",
        mediaTitle = "Gallery",
        pageUrl = "",
        imageUrl = "",
        pageIndex = 1,
        addedAt = addedAt,
    )
}
