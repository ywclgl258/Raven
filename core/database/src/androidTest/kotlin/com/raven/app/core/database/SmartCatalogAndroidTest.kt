package com.raven.app.core.database

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.domain.rustCatalog
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.repository.decodedTagRows
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartCatalogAndroidTest {
    @Test
    fun nativeMergePreservesFullRowsAndStableOrdering() {
        RustParsers.loadOrThrow()
        val items = List(1024) {
            ShelfItem("saved", SiteId.ASMR100, "album-$it", "page-$it", MediaKind.AUDIO, "专辑 $it", addedAt = 1)
        }
        val watches = items.mapIndexed { i, item ->
            WatchProgress(
                item.siteId, item.mediaId, "", "历史 $i", "cover-$i",
                positionMs = 59_000, durationMs = 60_000, updatedAt = 2, quality = "track:0",
            )
        }
        val tasks = items.take(512).mapIndexed { i, item ->
            DownloadItem(
                "task-$i", item.siteId, item.mediaId, "", "离线 $i", "", DownloadKind.AUDIO,
                if (i % 2 == 0) DownloadStatus.COMPLETED else DownloadStatus.PAUSED, createdAt = 1, updatedAt = 2,
            )
        }
        val tags = items.associate { it.compositeKey to listOf(TagRef(it.mediaId)) }
        fun kotlin() = SmartShelfEvaluator.kotlinCatalog(watches, emptyList(), emptyList(), items, tasks, tags)
        fun native() = requireNotNull(rustCatalog(watches, emptyList(), emptyList(), items, tasks, tags))

        val expected = kotlin()
        val unicodeKey = "中文🌙".repeat(128)
        val wide = items.take(150).map { it.copy(mediaId = unicodeKey + it.mediaId) }
        assertEquals(
            wide.map { it.mediaId },
            requireNotNull(rustCatalog(emptyList(), emptyList(), emptyList(), wide, emptyList(), emptyMap())).map { it.mediaId },
        )
        val rejections = RustParsers.rejectedFrames()[96]
        val legacy = RustContract.legacyCounts()[96]
        val actual = SmartShelfEvaluator.buildCatalog(watches, emptyList(), emptyList(), items, tasks, tags)
        assertEquals(expected, actual)
        val rule = SmartShelf("history", "继续收听", SmartShelfRule.UNFINISHED)
        assertEquals(items.size, SmartShelfEvaluator.countMatches(rule, actual, 2))
        assertEquals(expected.take(500), SmartShelfEvaluator.evaluate(rule, actual, 2))

        compare(expected, "catalogRustNs", "catalogKotlinNs", ::native, ::kotlin)
        assertEquals(rejections, RustParsers.rejectedFrames()[96])
        assertEquals(legacy, RustContract.legacyCounts()[96])
    }

    @Test
    fun directDatabaseCatalogMatchesProjectedSources() {
        RustParsers.loadOrThrow()
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            conn.execute("INSERT INTO shelves VALUES ('saved','收藏','',0,0,NULL,1,1,0)")
            conn.execute(
                """WITH RECURSIVE ids(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM ids WHERE n<1023)
                    INSERT INTO shelf_items
                    SELECT 'saved','asmr100','album-'||n,'page-'||n,'AUDIO','专辑 '||n,'',n,1,0,NULL,NULL,NULL FROM ids""",
            )
            conn.execute(
                """INSERT INTO watch_progress
                    SELECT site_id,media_id,'','历史 '||position,'cover-'||position,59000,60000,2,0,'track:0' FROM shelf_items""",
            )
            conn.execute(
                """INSERT INTO download_items
                    SELECT 'task-'||position,site_id,media_id,'','离线 '||position,'','AUDIO',
                        CASE WHEN position%2=0 THEN 'COMPLETED' ELSE 'PAUSED' END,NULL,'',0,0,0,0,NULL,'[]',
                        NULL,NULL,NULL,0,'PRIVATE',NULL,1,2,0,NULL,'[]' FROM shelf_items WHERE position<512""",
            )
            conn.execute(
                """INSERT INTO media_tag_cache(site_id,media_id,tags_json,updated_at)
                    SELECT site_id,media_id,'[{"slug":"' || media_id || '"}]',2 FROM shelf_items""",
            )
            fun rows(select: Select) = conn.query(requireNotNull(select.sql(0)))
            fun projected(): List<SmartShelfEntry> {
                val tags = rows(Select.TagRows).map { it.toMediaTagCache() }
                val values = tags.map { it.tagsJson }.decodedTagRows()
                return SmartShelfEvaluator.buildCatalog(
                    watchProgress = rows(Select.Watches).map { it.toWatchProgress().toDomain() },
                    readingProgress = rows(Select.Readings).map { it.toReadingProgress().toDomain() },
                    favorites = rows(Select.MediaFavorites).map { it.toFavorite().toDomain() },
                    shelfItems = rows(Select.AllShelfItems).map { it.toShelfItem().toDomain() },
                    downloads = rows(Select.DownloadCatalog).map { it.toDownloadCatalogRow().toCatalogDownloadItem() },
                    cachedTags = tags.indices.associate { "${tags[it].siteId}:${tags[it].mediaId}" to values[it] },
                )
            }
            fun direct(): List<SmartShelfEntry> {
                val (more, items) = conn.catalogPage(0, null)
                check(!more)
                return items
            }
            val expected = projected()
            assertEquals(1024, expected.size)
            assertEquals(256, expected.count { it.isOffline })
            assertEquals(listOf(TagRef("album-0")), expected.first().tags)
            val history = SmartShelf("history", "继续收听", SmartShelfRule.UNFINISHED)
            val tagged = history.copy(id = "tag", filterSpec = SmartShelfFilterSpec(includeTags = listOf("album-0")))
            val summaries = requireNotNull(conn.shelfOverviews(null, listOf(history, tagged), 2))
            assertEquals(listOf(1024, 1), summaries.map { it.matchCount })
            assertEquals(expected.take(3).map { it.coverUrl }, summaries.first().previewCoverUrls)
            assertEquals(expected.take(500), conn.shelfEntries(null, history, 2))
            assertEquals(expected.take(1), conn.shelfEntries(null, tagged, 2))
            compare(expected, "catalogDirectNs", "catalogProjectedNs", ::direct, ::projected)
            conn.execute("DELETE FROM shelf_items")
            conn.execute("UPDATE watch_progress SET quality='track:x' WHERE media_id='album-1023'")
            val audio = history.copy(mediaKindFilter = MediaKind.AUDIO)
            assertEquals(1023, requireNotNull(conn.shelfOverviews(null, listOf(audio), 2)).single().matchCount)
            assertEquals(projected(), direct())
        }
    }

    private fun compare(
        expected: List<SmartShelfEntry>,
        key: String,
        referenceKey: String,
        candidate: () -> List<SmartShelfEntry>,
        reference: () -> List<SmartShelfEntry>,
    ) {
        fun measure(samples: MutableList<Long>, run: () -> List<SmartShelfEntry>) {
            val start = System.nanoTime()
            val result = run()
            samples.add(System.nanoTime() - start)
            assertEquals(expected, result)
        }
        val candidateNs = mutableListOf<Long>()
        val referenceNs = mutableListOf<Long>()
        repeat(5) {
            assertEquals(expected, candidate())
            assertEquals(expected, reference())
        }
        repeat(20) {
            if (it % 2 == 0) measure(candidateNs, candidate)
            measure(referenceNs, reference)
            if (it % 2 != 0) measure(candidateNs, candidate)
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0,
            Bundle().apply {
                putString(key, candidateNs.joinToString(","))
                putString(referenceKey, referenceNs.joinToString(","))
            },
        )
    }
}
