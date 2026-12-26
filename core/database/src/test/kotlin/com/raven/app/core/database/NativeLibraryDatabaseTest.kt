package com.raven.app.core.database

import androidx.sqlite.db.SupportSQLiteProgram
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.repository.arguments
import com.raven.app.core.database.repository.nativeFavoriteDelta
import com.raven.app.core.database.repository.nativePriorityChanges
import com.raven.app.core.database.repository.nativeRemovedFavorites
import com.raven.app.core.database.repository.summarizeShelves
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Uses the actual JNI entry point and exported Room schema, with a host SQLite binding. */
class NativeLibraryDatabaseTest {
    private class JdbcBindings(private val statement: PreparedStatement) : SupportSQLiteProgram {
        override fun bindNull(index: Int) = statement.setObject(index, null)
        override fun bindLong(index: Int, value: Long) = statement.setLong(index, value)
        override fun bindDouble(index: Int, value: Double) = statement.setDouble(index, value)
        override fun bindString(index: Int, value: String) = statement.setString(index, value)
        override fun bindBlob(index: Int, value: ByteArray) = statement.setBytes(index, value)
        override fun clearBindings() = statement.clearParameters()
        override fun close() = statement.close()
    }

    private fun createSchema(db: Connection) {
        val stream = checkNotNull(javaClass.getResourceAsStream("/com.raven.app.core.database.RavenDatabase/20.json"))
        val schema = Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject
        db.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            schema.getValue("database").jsonObject.getValue("entities").jsonArray.forEach { item ->
                val entity = item.jsonObject
                val table = entity.getValue("tableName").jsonPrimitive.content
                statement.execute(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
    }

    private fun database(test: Connection.() -> Unit) {
        assumeTrue(RustParsers.available)
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            createSchema(db)
            db.autoCommit = false
            db.test()
        }
    }

    private fun Connection.write(change: Change, vararg args: Any?): Int {
        return writeRows(change, listOf(args))
    }

    private fun Connection.writeRows(
        change: Change,
        rows: List<Array<out Any?>>,
        onExecute: (Int) -> Unit = {},
    ): Int {
        val writer = NativeWriter { sql, row, count ->
            onExecute(row)
            prepareStatement(sql).use { statement ->
                assertEquals(count, statement.parameterMetaData.parameterCount)
                rows.bindStatement(JdbcBindings(statement), row, count)
                statement.executeUpdate()
            }
        }
        return checkNotNull(writer.run(change, rows.first().size, rows.size))
    }

    private fun Connection.values(select: Select, column: String, vararg args: Any?): List<String?> {
        val sql = checkNotNull(select.sql(args.size))
        return prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.getString(column)) }
            }
        }
    }

    @Test
    fun resolvesOnlyKnownStatementsBeforeInvokingCallbacks() {
        if (!RustParsers.available) {
            assertNull(Select.Watches.sql(0))
            assertNull(NativeWriter { _, _, _ -> error("Unexpected execution") }.run(Change.DeleteAllWatch, 0, 1))
            return
        }
        assertNull(Select.Watches.sql(1))
        assertNull(Select.VisibleReading.sql(1))
        assertNull(Select.DownloadsByStatuses.sql(0))
        assertNull(Select.TagRowsByIds.sql(1_000))
        assertThrows(IllegalArgumentException::class.java) {
            NativeWriter { _, _, _ -> error("Unexpected execution") }.run(Change.DeleteAllWatch, 1, 1)
        }
    }

    @Test
    fun selectSqlCachesValidatedTemplatesPerQueryAndArgCount() {
        if (!RustParsers.available) {
            assertNull(Select.Watches.sql(0))
            assertNull(Select.Watches.sql(0))
            assertNull(Select.TagRowsByIds.sql(2))
            return
        }
        val firstWatches = checkNotNull(Select.Watches.sql(0))
        val secondWatches = checkNotNull(Select.Watches.sql(0))
        assertEquals(firstWatches, secondWatches)
        assertSame(firstWatches, secondWatches)

        val readings = checkNotNull(Select.Readings.sql(0))
        assertNotEquals(firstWatches, readings)

        val twoTags = checkNotNull(Select.TagRowsByIds.sql(2))
        val threeTags = checkNotNull(Select.TagRowsByIds.sql(3))
        assertNotEquals(twoTags, threeTags)
        assertEquals(2, twoTags.count { it == '?' })
        assertEquals(3, threeTags.count { it == '?' })
        assertSame(twoTags, checkNotNull(Select.TagRowsByIds.sql(2)))
        assertSame(threeTags, checkNotNull(Select.TagRowsByIds.sql(3)))

        assertNull(Select.Watches.sql(1))
        assertNull(Select.Watches.sql(1))
    }

    @Test
    fun allNativeStatementsMatchTheVersion20SchemaAndArgumentCounts() = database {
        Select.entries.forEach { select ->
            val queries = (0..8).mapNotNull { count -> select.sql(count)?.let { it to count } }
            assertTrue(select.name, queries.isNotEmpty())
            queries.forEach { (sql, count) ->
                prepareStatement(sql).use { statement ->
                    assertEquals(select.name, count, statement.parameterMetaData.parameterCount)
                }
            }
        }
        Change.entries.forEach { change ->
            val writer = NativeWriter { sql, _, count ->
                prepareStatement(sql).use { statement ->
                    assertEquals(change.name, count, statement.parameterMetaData.parameterCount)
                }
                0 // exercise the insert branch of every upsert
            }
            assertEquals(0, writer.run(change, change.columns, 1))
        }
    }

    @Test
    fun staleReadsPreserveSeriesAndPrivateChaptersAreFilteredBeforeTheLimit() = database {
        fun save(id: String, timestamp: Int, series: String? = null, title: String? = null) =
            write(Change.SaveReading, "site", id, "", id, "", "SERIAL_COMIC", 3, 10, -4, timestamp, 0, series, title, null)
        assertEquals(1, save("visible", 5))
        assertEquals(1, save("chapter", 11, "parent", "Book"))
        assertEquals(0, save("chapter", 8, "other"))
        assertEquals(1, save("chapter", 12))
        assertEquals(listOf("Book"), values(Select.Reading, "series_title", "site", "chapter"))
        assertEquals(listOf("parent"), values(Select.Reading, "series_id", "site", "chapter"))
        createStatement().use { stmt ->
            stmt.execute("INSERT INTO shelves (id,name,note,is_pinned,is_system,created_at,modified_at,is_hidden) VALUES ('s','Shelf','',0,0,1,1,1)")
            stmt.execute("INSERT INTO shelf_items(shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed) VALUES ('s','site','parent','','SERIAL_COMIC','T','',0,1,0)")
        }
        assertEquals(listOf("visible"), values(Select.VisibleReading, "media_id", 0, 1))
        assertEquals(listOf("chapter"), values(Select.VisibleReading, "media_id", 1, 1))
        assertTrue(values(Select.VisibleReading, "media_id", 0, "site", 1).isEmpty())
        assertEquals("only unlinked rows", 1, write(Change.LinkChapters, "site", "parent", null, null, "chapter", "visible"))
        assertEquals("both missing URLs", 2, write(Change.LinkChapters, "site", "parent", null, "", "chapter", "visible"))
        assertEquals("already linked and populated", 0, write(Change.LinkChapters, "site", "parent", null, "", "chapter", "visible"))
        assertTrue(values(Select.VisibleReading, "media_id", 0, 1).isEmpty())
        assertEquals(2, write(Change.DeleteWork, "site", "parent"))
    }

    @Test
    fun lockedBulkActionsProjectOnlyVisibleKeysInTheRequestedSiteAndTransaction() = database {
        for (site in listOf("a", "b")) {
            for (id in listOf("child", "plain")) {
                write(Change.SaveWatch, site, id, "", "", "", 10, 1000, 4, 0, null, 99)
                write(
                    Change.SaveReading, site, id, "", "", "", "SERIAL_COMIC", 1, 2, 0, 2, 0,
                    if (id == "child") "book" else null, "", null,
                )
                write(Change.SaveFavorite, site, "COMIC", id, "", "", "", 1, "{}")
                write(Change.SaveImage, "$site:$id", site, id, "", "", "", 0, 1L)
            }
        }
        commit()
        write(Change.SaveShelf, "h", "Hidden", "", 0, 0, null, 1, 1, 1)
        write(Change.AddShelfItem, "h", "a", "book", "", "COMIC", "", "", 1L, 0, null, 2, null)
        for (query in listOf(Select.VisibleWatchKeys, Select.VisibleReadingKeys)) {
            assertEquals(listOf("plain"), values(query, "media_id", null, null, "b"))
            assertEquals(listOf("plain"), values(query, "media_id", "a", "a"))
            assertEquals(setOf("plain", "child"), values(query, "media_id", "b", "b").toSet())
        }
        assertEquals(listOf("a:plain"), values(Select.VisibleImageKeys, "id", "b"))
        assertEquals(listOf("plain"), values(Select.VisibleFavoriteKeys, "target_id", "a"))
        rollback()
        assertEquals(setOf("a:plain", "a:child"), values(Select.VisibleImageKeys, "id", "b").toSet())
        assertEquals(setOf("plain", "child"), values(Select.VisibleFavoriteKeys, "target_id", "a").toSet())
    }

    @Test
    fun persistsWatchAndSearchLimitsAndTogglesOnlyTheRequestedKeys() = database {
        for (site in listOf("a", "b")) {
            repeat(3) { i ->
                write(Change.SaveWatch, site, "id$i", "", "", "", i, 500, i, 0, null, 2)
                write(Change.SaveSearch, site, "雪' ? $i", "ALL", i, 1)
            }
        }
        assertEquals(listOf("id2", "id1"), values(Select.WatchesBySite, "media_id", "a"))
        assertEquals(listOf("id2", "id1"), values(Select.VisibleWatch, "media_id", 0, "b", 5))
        assertEquals(listOf("雪' ? 2"), values(Select.VisibleSearches, "query", 0, "a", 9))
        val favorite = arrayOf<Any?>("a", "COMIC", "id", "", "", "", 4, "{}")
        assertEquals(1, write(Change.ToggleFavorite, *favorite))
        assertEquals(0, write(Change.ToggleFavorite, *favorite))
        assertTrue(values(Select.Favorites, "target_id").isEmpty())
    }

    @Test
    fun retentionIncludesPinnedAndLinkedChaptersButExcludesOtherSitesAndIncompleteDownloads() = database {
        fun save(id: String, site: String, mediaId: String, status: String = "COMPLETED", kind: String = "COMIC") =
            write(
                Change.ProjectDownload, id, site, mediaId, "", "Title", "", kind, status, null, "",
                0f, 0, 0, 0L, null, "[1]", null, null, null, 0, "PRIVATE", null, 1L, 2L, 1, null, "[]",
            )
        fun newer(keepCount: Int): Boolean {
            val sql = checkNotNull(Select.NewerDownloadsInSeries.sql(8))
            return prepareStatement(sql).use { statement ->
                listOf<Any>("a", 2L, 2L, 1L, 1L, "2", "series", keepCount).forEachIndexed { index, value ->
                    statement.setObject(index + 1, value)
                }
                statement.executeQuery().use { rows ->
                    check(rows.next())
                    rows.getBoolean(1)
                }
            }
        }
        save("1", "a", "series:1")
        save("2", "a", "series:2")
        save("3", "b", "series:3")
        save("4", "a", "series:4", status = "QUEUED")
        save("5", "a", "other:5")
        save("6", "a", "series:6", kind = "PHOTO")
        assertFalse(newer(1))
        save("7", "a", "series:7")
        assertTrue(newer(1))
        assertFalse(newer(2))
        write(Change.SaveReading, "a", "series:6", "", "", "", "PHOTO", 0, 1, 0, 4, 0, "series", "", null)
        assertTrue(newer(2))
        assertFalse(newer(3))
    }

    @Test
    fun cleanupProtectsHiddenPinnedIncompleteAndFavoritedChaptersAtSelectionAndRecheck() = database {
        fun save(site: String, id: String, completed: Int = 1, pinned: Int = 0) {
            write(
                Change.ProjectDownload, "$site:$id", site, id, "", "", "", "COMIC", "COMPLETED", null, "",
                0f, 0, 0, 0L, null, "[1]", null, null, null, 0, "PRIVATE", null, 1L, 2L, pinned, null, "[]",
            )
            write(Change.SaveReading, site, id, "", "", "", "SERIAL_COMIC", 1, 2, 0, 3, completed, null, "", null)
        }
        fun candidates(id: String? = null, vararg hidden: String) =
            values(Select.CleanupCandidates, "id", id, id, *hidden, 5, 5, 5)
        save("a", "book:1")
        save("b", "book:1")
        save("a", "pending", completed = 0)
        save("a", "keep", pinned = 1)
        assertEquals(setOf("a:book:1", "b:book:1"), candidates().toSet())
        assertEquals(listOf("a:book:1"), candidates(null, "b"))
        assertEquals(listOf("a:book:1"), candidates("a:book:1"))
        assertTrue(candidates("a:book:1", "a").isEmpty())
        write(Change.SaveFavorite, "a", "COMIC", "book", "", "", "", 1, "{}")
        assertTrue(candidates("a:book:1").isEmpty())
        assertEquals(listOf("b:book:1"), candidates())
        write(Change.SaveShelf, "hidden", "Shelf", "", 0, 0, null, 1, 1, 1)
        write(Change.AddShelfItem, "hidden", "b", "book", "", "COMIC", "", "", 1L, 0, null, 2, null)
        assertTrue(candidates().isEmpty())
    }

    @Test
    fun galleryQueueBindsExclusionsAndReturnsOnlyTasksRequiredByTheScheduler() = database {
        fun add(
            id: String,
            status: String,
            priority: Int,
            created: Long,
            error: String? = null,
            kind: String = "COMIC",
        ) = write(
            Change.MergeDownload, id, "site", "media", "", "Title", "", kind, status, null, "",
            0f, 0, 0, 0L, null, "[1]", error, null, null, priority, "PRIVATE", null, created, 2L, false, null, "[]",
        )
        add("other", "DOWNLOADING", 100, 0, kind = "VIDEO")
        add("done", "COMPLETED", 10, 1)
        assertTrue(values(Select.GalleryQueue, "id").isEmpty())
        add("disk", "FAILED", 100, 0, "STORAGE")
        add("queued", "QUEUED", 30, 11)
        add("older'", "QUEUED", 30, 10)
        add("busy", "DOWNLOADING", 20, 1)
        add("retry-a", "RETRY_WAIT", 10, 2)
        add("retry-b", "RETRY_WAIT", 20, 3, kind = "PHOTO")
        assertEquals(listOf("busy", "older'", "retry-b", "retry-a"), values(Select.GalleryQueue, "id"))
        assertEquals(listOf("3", "3", "3", "3"), values(Select.GalleryQueue, "runnable_count"))
        assertEquals(listOf("1", "0", "0", "0"), values(Select.GalleryQueue, "is_primary"))
        assertEquals(listOf("0", "1", "0", "0"), values(Select.GalleryQueue, "is_next"))
        val excluded = arrayOf("busy", "older'", "retry-b")
        assertEquals(listOf("disk", "queued", "retry-a"), values(Select.GalleryQueue, "id", *excluded))
        assertEquals(listOf("1", "1", "1"), values(Select.GalleryQueue, "runnable_count", *excluded))
        add("future", "FUTURE_STATUS", 100, 1)
        assertEquals(listOf("busy", "future", "retry-b", "retry-a"), values(Select.GalleryQueue, "id"))
        assertEquals(listOf("busy", "retry-b", "retry-a"), values(Select.GalleryQueue, "id", "future", "older'", "queued"))
    }

    @Test
    fun orderedDownloadProjectionAndBatchChangesPreserveSkippedTasks() = database {
        fun add(id: String, status: String, created: Long, kind: String = "COMIC") = write(
            Change.MergeDownload, id, "site", "media", "", "Title", "", kind, status, null, "",
            0f, 0, 0, 0L, null, "[1]", null, null, null, 0, "PRIVATE", null, created, 2L, false, null, "[]",
        )
        add("video", "QUEUED", 0, "VIDEO")
        add("done", "COMPLETED", 0)
        add("cancelled", "CANCELLED", 0)
        repeat(310) { index -> add("m$index", "PAUSED", index.toLong()) }
        val ordered = prepareStatement(checkNotNull(Select.GalleryPriorityOrder.sql(0))).use { stmt ->
            stmt.executeQuery().use { rs ->
                assertEquals(2, rs.metaData.columnCount)
                buildList {
                    while (rs.next()) add(GalleryPriorityRow(rs.getString("id"), rs.getInt("priority")))
                }
            }
        }
        assertEquals(310, ordered.size)
        assertTrue(checkNotNull(ordered.nativePriorityChanges("m0", -1)).isEmpty())
        val changed = checkNotNull(ordered.nativePriorityChanges("m309", -309))
        assertEquals(310, changed.getValue("m309"))
        val starts = mutableListOf<Int>()
        val priorities = changed.map { (id, rank) -> arrayOf<Any?>(id, rank, 100L) }
        assertEquals(310, writeRows(Change.DownloadPriorities, priorities) { starts.add(it) })
        assertEquals(listOf(0, 64, 128, 192, 256), starts)
        assertEquals(listOf("m309") + List(309) { "m$it" }, values(Select.GalleryPriorityOrder, "id"))
        starts.clear()
        val groups = ordered.map { arrayOf<Any?>(it.id, "Group ' A", 200L) }
        assertEquals(310, writeRows(Change.DownloadGroups, groups) { starts.add(it) })
        assertEquals(listOf(0, 300), starts)
        for (id in listOf("m0", "m309")) {
            assertEquals(listOf("Group ' A"), values(Select.Download, "group_name", id))
            assertEquals(listOf("200"), values(Select.Download, "updated_at", id))
        }
        for (id in listOf("video", "done", "cancelled")) {
            assertEquals(listOf("0"), values(Select.Download, "priority", id))
            assertEquals(listOf("2"), values(Select.Download, "updated_at", id))
        }
    }

    @Test
    fun verifiedFileCompletionPublishesAllFieldsTogetherAndCannotRevivePausedRows() = database {
        write(
            Change.ProjectDownload, "d", "site", "media", "", "Title", "", "AUDIO", "PAUSED", null, "mine",
            0f, 0, 2, 0L, null, "[]", "NETWORK", "previous", 500L, 1, "PRIVATE", null, 1L, 2L, 1, null, "[]",
        )
        fun finish() = write(Change.CompleteFile, "d", "SHARED", "/verified", 2, 123L, null, 55L)
        assertEquals(0, finish())
        assertEquals(listOf("PAUSED"), values(Select.Download, "status", "d"))
        assertNull(values(Select.Download, "local_path", "d").single())
        write(Change.DownloadStatus, "d", "DOWNLOADING", "NETWORK", "previous", 500L, 3L)
        assertEquals(1, finish())
        assertEquals(0, finish())
        mapOf(
            "status" to "COMPLETED", "local_path" to "/verified", "storage_location" to "SHARED",
            "completed_units" to "2", "total_units" to "2", "progress_fraction" to "1.0",
            "downloaded_bytes" to "123", "updated_at" to "55", "group_name" to "mine", "pinned_keep" to "1",
        ).forEach { (column, expected) -> assertEquals(listOf(expected), values(Select.Download, column, "d")) }
        listOf("total_bytes", "retry_at_epoch_ms", "error_category", "error_message").forEach {
            assertNull(values(Select.Download, it, "d").single())
        }
    }

    @Test
    fun retainedDownloadFieldsSurviveRefreshAndProgressClampsWithoutLosingNulls() = database {
        fun project(op: Change, group: String, keep: Int) = write(
            op, "d", "site", "media", "", "Title", "", "COMIC", "QUEUED", null, group,
            0f, 0, 0, 0L, null, "[1]", null, null, null, 0, "PRIVATE", null, 1L, 2L, keep, null, "[]",
        )
        project(Change.ProjectDownload, "mine", 1)
        project(Change.ProjectDownload, "incoming", 0)
        assertEquals(listOf("mine"), values(Select.DownloadOrganization, "group_name", "d"))
        project(Change.RegroupDownload, "new", 0)
        assertEquals(listOf("new"), values(Select.DownloadOrganization, "group_name", "d"))
        assertEquals(listOf("1"), values(Select.DownloadOrganization, "pinned_keep", "d"))
        write(Change.DownloadProgress, "d", 1.2f, -2, 55, -3L, null, 4L)
        assertEquals(listOf("0"), values(Select.Download, "downloaded_bytes", "d"))
        assertNull(values(Select.Download, "total_bytes", "d").single())
        assertEquals(listOf("1.0"), values(Select.GalleryDownloads, "progress_fraction"))
    }

    @Test
    fun shelvesKeepMembershipOnEditAndAppendInStableOrder() = database {
        fun add(id: String) = write(Change.AddShelfItem, "s", "a", id, "", "COMIC", id, "", 1L, 0, null, 2, null)
        assertEquals(1, write(Change.EnsureShelf, "s", "Shelf", "", 0, 0, null, 1, 1, 0))
        assertEquals(1, add("a"))
        assertEquals(1, add("b"))
        assertEquals(0, add("a"))
        assertEquals(0, write(Change.EnsureShelf, "s", "Other", "", 0, 1, null, 1, 1, 0))
        assertEquals(1, write(Change.SaveShelf, "s", "Edited", "", 1, 0, "a:a", 1, 1, 0))
        assertEquals(listOf("a", "b"), values(Select.ShelfItems, "media_id", "s"))
        assertEquals(listOf("0", "1"), values(Select.ShelfItems, "position", "s"))
        assertEquals(0, write(Change.ToggleShelfItem, "s", "a", "a", "", "COMIC", "a", "", 1L, 0, null, 2, null))
        write(Change.ResetShelfCover, "s", "a", "a", 8L)
        assertNull(values(Select.Shelf, "cover_composite_key", "s").single())
        assertEquals(listOf("b"), values(Select.ShelfItems, "media_id", "s"))
    }

    @Test
    fun inboxSyncRetainsReadFlagsAndOmitsHiddenParents() = database {
        fun merge(id: String, site: String, source: String, timestamp: Int, read: Int) {
            write(Change.MergeInbox, id, "SERIES_FOLLOW", "$site:$source", "", site, id, "{}", timestamp, read)
        }
        write(Change.EnsureShelf, "s", "Hidden", "", 0, 0, null, 1, 1, 1)
        write(Change.AddShelfItem, "s", "a", "parent", "", "COMIC", "", "", 1L, 0, null, 2, null)
        merge("chapter", "a", "parent", 3, 0)
        merge("visible", "b", "other", 5, 0)
        merge("seen", "b", "other", 7, 1)
        merge("seen", "b", "other", 3, 0)
        assertEquals(listOf("7", "5", "3"), values(Select.Inbox, "discovered_at"))
        assertEquals(listOf("visible", "chapter"), values(Select.Unread, "id"))
        assertEquals(listOf("1"), values(Select.VisibleUnread, "COUNT(*)", 0))
        assertEquals(listOf("0"), values(Select.VisibleUnreadKind, "COUNT(*)", "SERIES_FOLLOW", 0, "b"))
        assertEquals(listOf("2"), values(Select.VisibleUnreadKind, "COUNT(*)", "SERIES_FOLLOW", 1, "b"))
        write(Change.PruneInbox, 2)
        assertEquals(listOf("seen", "visible"), values(Select.Inbox, "id"))
    }

    @Test
    fun readerCascadeUsesOneRowAndFallsBackWhenOverridesAreRemoved() = database {
        val base = ReaderPreferences().toEntity()
        fun save(site: String, media: String, gap: Int) {
            val row = base.copy(siteId = site, mediaId = media, stripPageGapDp = gap)
            write(Change.SaveReader, *row.arguments())
        }
        fun effective() = values(Select.EffectiveReader, "strip_page_gap_dp", "s", "work", "s").singleOrNull()
        save("*", "", 1)
        save("other", "work", 2)
        save("s", "", 3)
        save("s", "work", 4)
        assertEquals("4", effective())
        write(Change.DeleteReader, "s", "work")
        assertEquals("3", effective())
        write(Change.DeleteReader, "s", "")
        assertEquals("1", effective())
        write(Change.ClearReaders)
        assertNull(effective())
    }

    @Test
    fun readingBackupInsertsAllocateIdsAndEditsPreserveThem() = database {
        val note = NovelAnnotationEntity(siteId = "s", mediaId = "work", chapterId = "c", note = "first")
        write(Change.SaveAnnotation, *note.arguments())
        write(Change.SaveAnnotation, *note.copy(note = "next", createdAt = 8).arguments())
        val first = values(Select.Annotations, "id").last().orEmpty().toLong()
        assertTrue(first > 0)
        write(Change.SaveAnnotation, *note.copy(id = first, note = "edited").arguments())
        assertEquals(listOf("edited", "next"), values(Select.BookAnnotations, "note", "s", "work"))
        assertEquals(listOf("next", "edited"), values(Select.RecentAnnotations, "note", "s", "work"))
        val session = ReadingSessionEntity(siteId = "s", mediaId = "work", mediaKind = "NOVEL", startedAt = 5, durationMs = 8)
        repeat(2) { write(Change.SaveSession, *session.arguments()) }
        assertEquals(2, values(Select.Sessions, "id").distinct().size)
        write(Change.ClearSessions)
        assertTrue(values(Select.Sessions, "id").isEmpty())
    }

    @Test
    fun restoreJournalIsClearedOnlyForItsOwnCommitAndLegacyTypographySeedsOnce() = database {
        write(Change.PutJournal, "a", 1L, "{}", "{}")
        write(Change.PutJournal, "b", 2L, "{}", "{}")
        assertEquals(0, write(Change.ClearJournal, "a"))
        assertEquals(listOf("b"), values(Select.RestoreJournal, "restore_id"))
        assertEquals(1, write(Change.ClearJournal, "b"))
        assertTrue(values(Select.RestoreJournal, "restore_id").isEmpty())
        fun seed(size: Int) = write(Change.SeedNovel, "*", "", size, 1.2, 0, 0, 2, "LTR", "plain", 1, 90, 0)
        assertEquals(1, seed(18))
        assertEquals(0, seed(22))
        assertEquals(listOf("18"), values(Select.EffectiveNovel, "font_size_sp", "s", "work", "s"))
    }

    @Test
    fun favoriteRestoreComparesOnlyTheFullPrimaryKey() = database {
        val retained = FavoriteItem(SiteId.of("a"), "chapter:1", FavoriteKind.COMIC, "Title", "", addedAt = 1)
        val rows = listOf(
            FavoriteIdentity("a", FavoriteKind.COMIC, "chapter:1"),
            FavoriteIdentity("a", FavoriteKind.NOVEL, "chapter:1"),
            FavoriteIdentity("b", FavoriteKind.COMIC, "chapter:1"),
        )
        rows.forEach { write(Change.SaveFavorite, it.siteId, it.kind.name, it.targetId, "", "", "", 1, "{}") }
        val projection = checkNotNull(Select.FavoriteIdentities.sql(0))
        val existing = createStatement().use { stmt ->
            stmt.executeQuery(projection).use { rs ->
                assertEquals(3, rs.metaData.columnCount)
                buildList {
                    while (rs.next()) add(FavoriteIdentity(rs.getString(1), FavoriteKind.valueOf(rs.getString(2)), rs.getString(3)))
                }
            }
        }
        assertEquals(rows.toSet(), existing.toSet())
        val removed = checkNotNull(nativeRemovedFavorites(listOf(retained, retained), existing))
        assertEquals(rows.drop(1).toSet(), removed.toSet())
        assertEquals(existing, nativeRemovedFavorites(emptyList(), existing))
        assertEquals(emptyList<FavoriteIdentity>(), nativeRemovedFavorites(listOf(retained), emptyList()))
    }

    @Test
    fun differentialFavoriteRestoreKeepsMembershipsAndSkipsIdenticalRows() = database {
        val kept = FavoriteItem(SiteId.of("a"), "ch:1", FavoriteKind.COMIC, "Title", "", addedAt = 1)
        val edited = kept.copy(kind = FavoriteKind.NOVEL)
        val removed = kept.copy(siteId = SiteId.of("b"))
        val original = listOf(kept, edited, removed)
        val changes = edited.copy(extra = mapOf("lang" to "en"))
        val additions = List(240) { kept.copy(targetId = "new$it") }
        val merged = additions + listOf(changes, kept)
        writeRows(Change.RestoreFavorite, original.map { it.toEntity().arguments() })
        write(Change.AddFolder, "f", "Folder", 0, 1, 1)
        original.forEach { write(Change.AddMembership, "f", it.siteId.value, it.kind.name, it.targetId, 1) }
        val delta = checkNotNull(nativeFavoriteDelta(original, merged))
        assertEquals(listOf(FavoriteIdentity("b", removed.kind, removed.targetId)), delta.removed)
        assertEquals(listOf(changes), delta.edited)
        assertEquals(additions, delta.added)
        delta.removed.forEach { write(Change.DeleteFavorite, it.siteId, it.kind.name, it.targetId) }
        writeRows(Change.SaveFavorite, delta.edited.map { it.toEntity().arguments() })
        val starts = mutableListOf<Int>()
        writeRows(Change.RestoreFavorite, delta.added.map { it.toEntity().arguments() }) { starts.add(it) }
        assertEquals(listOf(0, 112, 224), starts)
        assertEquals(merged.size, values(Select.Favorites, "target_id").size)
        assertEquals(listOf("a", "a"), values(Select.AllMemberships, "site_id"))
        val repeat = checkNotNull(nativeFavoriteDelta(merged, merged))
        assertTrue(repeat.removed.isEmpty() && repeat.edited.isEmpty() && repeat.added.isEmpty())
    }

    @Test
    fun folderMembershipSurvivesFavoriteUpdateAndCascadesOnRemoval() = database {
        fun save(title: String) = write(Change.SaveFavorite, "s", "COMIC", "m", title, "", "", 42, "{}")
        save("first")
        write(Change.AddFolder, "f", "Folder", 0, 1, 1)
        assertEquals(1, write(Change.AddMembership, "f", "s", "COMIC", "m", 3))
        assertEquals(0, write(Change.AddMembership, "f", "s", "COMIC", "m", 4))
        save("edited")
        assertEquals(listOf("3"), values(Select.MembershipsForItem, "added_at", "s", "COMIC", "m"))
        write(Change.DeleteFavorite, "s", "COMIC", "m")
        assertTrue(values(Select.AllMemberships, "folder_id").isEmpty())
        assertEquals(listOf("f"), values(Select.Folders, "id"))
    }

    @Test
    fun translationBatchKeepsCustomRowsAndSearchEscapesPercent() = database {
        val custom = "USER_CUSTOM"
        val community = "COMMUNITY_EHTAG"
        write(Change.SaveTranslation, custom, "", "100%", "custom", "", 4)
        val rows = List(150) { index ->
            arrayOf<Any?>(community, "", if (index == 0) "100%" else "100$index", "other", "", 1)
        }
        assertEquals(150, writeRows(Change.ImportTranslations, rows))
        assertEquals(listOf(custom, community), values(Select.FindTranslations, "source", "\\%", "\\%", 10))
        assertEquals(150, write(Change.RemoveTranslations, community))
        assertEquals(listOf("custom"), values(Select.Translations, "chinese_name", custom))
    }

    @Test
    fun summariesKeepVisibleOrderAndFallbackWhenTheDesignatedCoverIsBlank() {
        val shelves = listOf(
            Shelf("b", "B", coverCompositeKey = "s:4"),
            Shelf("a", "A", coverCompositeKey = "s:0"),
            Shelf("empty", "Empty"),
        )
        val rows = listOf("a", "b", "deleted").flatMap { shelf ->
            List(5) { index ->
                ShelfSummaryItem(shelf, "s", "$index", if (index == 0) " " else "$shelf-$index", index % 2 == 0)
            }
        }
        val result = summarizeShelves(shelves, rows)
        assertEquals(shelves, result.map { it.shelf })
        assertEquals(listOf(5, 5, 0), result.map { it.itemCount })
        assertEquals(listOf(3, 3, 0), result.map { it.completedCount })
        assertEquals(listOf("b-4"), result.first().previewCoverUrls)
        assertEquals(listOf("a-1", "a-2", "a-3"), result[1].previewCoverUrls)
        assertTrue(result.last().previewCoverUrls.isEmpty())
        assertTrue(summarizeShelves(emptyList(), rows).isEmpty())
        assertTrue(summarizeShelves(shelves, emptyList()).all { it.itemCount == 0 })
    }

    @Test
    fun localCleanupIsScopedAndNullableMetadataRoundTrips() = database {
        write(Change.SaveLocalMetadata, "book", "Title", null, null, "zh", null, 5, null)
        assertNull(values(Select.LocalMetadata, "tags_json", "book").single())
        write(Change.SaveLocalMetadata, "book", null, "", null, null, "[]", null, 2)
        assertEquals(listOf("[]"), values(Select.AllLocalMetadata, "tags_json"))
        assertNull(values(Select.LocalMetadata, "title", "book").single())
        write(Change.SaveShelf, "h", "Hidden", "", 0, 0, null, 1, 1, 1)
        for (site in listOf("local", "other")) {
            write(Change.AddShelfItem, "h", site, "book", "", "NOVEL", "", "", 1L, 0, null, 2, null)
            write(Change.SaveFavorite, site, "NOVEL", "book", "Title", "", "", 1L, "{}")
            write(Change.SaveImage, "id-$site", site, "book", "", "", "", 0, 1L)
        }
        write(Change.SaveFavorite, "local", "AUTHOR", "book", "Name", "", "", 1L, "{}")
        assertEquals(listOf("h"), values(Select.LocalBookShelves, "shelf_id", "local", "book"))
        assertEquals(1, write(Change.DeleteMediaFavorites, "local", "book"))
        assertEquals(1, write(Change.DeleteMediaImages, "local", "book"))
        assertEquals(1, write(Change.DeleteMediaShelves, "local", "book"))
        assertEquals(1, write(Change.DeleteLocalMetadata, "book"))
        assertTrue(values(Select.AllLocalMetadata, "local_id").isEmpty())
        assertEquals(listOf("other"), values(Select.ShelfSummaryItems, "site_id"))
        assertEquals(setOf("other", null), values(Select.HiddenLibrary, "site_id").toSet())
        assertEquals(listOf("other"), values(Select.Images, "site_id"))
        assertEquals(setOf("AUTHOR", "NOVEL"), values(Select.Favorites, "kind").toSet())
    }

    @Test
    fun playbackResolutionAndJournalProjectionUseOnlyTheMatchingRow() = database {
        fun save(site: String) = write(Change.SavePlayback, site, 1.0, 2.0, 10, 20, "HD", 0, 0, 0L)
        fun chosen() = values(Select.EffectivePlayback, "site_id", "s", "s").singleOrNull()
        save("unrelated")
        assertNull(chosen())
        save("*")
        assertEquals("*", chosen())
        save("s")
        assertEquals("s", chosen())
        write(Change.DeletePlayback, "s")
        assertEquals("*", chosen())
        write(Change.PutJournal, "restore", 1L, "{}", "{}")
        assertEquals(listOf("restore"), values(Select.PendingRestore, "restore_id"))
        write(Change.ClearJournal, "restore")
        assertTrue(values(Select.PendingRestore, "restore_id").isEmpty())
    }

    @Test
    fun packedWritesRespectTupleBoundariesAndPreserveExplicitOrGeneratedIds() = database {
        val sessions = List(259) { index ->
            arrayOf<Any?>("site", "m$index", "Title", "NOVEL", index, 7L, index)
        }
        val starts = mutableListOf<Int>()
        assertEquals(259, writeRows(Change.SaveSession, sessions) { starts.add(it) })
        assertEquals(listOf(0, 128, 256), starts)
        assertEquals(sessions.indices.reversed().map { "m$it" }, values(Select.Sessions, "media_id"))
        val base = NovelAnnotationEntity(siteId = "s", mediaId = "work", chapterId = "c")
        val notes = listOf(base.copy(id = 5, note = "a"), base, base.copy(id = 5, note = "b"))
        assertEquals(3, writeRows(Change.SaveAnnotation, notes.map { it.arguments() }))
        assertEquals(setOf("5", "6"), values(Select.Annotations, "id").toSet())
        assertEquals(setOf("b", null), values(Select.Annotations, "note").toSet())
        prepareStatement("SELECT ?").use { stmt ->
            val bindings = JdbcBindings(stmt)
            assertThrows(IllegalArgumentException::class.java) { sessions.bindStatement(bindings, 258, 14) }
            assertThrows(IllegalArgumentException::class.java) { sessions.bindStatement(bindings, 0, 10) }
        }
    }

    @Test
    fun restoreBatchesRespectParameterLimitAndRetainLastValueAndFirstRowId() = database {
        val rows = List(183) { i ->
            arrayOf<Any?>("site", "m$i", "", "title-$i", "", 80L, 100L, i, false, null)
        }
        val batches = mutableListOf<Int>()
        assertEquals(183, writeRows(Change.RestoreWatch, rows) { batches.add(it) })
        assertEquals(listOf(0, 90, 180), batches)
        val duplicates = listOf(
            rows[0].copyOf().apply { this[3] = "revised" },
            rows[0].copyOf().apply { this[1] = "added" },
            rows[0].copyOf().apply { this[3] = "last"; this[8] = true },
        )
        assertEquals(3, writeRows(Change.RestoreWatch, duplicates))
        assertEquals(184, values(Select.Watches, "media_id").size)
        assertEquals(listOf("last"), values(Select.Watch, "title", "site", "m0"))
        assertEquals(listOf("1"), values(Select.Watch, "completed", "site", "m0"))
        createStatement().use { stmt ->
            stmt.executeQuery("SELECT rowid FROM watch_progress WHERE media_id = 'm0'").use { rs ->
                assertTrue(rs.next())
                assertEquals(1L, rs.getLong(1))
            }
        }
    }

    @Test
    fun invalidRestoredRowsFailTheTransactionEvenWhenMixedWithValidRows() = database {
        val rows = List(93) { i ->
            arrayOf<Any?>("site", "m$i", "", if (i == 91) null else "title", "", 80L, 100L, i, false, null)
        }
        assertThrows(SQLException::class.java) { writeRows(Change.RestoreWatch, rows) }
        rollback()
        assertTrue(values(Select.Watches, "media_id").isEmpty())
    }

    @Test
    fun failingCallbackEscapesJniWithoutRetryAndCanRollBack() = database {
        val calls = mutableListOf<Int>()
        val rows = List(451) { index ->
            arrayOf<Any?>("s", if (index == 226) null else "m", "event", index)
        }
        assertThrows(SQLException::class.java) { writeRows(Change.AppendEvents, rows) { calls.add(it) } }
        assertEquals(listOf(0, 225), calls)
        assertFalse(values(Select.EventKeys, "site_id||':'||media_id", "event").isEmpty())
        rollback()
        assertTrue(values(Select.EventKeys, "site_id||':'||media_id", "event").isEmpty())
    }

    @Test
    fun rollback_emits_no_rows() = database {
        write(Change.SaveFavorite, "s", "COMIC", "saved", "Title", "https://example/saved", "", 1L, "{}")
        assertEquals(listOf("saved"), values(Select.Favorites, "target_id"))
        rollback()
        assertTrue(values(Select.Favorites, "target_id").isEmpty())
    }

    @Test
    fun power_loss_keeps_one_complete_state() {
        assumeTrue(RustParsers.available)
        val dir = java.nio.file.Files.createTempDirectory("raven-power-loss").toFile()
        val db = java.io.File(dir, "raven.db")
        val snapshot = java.io.File(dir, "snapshot")
        fun snapshotFiles() {
            snapshot.deleteRecursively()
            snapshot.mkdirs()
            listOf("", "-wal").forEach { suffix ->
                val source = java.io.File(dir, "raven.db$suffix")
                if (source.exists()) source.copyTo(java.io.File(snapshot, "raven.db$suffix"), overwrite = true)
            }
        }
        fun favorites(file: java.io.File): List<String> =
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { connection ->
                connection.prepareStatement("SELECT target_id FROM favorites ORDER BY target_id").use { statement ->
                    statement.executeQuery().use { rows ->
                        buildList { while (rows.next()) add(rows.getString(1)) }
                    }
                }
            }
        try {
            DriverManager.getConnection("jdbc:sqlite:${db.absolutePath}").use { seed ->
                seed.createStatement().use { it.execute("PRAGMA journal_mode=WAL") }
                createSchema(seed)
                seed.autoCommit = false
                seed.write(Change.SaveFavorite, "s", "COMIC", "old-a", "", "", "", 1, "{}")
                seed.write(Change.SaveFavorite, "s", "COMIC", "old-b", "", "", "", 1, "{}")
                seed.commit()
            }
            DriverManager.getConnection("jdbc:sqlite:${db.absolutePath}").use { live ->
                live.createStatement().use { it.execute("PRAGMA journal_mode=WAL") }
                live.autoCommit = false
                live.write(Change.SaveFavorite, "s", "COMIC", "mid-a", "", "", "", 1, "{}")
                live.write(Change.SaveFavorite, "s", "COMIC", "mid-b", "", "", "", 1, "{}")
                // Power loss before commit: the on-disk family reopens as the complete old state.
                snapshotFiles()
                assertEquals(listOf("old-a", "old-b"), favorites(java.io.File(snapshot, "raven.db")))
                // Committed batch: the same copy shows the complete new state.
                live.commit()
                snapshotFiles()
                assertEquals(listOf("mid-a", "mid-b", "old-a", "old-b"), favorites(java.io.File(snapshot, "raven.db")))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
