package com.raven.app.core.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.dao.DownloadOrganizationRow
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineCleanupQueryTest {
    @Test
    fun batchProjectionPreservesAPrecedingGroupChangeAndAConcurrentPin() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        val hasTransaction = CompletableDeferred<Boolean>()
        val resumeScan = CompletableDeferred<Unit>()
        val realQuery = room.libraryQueryDao()
        val query = object : LibraryQueryDao by realQuery {
            override suspend fun getDownloadOrganization(ids: List<String>): List<DownloadOrganizationRow> {
                val result = realQuery.getDownloadOrganization(ids)
                hasTransaction.complete(room.inTransaction())
                resumeScan.await()
                return result
            }
        }
        try {
            val repo = DownloadStateRepository(room.downloadItemDao(), libraryQueryDao = query)
            val item = DownloadItem("test:movie", SiteId.R34V, "movie", "", "Movie", kind = DownloadKind.VIDEO, status = DownloadStatus.QUEUED)
            repo.upsert(item)
            repo.updateGroupName(item.id, "Offline queue")
            withTimeout(10_000) {
                val scan = async { repo.upsertAll(listOf(item.copy(status = DownloadStatus.COMPLETED))) }
                val readInTransaction = hasTransaction.await()
                val pin = async(start = CoroutineStart.UNDISPATCHED) { repo.setPinnedKeep(item.id, true) }
                resumeScan.complete(Unit)
                scan.await()
                pin.await()
                assertTrue("organization lookup must share the projection's write transaction", readInTransaction)
            }
            val projected = requireNotNull(repo.getById(item.id))
            assertTrue(projected.pinnedKeep)
            assertEquals("Offline queue", projected.groupName)
            assertEquals(DownloadStatus.COMPLETED, projected.status)
        } finally {
            resumeScan.complete(Unit)
            room.close()
        }
    }

    @Test
    fun singleAndBatchProjectionsKeepAnExplicitlyClearedGroup() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            val repo = DownloadStateRepository(room.downloadItemDao(), libraryQueryDao = room.libraryQueryDao())
            val queued = DownloadItem(
                "test:chapter", SiteId.JMCOMIC, "chapter", "", "Chapter",
                kind = DownloadKind.COMIC, status = DownloadStatus.QUEUED, groupName = "Old group",
            )
            repo.upsert(queued)
            repo.updateGroupNames(listOf(queued.id), "")
            val downloading = queued.copy(status = DownloadStatus.DOWNLOADING)

            assertEquals("", repo.upsert(downloading).groupName)
            repo.upsertAll(listOf(downloading.copy(status = DownloadStatus.COMPLETED)))

            val completed = requireNotNull(repo.getById(queued.id))
            assertEquals(DownloadStatus.COMPLETED, completed.status)
            assertEquals("", completed.groupName)
        } finally {
            room.close()
        }
    }

    @Test
    fun retentionRecheckCountsNewerCompletedChaptersInTheSameSeriesAndSite() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            val repo = DownloadStateRepository(room.downloadItemDao())
            val candidate = DownloadItem(
                "jmcomic:series:2", SiteId.JMCOMIC, "series:2", "", "Chapter",
                kind = DownloadKind.COMIC, status = DownloadStatus.COMPLETED, createdAt = 1, updatedAt = 2,
            )
            val pinned = candidate.copy(id = "jmcomic:series:1", mediaId = "series:1", updatedAt = 3, pinnedKeep = true)
            val linked = candidate.copy(id = "jmcomic:wrapped", mediaId = "wrapped")
            repo.upsertAll(listOf(
                candidate,
                pinned,
                linked,
                candidate.copy(id = "jmcomic:series:3", mediaId = "series:3", updatedAt = 4, status = DownloadStatus.QUEUED),
                candidate.copy(id = "nhentai:series:4", siteId = SiteId.NHENTAI, mediaId = "series:4", updatedAt = 4),
                candidate.copy(id = "jmcomic:other:1", mediaId = "other:1", updatedAt = 4),
            ))
            room.readingProgressDao().upsert(ReadingProgressEntity(
                siteId = linked.siteId.value, mediaId = linked.mediaId, url = "", title = "", coverUrl = "",
                kind = MediaKind.COMIC, currentPage = 1, totalPages = 2, scrollOffsetPx = 0,
                updatedAt = 2, completed = false, seriesId = "series",
            ))
            val dao = room.libraryQueryDao()
            suspend fun isExcess(keepCount: Int) = dao.hasNewerDownloadsInSeries(
                candidate.siteId.value, "series", candidate.id, candidate.updatedAt, candidate.createdAt, keepCount,
            )

            assertTrue(isExcess(2))
            assertFalse(isExcess(3))
            repo.delete(linked.id)
            assertFalse(isExcess(2))
        } finally {
            room.close()
        }
    }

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
