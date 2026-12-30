package com.raven.app.core.database

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.domain.rustCatalog
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SmartShelfCatalogRuntime
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativeSmartCatalogTest {
    @Test
    fun productionShelfIncludesNovelFavoritesAndCachedTags() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            conn.execute("INSERT INTO favorites VALUES ('copynovel','NOVEL','n','书名','page','cover',10,'{}')")
            conn.execute("INSERT INTO favorites VALUES ('copynovel','TAG','t','标签','','',50,'{}')")
            conn.execute("INSERT INTO watch_progress VALUES ('asmr100','album','audio','播放','',1,2,20,0,'track:0')")
            conn.execute(
                "INSERT INTO media_tag_cache(site_id,media_id,tags_json,updated_at) VALUES ('asmr100','album',?,10)",
                listOf("""[{"slug":"rain","namespace":"theme","count":2}]"""),
            )
            val repo = ShelfRepository(ShelfDaos(), RustConnectionTransactionRunner(conn))
            val entries = repo.observeCatalog().first()
            assertEquals(listOf("album", "n"), entries.map { it.mediaId })
            assertEquals(MediaKind.AUDIO, entries.first().kind)
            assertEquals(MediaKind.NOVEL, entries.last().kind)
            assertEquals(listOf(TagRef("rain", namespace = "theme", count = 2)), entries.first().tags)
        }
    }

    @Test
    fun trackMarkerDecidesKindAndCompletionConsistentlyAcrossCatalogs() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            val marks = listOf("track:2", "track:0", "track:", "track:x", "track:1x", "track:０", null)
            val watches = marks.mapIndexed { index, marker ->
                val updated = 10L - index
                val id = "album-$index"
                conn.execute(
                    "INSERT INTO watch_progress VALUES ('asmr100',?,'','播放','',59000,60000,?,0,?)",
                    listOf(id, updated, marker),
                )
                WatchProgress(SiteId.ASMR100, id, "", "播放", "", 59_000, 60_000, updated, quality = marker)
            }
            val direct = RustConnectionTransactionRunner(conn).rustQueries.smartCatalog(null)
            assertEquals(listOf("album-0", "album-1"), direct.filter { it.kind == MediaKind.AUDIO }.map { it.mediaId })
            assertEquals(List(2) { false } + List(5) { true }, direct.map { it.completed })
            assertEquals(direct, rustCatalog(watches, emptyList(), emptyList(), emptyList(), emptyList(), emptyMap()))
            assertEquals(direct, SmartShelfEvaluator.kotlinCatalog(watches, emptyList(), emptyList(), emptyList(), emptyList(), emptyMap()))
            val rule = SmartShelf("audio", "收听", SmartShelfRule.UNFINISHED, MediaKind.AUDIO)
            assertEquals(direct.take(2), conn.shelfEntries(null, rule, 50))
        }
    }

    @Test
    fun seriesAndHiddenShelvesAreResolvedInsideTheSameRead() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(conn)
            val repo = ShelfRepository(ShelfDaos(), runner)
            runner {
                conn.execute("INSERT INTO shelves VALUES ('private','秘密','',0,0,NULL,1,1,0)")
                conn.execute("INSERT INTO shelf_items VALUES ('private','mangacopy','m:1','','SERIAL_COMIC','旧章节','',0,3,0,NULL,NULL,NULL)")
                conn.execute("INSERT INTO reading_progress VALUES ('mangacopy','m:1','c1','旧章节','封面','SERIAL_COMIC',1,4,0,4,0,'m','作品','书页')")
                conn.execute("INSERT INTO reading_progress VALUES ('mangacopy','m:2','c2','新章节','','SERIAL_COMIC',4,4,0,4,1,NULL,NULL,NULL)")
                conn.execute("INSERT INTO favorites VALUES ('mangacopy','COMIC','m','收藏名','旧链接','',2,'{}')")
                conn.execute("INSERT INTO favorites VALUES ('ehentai','COMIC','m','同名作品','另一地址','',1,'{}')")
                conn.execute("""INSERT INTO media_tag_cache VALUES ('mangacopy','m','[{"slug":"中文"}]','[]',4)""")
                conn.execute("INSERT INTO media_tag_cache VALUES ('ehentai','m','{','[]',4)")
                val items = runner.rustQueries.smartCatalog(null)
                assertEquals(listOf("m", "m:1", "m"), items.map { it.mediaId })
                val series = items.first()
                assertEquals("作品", series.title)
                assertEquals("书页", series.url)
                assertEquals("封面", series.coverUrl)
                assertEquals(MediaKind.SERIAL_COMIC, series.kind)
                assertEquals(listOf(TagRef("中文")), series.tags)
                assertEquals(1f, series.progressFraction)
                assertTrue(series.started && !series.completed)
                assertTrue(items.last().tags.isEmpty())
            }
            runner { conn.execute("UPDATE shelves SET is_hidden=1 WHERE id='private'") }
            assertEquals(listOf("同名作品"), repo.observeCatalog().first().map { it.title })
            val unlocked = PrivateLibraryVisibility(emptySet(), emptySet(), emptyMap(), revealPrivate = true)
            assertEquals(3, runner.rustQueries.smartCatalog(unlocked).size)
            val rule = SmartShelf("recent", "最近", SmartShelfRule.RECENT)
            fun count(policy: PrivateLibraryVisibility?) =
                requireNotNull(conn.shelfOverviews(policy, listOf(rule), 10)).single().matchCount
            assertEquals(1, count(null))
            assertEquals(3, count(unlocked))
            assertEquals(listOf("同名作品"), requireNotNull(conn.shelfEntries(null, rule, 10)).map { it.title })
            runner { conn.execute("INSERT INTO backup_restore_journal VALUES(1,'active',1,'{}','{}')") }
            assertTrue(runner.rustQueries.smartCatalog(unlocked).isEmpty())
            assertEquals(0, count(unlocked))
            assertTrue(requireNotNull(conn.shelfEntries(unlocked, rule, 10)).isEmpty())
            runner { conn.execute("DELETE FROM backup_restore_journal") }
            assertEquals(3, runner.rustQueries.smartCatalog(unlocked).size)
        }
    }

    @Test
    fun liveCatalogRefreshesAfterCommitAndNeverReplaysAnUnlockedRow() = runTest {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            val dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler))
            val runner = RustConnectionTransactionRunner(conn, dispatchers = dispatchers)
            val settings = SettingsDataStore(InMemoryPreferencesDataStore())
            settings.sites.setSiteHidden(SiteId.EHENTAI, true)
            val access = PrivateLibraryAccess(settings, scope = backgroundScope, transactionRunner = runner)
            access.current()
            val repo = ShelfRepository(
                ShelfDaos(), runner, privateLibrary = access, dispatchers = dispatchers,
                catalogRuntime = SmartShelfCatalogRuntime(scope = backgroundScope, debounceMs = 150L),
            )
            runner {
                conn.execute("INSERT INTO favorites VALUES ('ehentai','COMIC','m','未公开','','私有封面',1,'{}')")
                conn.execute("INSERT INTO favorites VALUES ('mangacopy','COMIC','m','原名','','',2,'{}')")
            }
            val rule = repo.saveSmartShelf(SmartShelf("recent", "最近", SmartShelfRule.RECENT))
            val previews = mutableListOf<List<String>>()
            val counts = mutableListOf<Int>()
            val details = mutableListOf<List<String>>()
            backgroundScope.launch {
                repo.observeSmartShelfOverviews { 10L }.collect { shelves ->
                    previews.add(shelves.singleOrNull()?.previewCoverUrls.orEmpty())
                    counts.add(shelves.singleOrNull()?.matchCount ?: 0)
                }
            }
            backgroundScope.launch {
                repo.observeSmartShelfEntries(rule.id) { 10L }.collect { rows -> details.add(rows.map { it.title }) }
            }
            val seen = mutableListOf<List<SmartShelfEntry>>()
            val collection = backgroundScope.launch { repo.observeCatalog().collect { seen.add(it) } }
            advanceTimeBy(200)
            assertEquals(listOf("原名"), seen.last().map { it.title })
            assertEquals(1, counts.last())
            assertTrue(previews.last().isEmpty())
            assertEquals(listOf("原名"), details.last())
            class Rollback : Exception("rollback")
            try {
                runner {
                    conn.execute("UPDATE favorites SET title='不应出现'")
                    throw Rollback()
                }
            } catch (failure: Rollback) {
                assertEquals("rollback", failure.message)
            }
            advanceTimeBy(200)
            assertEquals(1, seen.size)
            runner {
                conn.execute("UPDATE favorites SET title='新名' WHERE site_id='mangacopy'")
                conn.execute(
                    "INSERT INTO media_tag_cache VALUES('mangacopy','m',?,'[]',3)",
                    listOf("""[{"slug":"rain"}]"""),
                )
            }
            advanceTimeBy(250)
            assertEquals(2, seen.size)
            assertEquals("新名", seen.last().single().title)
            assertEquals(listOf(TagRef("rain")), seen.last().single().tags)
            access.unlock()
            advanceTimeBy(200)
            assertEquals(listOf("新名", "未公开"), seen.last().map { it.title })
            assertEquals(2, counts.last())
            assertEquals(listOf("私有封面"), previews.last())
            assertEquals(listOf("新名", "未公开"), details.last())
            collection.cancelAndJoin()
            advanceTimeBy(5_001)
            access.lock()
            assertTrue(repo.observeCatalog().first().none { it.title == "未公开" })
            assertEquals("新名", repo.observeCatalog().first { it.isNotEmpty() }.single().title)
            advanceTimeBy(200)
            assertEquals(1, counts.last())
            assertTrue(previews.last().isEmpty())
            assertEquals(listOf("新名"), details.last())
            access.duringRestore {
                advanceTimeBy(200)
                assertEquals(0, counts.last())
                assertTrue(previews.last().isEmpty() && details.last().isEmpty())
            }
            advanceTimeBy(200)
            assertEquals(1, counts.last())
            assertEquals(listOf("新名"), details.last())
        }
    }

    @Test
    fun summariesAndDetailMatchTheFullCatalogIncludingAdvancedRules() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(conn)
            val repo = ShelfRepository(ShelfDaos(), runner)
            conn.execute(
                """WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<503)
                    INSERT INTO watch_progress
                    SELECT 'asmr100','album-'||n,'','专辑 '||n,CASE WHEN n=502 THEN ' ' ELSE 'c'||n END,
                        59000,60000,n,0,'track:0' FROM ids""",
            )
            conn.execute("INSERT INTO favorites VALUES ('local','NOVEL','n','已下载','','本地',700,'{}')")
            conn.execute("INSERT INTO reading_progress VALUES ('local','old','','旧记录','','UNKNOWN',0,1,0,17,1,NULL,NULL,NULL)")
            conn.execute(
                """INSERT INTO media_tag_cache VALUES
                    ('asmr100','album-2','[{"slug":"rain","label":"聲音","namespace":"Theme"}]','[]',1),
                    ('asmr100','album-1','[{"slug":"theme:rain","label":"聲音"},{"slug":"skip"}]','[]',1)""",
            )
            val history = SmartShelf("history", "继续收听", SmartShelfRule.UNFINISHED)
            val tagged = history.copy(
                id = "tagged",
                filterSpec = SmartShelfFilterSpec(
                    includeTags = listOf("theme:rain", "声音"), excludeTags = listOf("skip"),
                    siteIds = listOf("asmr100"), completedState = "UNFINISHED",
                ),
            )
            val finished = history.copy(
                id = "finished",
                filterSpec = SmartShelfFilterSpec(mediaKinds = listOf("VIDEO"), completedState = "COMPLETED"),
            )
            val shelves = listOf(
                history, tagged, finished,
                SmartShelf("recent", "最近", SmartShelfRule.RECENT, MediaKind.NOVEL),
                SmartShelf("offline", "未看", SmartShelfRule.OFFLINE_UNSEEN, siteIdFilter = SiteId.LOCAL),
            )
            val catalog = runner.rustQueries.smartCatalog(null)
            val now = 701L
            val summaries = requireNotNull(conn.shelfOverviews(null, shelves, now))
            assertEquals(shelves.map { SmartShelfEvaluator.overview(it, catalog, now) }, summaries)
            assertEquals(503, summaries.first().matchCount)
            assertEquals(listOf("c503", "c501", "c500"), summaries.first().previewCoverUrls)
            assertEquals(listOf("album-2"), requireNotNull(conn.shelfEntries(null, tagged, now)).map { it.mediaId })
            assertEquals(listOf("old"), requireNotNull(conn.shelfEntries(null, finished, now)).map { it.mediaId })
            for (shelf in shelves) {
                assertEquals(SmartShelfEvaluator.evaluate(shelf, catalog, now), conn.shelfEntries(null, shelf, now))
            }
            val saved = repo.saveSmartShelf(history)
            val summary = repo.observeSmartShelfOverviews { now }.first().single()
            assertEquals(summaries.first().copy(shelf = saved), summary)
            assertEquals(503, repo.observeSmartShelfMatchCount(saved).first())
            assertEquals(500, repo.observeSmartShelfEntries(saved.id) { now }.first().size)
        }
    }

    @Test
    fun legacyTagRowsUseThePagedDecoderAndSqlFailuresPropagate() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            val repo = ShelfRepository(ShelfDaos(), RustConnectionTransactionRunner(conn))
            conn.execute("INSERT INTO favorites VALUES ('local','NOVEL','a','甲','','图',1,'{}'),('local','NOVEL','b','乙','','',2,'{}')")
            conn.execute("""INSERT INTO media_tag_cache VALUES ('local','a','[{"slug":"rain"}]','[]',1),('local','b','{','[]',2)""")
            val shelf = repo.saveSmartShelf(
                SmartShelf("rain", "雨", SmartShelfRule.RECENT, filterSpec = SmartShelfFilterSpec(includeTags = listOf("rain"))),
            )
            assertNull(conn.shelfOverviews(null, listOf(shelf), 3))
            assertNull(conn.shelfEntries(null, shelf, 3))
            assertEquals(listOf("a"), repo.observeSmartShelfEntries(shelf) { 3L }.first().map { it.mediaId })
            assertEquals(1, repo.observeSmartShelfOverviews { 3L }.first().single().matchCount)
            conn.execute("DROP TABLE media_tag_cache")
            val failure = assertThrows(IllegalStateException::class.java) { conn.shelfOverviews(null, listOf(shelf), 3) }
            assertTrue(failure.message.orEmpty().contains("Smart catalog query failed"))
        }
    }

    @Test
    fun snapshotSpanningMultipleFramesKeepsAllWorks() = runBlocking {
        NativeSqliteConnection.openInMemory().use { conn ->
            conn.bootstrapSchema()
            conn.execute(
                """WITH RECURSIVE ids(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM ids WHERE n<256)
                    INSERT INTO favorites
                    SELECT 'local','COMIC',CAST(n AS TEXT),'本地','',hex(zeroblob(32768)),n,'{}' FROM ids""",
            )
            val (more, first) = conn.catalogPage(0, null)
            assertTrue(more && first.size in 1..256)
            val runner = RustConnectionTransactionRunner(conn)
            val entries = runner.rustQueries.smartCatalog(null)
            val repo = ShelfRepository(ShelfDaos(), runner)
            val rule = SmartShelf("offline", "本地", SmartShelfRule.OFFLINE_UNSEEN)
            assertNull(conn.shelfEntries(null, rule, 300))
            assertEquals(entries, repo.observeSmartShelfEntries(rule).first())
            assertEquals((256 downTo 0).map { it.toString() }, entries.map { it.mediaId })
            assertTrue(entries.all { it.isOffline && it.coverUrl.length == 65_536 })
        }
    }
}
