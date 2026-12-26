package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.FakeRavenDb
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class MediaTagCacheBatchTest {
    @Test
    fun embeddedNamespacesAndUnicodeLabelsRetainPlatformKeys() {
        val tags = listOf(
            TagRef("作者２: TWO_words", "作者：标题"),
            TagRef("", "分组: two-words"),
            TagRef("𠀀: two words", "补充平面"),
            TagRef("书 名: two words"),
            TagRef("two\u3000words"),
            TagRef("two\u00a0words"),
            TagRef("A", "无关\u3000标签"),
        )
        val updates = listOf(TagUpdate(emptyList(), tags))
        val expected = listOf(tags[0], tags[2], tags[3], tags[4], tags[5], tags[6])
        val actual = updates.encodedTagUpdates()
        assertEquals(expected, RavenTypeConverters.decodeTagRefList(requireNotNull(actual.single())))
        if (RustParsers.available) assertEquals(actual, updates.nativeTagUpdates())
    }

    @Test
    fun retainsFirstMetadataAndDecodesLegacyRowsIndependently() {
        val saved = TagRef("category:two_words", "原名", "Tag", count = 0)
        val other = TagRef("two-words", "作者", "author")
        val byLabel = TagRef("", "a \"quote\"\n", count = 31)
        val incoming = listOf(TagRef("Two Words", "新名", "tag"), other, byLabel, TagRef("---", ""))
        val updates = listOf(
            TagUpdate(listOf(saved), incoming),
            TagUpdate(listOf(other), listOf(TagRef(" ", ""))),
        )
        val result = updates.encodedTagUpdates()
        val expected = listOf(saved, other, byLabel)
        assertEquals(expected, RavenTypeConverters.decodeTagRefList(requireNotNull(result.first())))
        assertNull(result.last())
        val stored = listOf(requireNotNull(result.first()), "{", """[{"slug":"one","unknown":1}]""", "[]")
        val rows = stored.map(RavenTypeConverters::decodeTagRefList)
        assertEquals(rows, stored.decodedTagRows())
        if (RustParsers.available) {
            assertEquals(result, updates.nativeTagUpdates())
            assertEquals(rows, stored.nativeTagRows())
        }
    }

    @Test
    fun chunkedUpdatesPreserveAuthorsAndIncognitoSites() = runTest {
        val db = FakeRavenDb()
        val repo = MediaTagCacheRepository(db.mediaTagCache, db.transactionRunner, isIncognito = { it == SiteId.HITOMI })
        val site = SiteId.NHENTAI
        repo.upsertAuthors(site, "1", listOf(TagRef("writer")))
        val entries = (1..501).associate { (site to it.toString()) to listOf(TagRef("塗鴉"), TagRef("涂鸦")) }
        repo.upsertBatch(entries + ((SiteId.HITOMI to "1") to listOf(TagRef("private"))))
        assertEquals(501, repo.observeAllTags().first().size)
        assertEquals(listOf(TagRef("塗鴉")), repo.getTags(site, "501"))
        assertEquals(listOf(TagRef("writer")), repo.observeAllAuthors().first()["${site.value}:1"])
        assertEquals(emptyList<TagRef>(), repo.getTags(SiteId.HITOMI, "1"))
    }

    @Test
    fun rustRunnerUsesTagRowsByIdsForMultiIdAndChunkedLookups() = runTest {
        assumeTrue(RustParsers.load())
        val singlePlaceholderSql = requireNotNull(Select.TagRowsByIds.sql(2))
        assertTrue(singlePlaceholderSql.contains("WHERE site_id=? AND media_id IN (?)"))
        val maxChunkSql = requireNotNull(Select.TagRowsByIds.sql(501))
        assertEquals(501, maxChunkSql.count { it == '?' })

        val dir = Files.createTempDirectory("raven_tag_cache_by_ids").toFile()
        val dbFile = File(dir, "raven.db")
        try {
            NativeSqliteConnection.openForCutover(dbFile.absolutePath).use { connection ->
                connection.bootstrapSchema()
                val runner = RustConnectionTransactionRunner(connection)
                val repo = MediaTagCacheRepository(
                    mediaTagCacheDao = null,
                    transactionRunner = runner,
                    libraryQueryDao = null,
                )
                val site = SiteId.NHENTAI
                val entries = (1..505).associate { (site to it.toString()) to listOf(TagRef("tag-$it")) }
                repo.upsertBatch(entries)

                val twoRows = repo.getTagsBySiteAndIds(site, listOf("1", "505"))
                assertEquals(
                    mapOf("${site.value}:1" to listOf(TagRef("tag-1")), "${site.value}:505" to listOf(TagRef("tag-505"))),
                    twoRows,
                )

                val dupRows = repo.getTagsBySiteAndIds(site, listOf("2", "2"))
                assertEquals(mapOf("${site.value}:2" to listOf(TagRef("tag-2"))), dupRows)

                val chunkedIds = (1..501).map(Int::toString)
                val chunkedRows = repo.getTagsBySiteAndIds(site, chunkedIds)
                assertEquals(501, chunkedRows.size)
                assertEquals(listOf(TagRef("tag-501")), chunkedRows["${site.value}:501"])
                assertNull(chunkedRows["${site.value}:502"])
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
