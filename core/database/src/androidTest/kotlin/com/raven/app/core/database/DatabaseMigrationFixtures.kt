package com.raven.app.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

internal fun insertLegacyRows(db: SupportSQLiteDatabase, oldVersion: Int) {
    db.execSQL(
        """
        INSERT INTO smart_shelves (id, name, rule, is_pinned, created_at)
        VALUES ('legacy-smart', 'Recent works', 'RECENT', 0, 1000)
        """.trimIndent(),
    )
    db.execSQL(
        """
        INSERT INTO time_bookmarks (id, site_id, media_id, url, title, cover_url, position_ms,
                                    duration_ms, label, group_name, created_at)
        VALUES ('legacy-bookmark', 'r34v', 'v1', '', 'Saved clip', '', 500, 1000, '', '', 1000)
        """.trimIndent(),
    )
    db.execSQL(
        """
        INSERT INTO download_items (id, site_id, media_id, url, title, cover_url, kind, status,
                                    group_name, progress_fraction, completed_units, total_units,
                                    downloaded_bytes, selected_pages, priority, storage_location,
                                    created_at, updated_at)
        VALUES ('legacy-download', 'r34v', 'v1', '', 'Offline clip', '', 'VIDEO', 'COMPLETED',
                '', 1.0, 1, 1, 100, '[]', 0, 'PRIVATE', 1000, 1000)
        """.trimIndent(),
    )
    if (oldVersion >= 6) {
        db.execSQL(
            """
            INSERT INTO series_follows (site_id, series_id, title, url, cover_url, created_at, seen_chapter_ids)
            VALUES ('r34v', 'series-1', 'Followed series', '', '', 1000, '["chapter-1"]')
            """.trimIndent(),
        )
    }
}

internal suspend fun verifyLegacyDefaults(room: RavenDatabase, oldVersion: Int) {
    val smartShelf = requireNotNull(room.smartShelfDao().getById("legacy-smart"))
    assertEquals("", smartShelf.filterJson)
    assertTrue(smartShelf.toDomain().filterSpec.isEmpty)
    val bookmark = requireNotNull(room.timeBookmarkDao().getById("legacy-bookmark"))
    assertEquals(500L, bookmark.positionMs)
    assertNull(bookmark.endPositionMs)
    val download = requireNotNull(room.downloadItemDao().getById("legacy-download"))
    assertFalse(download.pinnedKeep)
    if (oldVersion >= 6) {
        val dao = room.seriesFollowDao()
        val follow = requireNotNull(dao.getOne("r34v", "series-1"))
        assertFalse(follow.autoDownload)
        assertEquals(listOf("chapter-1"), follow.seenChapterIds)
        dao.setAutoDownload("r34v", "series-1", true)
        assertEquals(follow.copy(autoDownload = true), dao.getOne("r34v", "series-1"))
    }
}

internal suspend fun verifyLocalMetadataIndex(room: RavenDatabase) {
    val metadata = LocalMediaMetadata(
        localId = "local-book",
        title = "Winter Archive",
        author = "Mira Jones",
        series = "Night Garden",
        language = "Japanese",
        tags = listOf("full color", "凌空决战"),
        customCoverPage = 3,
        updatedAt = 1200,
    )
    val dao = room.localMediaMetadataDao()
    val search = room.libraryFtsDao()
    dao.upsert(metadata.toEntity())
    assertEquals(metadata, dao.getById(metadata.localId)?.toDomain())
    for (query in listOf("winter arc", "mira jo", "night gar", "japan", "full col", "空决")) {
        val hit = search.search(query).single()
        assertEquals("local_media_metadata", hit.source)
        assertEquals(SiteId.LOCAL.value, hit.siteId)
        assertEquals(metadata.localId, hit.mediaId)
        assertEquals("", hit.url)
    }
    dao.upsert(metadata.copy(author = null, tags = listOf("moonscape")).toEntity())
    assertTrue(search.search("mira jo").isEmpty())
    assertTrue(search.search("空决").isEmpty())
    assertEquals(metadata.localId, search.search("moonsc").single().targetId)
    dao.deleteById(metadata.localId)
    assertTrue(search.search("moonsc").isEmpty())
}

internal suspend fun verifyReaderScopes(room: RavenDatabase) {
    val dao = room.readerPreferencesDao()
    val global = ReaderPreferences(autoScrollSpeedDp = 100, spreadSoloWidePages = false)
    val site = global.copy(siteId = SiteId.R34V, autoScrollSpeedDp = 120, spreadPageOffset = 1)
    val book = site.copy(mediaId = "book", autoScrollSpeedDp = 160, spreadSoloWidePages = true)
    dao.upsertAll(listOf(global, site, book).map { it.toEntity() })

    assertEquals(global, dao.getEffective(SiteId.EHENTAI.value, "other")?.toDomain())
    assertEquals(site, dao.getEffective(SiteId.R34V.value, "other")?.toDomain())
    assertEquals(book, dao.getEffective(SiteId.R34V.value, "book")?.toDomain())
}
