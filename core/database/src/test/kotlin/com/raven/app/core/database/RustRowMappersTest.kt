package com.raven.app.core.database

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagTranslationSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RustRowMappersTest {
    @Test
    fun normalizeSqlArgsConvertsSupportedTypesAndRejectsUnknown() {
        val bytes = byteArrayOf(1, 2, 3)
        val result = normalizeSqlArgs(
            arrayOf(
                null,
                true,
                false,
                4.toByte(),
                5.toShort(),
                6,
                7L,
                1.5f,
                2.5,
                "text",
                bytes,
                MediaKind.COMIC,
            ),
        )
        assertNull(result[0])
        assertEquals(1L, result[1])
        assertEquals(0L, result[2])
        assertEquals(4L, result[3])
        assertEquals(5L, result[4])
        assertEquals(6L, result[5])
        assertEquals(7L, result[6])
        assertEquals(1.5, result[7])
        assertEquals(2.5, result[8])
        assertEquals("text", result[9])
        assertArrayEquals(bytes, result[10] as ByteArray)
        assertEquals("COMIC", result[11])

        assertThrows(IllegalStateException::class.java) {
            normalizeSqlArgs(arrayOf(Any()))
        }
    }

    @Test
    fun mapsProgressFavoriteShelfAndBookmarkRows() {
        val watch = listOf<Any?>("s", "m", "https://e.test/w", "T", "c", 10L, 100L, 20L, 1L, "720p").toWatchProgress()
        assertEquals("s", watch.siteId)
        assertTrue(watch.completed)
        assertEquals("720p", watch.quality)

        val reading = listOf<Any?>(
            "s", "m", "u", "T", "c", "COMIC", 3, 20, 40, 99L, 0L, "ser1", "Series", "https://e.test/s",
        ).toReadingProgress()
        assertEquals(MediaKind.COMIC, reading.kind)
        assertFalse(reading.completed)
        assertEquals("ser1", reading.seriesId)

        val fav = listOf<Any?>("s", "PHOTO", "t1", "T", "u", "c", 50L, """{"k":"v"}""").toFavorite()
        assertEquals(FavoriteKind.PHOTO, fav.kind)
        assertEquals(mapOf("k" to "v"), fav.extra)

        val shelf = listOf<Any?>("sh1", "Name", "Note", 1L, 0L, "ck", 1L, 2L, 1L).toShelf()
        assertTrue(shelf.isPinned)
        assertTrue(shelf.isHidden)
        assertEquals("ck", shelf.coverCompositeKey)

        val shelfItem = listOf<Any?>("sh1", "s", "m", "u", "NOVEL", "T", "c", 2, 10L, 1L, 120, 30, 55L).toShelfItem()
        assertEquals(MediaKind.NOVEL, shelfItem.kind)
        assertEquals(120, shelfItem.durationSeconds)
        assertEquals(30, shelfItem.pageCount)
        assertEquals(55L, shelfItem.completionChangedAt)

        val smart = listOf<Any?>("sm1", "Smart", "UNFINISHED", "VIDEO", "s", 1L, 12L, "{}").toSmartShelf()
        assertEquals(SmartShelfRule.UNFINISHED, smart.rule)
        assertEquals(MediaKind.VIDEO, smart.mediaKindFilter)

        val pageBm = listOf<Any?>("pb1", "s", "m", "u", "T", "c", 4, 10, 8, "note", 3L).toPageBookmark()
        assertEquals(4, pageBm.page)

        val timeBm = listOf<Any?>("tb1", "s", "m", "u", "T", "c", 10L, 90L, "lbl", "grp", 3L, 20L).toTimeBookmark()
        assertEquals(20L, timeBm.endPositionMs)

        val imgFav = listOf<Any?>("if1", "s", "m", "mt", "pu", "iu", 2, 88L).toImageFavorite()
        assertEquals(2, imgFav.pageIndex)
    }

    @Test
    fun mapsDiscoveryDownloadPreferenceAndMetadataRows() {
        val tagSub = listOf<Any?>("s", "slug", "Label", "u", "TAG", 1, 10L, 20L, 30L, 40L).toTagSubscription()
        assertEquals(SearchScope.TAG, tagSub.scope)
        assertEquals(40L, tagSub.nextCheckAfterMs)

        val saved = listOf<Any?>(
            "id", "name", "q", "ALL", """["s1"]""", "COMIC", "NEWEST", "CHINESE", "{}", 1L, 2L, """["s1"]""",
        ).toSavedSearch()
        assertEquals(FeedSort.NEWEST, saved.sort)
        assertEquals(ComicLanguage.CHINESE, saved.language)
        assertEquals(listOf("s1"), saved.siteIds)

        val mediaJson = """{"siteId":"nhentai","id":"1","url":"https://e.test/1","kind":"COMIC","title":"T"}"""
        val inbox = listOf<Any?>("in1", "SERIES_FOLLOW", "src", "lbl", "s", "m", mediaJson, 5L, 1L).toUpdateInbox()
        assertEquals(InboxSourceKind.SERIES_FOLLOW, inbox.sourceKind)
        assertTrue(inbox.isRead)

        val blocked = listOf<Any?>("s", "term", 1L).toBlockedTerm()
        assertEquals("term", blocked.term)

        val history = listOf<Any?>("s", "q", "AUTHOR", 9L).toSearchHistory()
        assertEquals(SearchScope.AUTHOR, history.scope)

        val downloadRow = listOf<Any?>(
            "d1", "s", "m", "u", "T", "c", "VIDEO", "COMPLETED", "1080p", "grp",
            0.5, 5, 10, 500L, 1000L, "[1,2]", "NETWORK", "err", 99L, 3, "SHARED", "/p", 1L, 2L, 1L, 1L, "[]",
        )
        val dl = downloadRow.toDownloadItem()
        assertEquals(DownloadKind.VIDEO, dl.kind)
        assertEquals(DownloadStatus.COMPLETED, dl.status)
        assertEquals(DownloadErrorCategory.NETWORK, dl.errorCategory)
        assertEquals(StorageLocation.SHARED, dl.storageLocation)
        assertEquals(listOf(1, 2), dl.selectedPages)
        assertEquals(true, dl.isSiteDownload)

        val queue = (downloadRow + listOf<Any?>(4, 1L, 0L)).toGalleryQueueRow()
        assertEquals(4, queue.runnableCount)
        assertTrue(queue.primary)
        assertFalse(queue.next)

        val playPref = listOf<Any?>("s", 1.25, 2.0, 10, 5, "720p", 0L, 1L, 100).toPlaybackPreferences()
        assertEquals(1.25f, playPref.defaultSpeed)
        assertTrue(playPref.autoDownload)

        val readerPref = listOf<Any?>(
            "s", "m", "LTR", "HEIGHT", "FIRST", 5, 1L, 1L, 0L, 1L, 1L, 80,
            "sepia", 50, 1L, 30, 1, 1L, 0, "default", 8, 1L, 1L, "dark", "slide", """{}""",
        ).toReaderPreferences()
        assertEquals(ReaderMode.LTR, readerPref.mode)
        assertEquals(ReaderFit.HEIGHT, readerPref.fit)
        assertEquals(ReaderStartPosition.FIRST, readerPref.startPosition)
        assertEquals("{}", readerPref.tapZoneActions)
    }

    @Test
    fun mapsRemainingEntitiesAndProjections() {
        val pos = listOf<Any?>("pk", "s", "w", 3, "sh", 5L).toBrowsePosition()
        assertEquals(3, pos.throughPage)

        val trans = listOf<Any?>("ns", "slug", "USER_CUSTOM", "cn", "intro", 6L).toTagTranslation()
        assertEquals(TagTranslationSource.USER_CUSTOM, trans.source)

        val cache = listOf<Any?>("s", "m", "[]", "[]", 7L).toMediaTagCache()
        assertEquals(7L, cache.updatedAt)

        val like = listOf<Any?>("s", "m", "VIDEO", "T", "u", "c", "auth", "[]", 8L).toMediaLike()
        assertEquals("auth", like.authorName)

        val journal = listOf<Any?>(1, "r1", 9L, "{}", "{}").toBackupRestoreJournal()
        assertEquals("r1", journal.restoreId)

        val follow = listOf<Any?>("s", "ser", "T", "u", "c", 1L, 2L, """["c1"]""", 1L, 3L, 4L).toSeriesFollow()
        assertEquals(listOf("c1"), follow.seenChapterIds)
        assertTrue(follow.autoDownload)

        val local = listOf<Any?>("l1", "T", "A", "Ser", "zh", """["t1"]""", 2, 10L).toLocalMediaMetadata()
        assertEquals(listOf("t1"), local.tags)
        assertEquals(2, local.customCoverPage)

        val skip = listOf<Any?>("s", "sk", 0L, 10L, 90L, 1L, 11L).toSeriesSkipRule()
        assertTrue(skip.autoSkip)

        val folder = listOf<Any?>("f1", "F", 0, 1L, 2L).toFavoriteFolder()
        assertEquals("F", folder.name)

        val folderItem = listOf<Any?>("f1", "s", "COMIC", "t1", 3L).toFavoriteFolderItem()
        assertEquals(FavoriteKind.COMIC, folderItem.kind)

        val authOv = listOf<Any?>("s", "m", "[]", 4L).toMediaAuthorOverride()
        assertEquals("m", authOv.mediaId)

        val tagOv = listOf<Any?>("s", "m", "[]", 5L).toMediaTagOverride()
        assertEquals("m", tagOv.mediaId)

        val novelPref = listOf<Any?>("s", "m", 18, 1.6, 8, 2, 16, "vertical", "paper", 1L, 60, 20).toNovelPreferences()
        assertEquals(1.6f, novelPref.lineHeight)

        val ann = listOf<Any?>(1L, "s", "m", "ch", "ct", 0, 1, 2, 5, "ex", "nt", "#fff", 6L, 7L).toNovelAnnotation()
        assertEquals("ex", ann.textExcerpt)

        val session = listOf<Any?>(2L, "s", "m", "T", "NOVEL", 1L, 500L, 12).toReadingSession()
        assertEquals(12, session.pagesRead)

        val cat = listOf<Any?>("id", "s", "m", "u", "T", "c", "COMIC", "QUEUED", 1L, 2L).toDownloadCatalogRow()
        assertEquals(DownloadKind.COMIC, cat.kind)

        val org = listOf<Any?>("id", 1L, "g").toDownloadOrganizationRow()
        assertTrue(org.pinnedKeep)

        val pid = listOf<Any?>("s", "m", "ser").toProgressIdentity()
        assertEquals("ser", pid.seriesId)

        val iid = listOf<Any?>("id", "s", "m").toImageIdentity()
        assertEquals("id", iid.id)

        val fid = listOf<Any?>("s", "VIDEO", "t").toFavoriteIdentity()
        assertEquals(FavoriteKind.VIDEO, fid.kind)

        val sum = listOf<Any?>("sh", "s", "m", "c", 1L).toShelfSummaryItem()
        assertTrue(sum.completed)

        val priv = listOf<Any?>(null, "t1").toPrivateLibraryIdentity()
        assertNull(priv.siteId)

        val pri = listOf<Any?>("id", 7).toGalleryPriorityRow()
        assertEquals(7, pri.priority)

        val cand = listOf<Any?>(1L, "fav", "s", "t", "m", "COMIC", "T", "Sub", "u", 2, 30L, "s", "{}").toLibrarySearchCandidate()
        assertEquals(1L, cand.hit.rowId)
        assertEquals("{}", cand.shelfFilter)
    }
}
