package com.raven.app.core.database

import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TagTranslationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCollectionsMergeTest {
    private val empty = RavenBackupPayload(exportedAt = 1L)

    @Test
    fun preferenceKeysRemainStableWhenBlankMediaIdsAreSanitized() {
        val local = empty.copy(
            readerPreferences = listOf(ReaderPreferences(mediaId = "  "), ReaderPreferences(mediaId = "chapter")),
            playbackPreferences = listOf(PlaybackPreferences(), PlaybackPreferences(siteId = SiteId.R34V)),
        )
        val remote = empty.copy(
            readerPreferences = listOf(ReaderPreferences(cropPercent = 37)),
            playbackPreferences = listOf(PlaybackPreferences(defaultSpeed = 7f)),
        )
        val merged = BackupMerger.merge(local, remote)
        assertEquals(listOf(null, "chapter"), merged.readerPreferences.map { it.mediaId })
        assertEquals(20, merged.readerPreferences.first().cropPercent)
        assertEquals(listOf(3f, 1f), merged.playbackPreferences.map { it.defaultSpeed })
    }

    @Test
    fun subscriptionsRespectLocalSortOrderAndInheritFieldsAcrossDuplicates() {
        val base = TagSubscription(SiteId.R34V, "one", "one", "", sortOrder = 5, createdAt = 12, nextCheckAfterMs = 20)
        val second = base.copy(slug = "two", label = "Two", sortOrder = 2)
        val otherSite = base.copy(siteId = SiteId.NHENTAI)
        val local = empty.copy(tagSubscriptions = listOf(base.copy(sortOrder = 8, label = "skip"), base, second))
        val remote = empty.copy(
            tagSubscriptions = listOf(
                otherSite,
                base.copy(label = "", url = "first", createdAt = 3, lastCheckedAt = 9),
                base.copy(label = "One", url = "second", createdAt = 8, avgUpdateIntervalMs = 25, nextCheckAfterMs = 30),
            ),
        )
        assertEquals(
            listOf(
                second.copy(sortOrder = 0),
                base.copy(label = "One", url = "first", sortOrder = 1, createdAt = 3, lastCheckedAt = 9, avgUpdateIntervalMs = 25),
                otherSite.copy(sortOrder = 0),
            ),
            BackupMerger.merge(local, remote).tagSubscriptions,
        )
    }

    @Test
    fun followsPreserveDistinctChapterOrderOnlyOnCollisionAndUseLastLocalRecord() {
        val base = SeriesFollow(SiteId.NHENTAI, "id", "Title", "", createdAt = 10, seenChapterIds = listOf("a", "a"))
        val other = base.copy(siteId = SiteId.R34V)
        val local = empty.copy(seriesFollows = listOf(base.copy(title = "unused"), base, other))
        val remote = empty.copy(
            seriesFollows = listOf(
                base.copy(
                    title = "New",
                    url = "page",
                    coverUrl = "cover",
                    createdAt = 4,
                    lastCheckedAt = 18,
                    seenChapterIds = listOf("b", "a", "c"),
                    autoDownload = true,
                    avgUpdateIntervalMs = 6,
                ),
            ),
        )
        val expected = remote.seriesFollows.single().copy(title = "Title", seenChapterIds = listOf("a", "b", "c"))
        assertEquals(listOf(expected, other), BackupMerger.merge(local, remote).seriesFollows)
    }

    @Test
    fun incomingPageZeroCannotStealAnotherLocalImageIdentity() {
        val base = ImageFavorite("local", SiteId.NHENTAI, "id", "Title", "page", "old", 1, 10)
        val other = base.copy(id = "other", pageIndex = 2, addedAt = 7)
        val incoming = base.copy(id = "other", mediaTitle = "", imageUrl = "new", pageIndex = 0)
        val third = base.copy(pageIndex = 3, addedAt = 14)
        val result = BackupMerger.merge(
            empty.copy(imageFavorites = listOf(base, other)),
            empty.copy(imageFavorites = listOf(incoming, third)),
        ).imageFavorites
        assertEquals(3, result.size)
        assertTrue(result.first().id.isNotBlank() && result.first().id !in setOf("local", "other"))
        assertEquals(third, result.first().copy(id = third.id))
        assertEquals(listOf(base.copy(imageUrl = "new"), other), result.drop(1))
    }

    @Test
    fun smartShelfUsesLastDefinitionWhileTranslationUsesRecencyThenIncoming() {
        val pinned = SmartShelf("p", "Pinned", SmartShelfRule.RECENT, isPinned = true)
        val item = SmartShelf("s", "Shelf", SmartShelfRule.UNFINISHED, createdAt = 9)
        val replacement = item.copy(name = "Restored", createdAt = 3)
        val tag = TagTranslationEntry(rawSlug = "tag", chineseName = "旧", updatedAt = 5)
        val translated = tag.copy(chineseName = "新")
        val local = empty.copy(smartShelves = listOf(item, pinned), customTagTranslations = listOf(tag))
        val incoming = empty.copy(
            smartShelves = listOf(replacement),
            customTagTranslations = listOf(translated, tag.copy(updatedAt = 4)),
        )
        val merged = BackupMerger.merge(local, incoming)
        assertEquals(listOf(pinned, replacement), merged.smartShelves)
        assertEquals(listOf(translated), merged.customTagTranslations)
    }
}
