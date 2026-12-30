package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * P4 step 3 database-file evidence.
 *
 * - [no_room_writer_after_cutover] is the positive acceptance: a real repository
 *   ([FavoriteRepository]) performs its business actions through
 *   [RustConnectionTransactionRunner] on the Rust-owned [NativeSqliteConnection], with the
 *   JVM/Room DAO write entry points counted and rejecting — the count must stay 0 — and the
 *   data is readable after a JVM-side reopen.
 * - [rust_connection_writes_survive_jvm_reopen_smoke] is only a cross-driver persistence
 *   smoke (raw op 551, bypasses repositories): it does not prove the cutover acceptance.
 */
class CutoverDatabaseTest {
    @Test
    fun no_room_writer_after_cutover() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_acceptance").toFile()
        val file = File(dir, "raven.db")
        try {
            // Pre-cutover: JVM/Room-side schema + FTS triggers, then the JVM writer is closed.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            // A Room-owned file is refused by the plain open (preference-store path) and only
            // accepted through the explicit cutover takeover.
            assertThrows(IllegalStateException::class.java) { NativeSqliteConnection.open(file.absolutePath) }
            val dao = CountingRejectingFavoriteDao()
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val committed = mutableListOf<String>()
                val repository = FavoriteRepository(
                    favoriteDao = dao,
                    transactionRunner = RustConnectionTransactionRunner(
                        connection,
                        notifier = { committed.addAll(it) },
                    ),
                    clock = { 5L },
                )
                runBlocking {
                    repository.add(
                        FavoriteItem(SiteId.R34V, "cutover-fav", FavoriteKind.COMIC, "Cutover Title", "", addedAt = 2),
                    )
                    repository.remove(SiteId.R34V, FavoriteKind.COMIC, "cutover-fav")
                    repository.add(
                        FavoriteItem(SiteId.R34V, "cutover-fav", FavoriteKind.COMIC, "Cutover Title", "", addedAt = 2),
                    )
                }
                assertEquals("JVM/Room write entry point ran after cutover", 0, dao.writeAttempts)
                assertTrue(committed.contains("favorites"))
            }
            // Restart: the JVM side reads back what the repository wrote through the Rust connection.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { restarted ->
                assertEquals(
                    listOf(listOf("cutover-fav")),
                    restarted.rows("SELECT target_id FROM favorites WHERE site_id = 'r34v'"),
                )
                assertEquals(
                    "1",
                    restarted.scalar(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:cutover*'",
                    ),
                )
                assertEquals("ok", restarted.scalar("PRAGMA integrity_check"))
                // Room identity row is preserved for a Room-based read path / rollback.
                assertEquals(
                    RavenDatabase.ROOM_IDENTITY_HASH,
                    restarted.scalar("SELECT identity_hash FROM room_master_table WHERE id = 42"),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rust_bootstrap_creates_fresh_v20_and_migrates_v1_to_v20_without_room() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_rust_bootstrap").toFile()
        try {
            // Fresh: an empty file (no Room, no schema) is bootstrapped by the Rust connection alone.
            val fresh = File(dir, "fresh.db")
            fresh.createNewFile()
            NativeSqliteConnection.openForCutover(fresh.absolutePath).use { connection ->
                assertEquals("created", connection.bootstrapSchema())
                assertEquals("up_to_date", connection.bootstrapSchema())
                assertEquals(
                    "20",
                    connection.query("PRAGMA user_version").single().single().toString(),
                )
            }
            openLibraryDatabase(fresh).use { connection ->
                assertEquals(
                    "1",
                    connection.query("SELECT COUNT(*) FROM shelves WHERE id = '${Shelf.WATCH_LATER_ID}'")
                        .single().single().toString(),
                )
                assertEquals(
                    "42",
                    connection.query(
                        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
                    ).single().single().toString(),
                )
                assertEquals("ok", connection.integrityCheck())
            }

            // Upgrade: a v1 database (exported schema + one favorite) migrates 1 -> 20 in Rust.
            val legacy = File(dir, "legacy.db")
            DriverManager.getConnection("jdbc:sqlite:${legacy.absolutePath}").use { jvm ->
                createSchema(jvm, version = 1)
                jvm.createStatement().use { statement ->
                    statement.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('mangacopy', 'SERIAL_COMIC', 't-v1', '钢之炼金术师', 'https://example.invalid/fma', '', 7, '{}')",
                    )
                }
            }
            NativeSqliteConnection.openForCutover(legacy.absolutePath).use { connection ->
                assertEquals("migrated:1->20", connection.bootstrapSchema())
                assertEquals("up_to_date", connection.bootstrapSchema())
                assertEquals(
                    "20",
                    connection.query("PRAGMA user_version").single().single().toString(),
                )
                assertEquals(
                    listOf(listOf("钢之炼金术师")),
                    connection.query("SELECT title FROM favorites WHERE target_id = 't-v1'"),
                )
                assertEquals(
                    "1",
                    connection.query(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '钢之炼金术师'",
                    ).single().single().toString(),
                )
                assertEquals("ok", connection.integrityCheck())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun migrated_v1_to_v20_media_tag_cache_maps_through_rust_native_queries() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_tag_cache_order").toFile()
        val legacy = File(dir, "legacy_v2_tags.db")
        try {
            // Build a v2 database where media_tag_cache has (site_id, media_id, tags_json, updated_at).
            // Rust's 13 -> 14 ALTER TABLE appends authors_json at the end, unlike fresh v20 DDL.
            DriverManager.getConnection("jdbc:sqlite:${legacy.absolutePath}").use { jvm ->
                createSchema(jvm, version = 2)
                jvm.createStatement().use { statement ->
                    statement.execute(
                        "INSERT INTO media_tag_cache (site_id, media_id, tags_json, updated_at) " +
                            "VALUES ('eh', '123', '[\"a\"]', 999)",
                    )
                }
            }
            NativeSqliteConnection.openForCutover(legacy.absolutePath).use { connection ->
                assertEquals("migrated:2->20", connection.bootstrapSchema())
                val cols = connection.query("PRAGMA table_info(`media_tag_cache`)").map { it[1] }
                assertEquals(listOf("site_id", "media_id", "tags_json", "updated_at", "authors_json"), cols)

                val runner = RustConnectionTransactionRunner(connection)
                val queries = runner.rustQueries
                runBlocking {
                    val all = queries.observeTags(RustSqlQuery(checkNotNull(Select.TagRows.sql(0)), emptyArray())).first()
                    val bySite = queries.tags(RustSqlQuery(checkNotNull(Select.TagRowsBySite.sql(1)), arrayOf("eh")))
                    val single = queries.tag(RustSqlQuery(checkNotNull(Select.TagRow.sql(2)), arrayOf("eh", "123")))
                    val byIds = queries.tags(RustSqlQuery(checkNotNull(Select.TagRowsByIds.sql(2)), arrayOf("eh", "123")))
                    for (row in listOf(all.single(), bySite.single(), checkNotNull(single), byIds.single())) {
                        assertEquals("eh", row.siteId)
                        assertEquals("123", row.mediaId)
                        assertEquals("[\"a\"]", row.tagsJson)
                        assertEquals("[]", row.authorsJson)
                        assertEquals(999L, row.updatedAt)
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cutover_seed_installs_fts_triggers_and_default_shelf_idempotently() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_seed").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm -> createSchema(jvm) }
            repeat(2) { openLibraryDatabase(file).close() }
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { restarted ->
                assertEquals(
                    listOf(listOf(Shelf.WATCH_LATER_ID)),
                    restarted.rows("SELECT id FROM shelves"),
                )
                assertEquals(
                    "42",
                    restarted.scalar(
                        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
                    ),
                )
                assertEquals("ok", restarted.scalar("PRAGMA integrity_check"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun independent_coroutine_on_the_same_thread_is_not_a_nested_transaction() =
        runBlocking(Dispatchers.Default) {
            supervisorScope {
                assumeTrue(RustParsers.load())
                val dir = Files.createTempDirectory("raven_cutover_isolated").toFile()
                val file = File(dir, "raven.db")
                try {
                    DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                        createSchema(jvm)
                        jvm.createStatement().use { statement ->
                            checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                                .forEach(statement::execute)
                        }
                    }
                    NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                        val runner = RustConnectionTransactionRunner(connection)
                        val single = Executors.newSingleThreadExecutor { Thread(it, "cutover-single") }.asCoroutineDispatcher()
                        try {
                            val started = CompletableDeferred<Unit>()
                            val release = CompletableDeferred<Unit>()
                            // A: transaction that suspends on a single-threaded dispatcher; it fails on
                            // purpose, so it runs as a Deferred whose failure is awaited, never uncaught.
                            val a = async(single) {
                                runner {
                                    runner.write(
                                        Change.SaveFavorite, "r34v", "COMIC", "a-row", "A", "", "", 2L, "{}",
                                    )
                                    started.complete(Unit)
                                    release.await()
                                    error("rollback A")
                                }
                            }
                            started.await()
                            // B: an independent call on the same thread while A is suspended. It must
                            // wait for A's transaction and then commit on its own — never join it.
                            val b = async(single) {
                                runner {
                                    runner.write(
                                        Change.SaveFavorite, "r34v", "COMIC", "b-row", "B", "", "", 3L, "{}",
                                    )
                                }
                            }
                            // Yield the single thread so B would run if it were mistakenly treated as
                            // nested (it must not finish before A's transaction ends).
                            yield()
                            assertFalse(b.isCompleted)
                            release.complete(Unit)
                            assertTrue(runCatching { a.await() }.exceptionOrNull()?.message == "rollback A")
                            assertEquals(1, b.await())

                            // Nested call from inside the transaction coroutine on another dispatcher.
                            val nested = withContext(single) {
                                runner {
                                    withContext(Dispatchers.Default) {
                                        runner.write(
                                            Change.SaveFavorite, "r34v", "COMIC", "nested-row", "N", "", "", 4L,
                                            "{}",
                                        )
                                    }
                                }
                            }
                            assertEquals(1, nested)
                        } finally {
                            single.close()
                        }
                        val rows = connection.query("SELECT target_id FROM favorites ORDER BY target_id").map { row ->
                            row.single() as String
                        }
                        assertEquals(listOf("b-row", "nested-row"), rows)
                    }
                } finally {
                    dir.deleteRecursively()
                }
            }
        }

    @Test
    fun rust_connection_runner_nests_rolls_back_and_returns_inserted_ids() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_runner").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val runner = RustConnectionTransactionRunner(connection)
                val affected = runBlocking {
                    runner {
                        runner {
                            runner.write(
                                Change.SaveFavorite, "r34v", "COMIC", "nested", "Nested Title", "", "", 2L, "{}",
                            )
                        }
                    }
                }
                assertEquals(1, affected)

                val sessionId = runBlocking {
                    runner.insert(
                        Change.SaveSession,
                        arrayOf("r34v", "m1", "Session Title", "COMIC", 5L, 100L, 2L),
                    )
                }
                assertEquals(1L, sessionId)

                val rollback = runBlocking {
                    runCatching {
                        runner {
                            runner.write(
                                Change.SaveFavorite, "r34v", "COMIC", "rolled-back", "Rolled Back", "", "", 3L, "{}",
                            )
                            error("abort before commit")
                        }
                    }
                }
                assertTrue(rollback.isFailure)

                assertEquals(
                    listOf(listOf("nested")),
                    connection.query("SELECT target_id FROM favorites WHERE site_id = 'r34v'").map { row ->
                        row.map { it as String? }
                    },
                )
                assertEquals(
                    listOf(listOf(1L, "m1")),
                    connection.query("SELECT id, media_id FROM reading_sessions ORDER BY id").map { row ->
                        row.map { if (it is Number) it.toLong() else it }
                    },
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rust_connection_writes_survive_jvm_reopen_smoke() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover").toFile()
        val file = File(dir, "raven.db")
        try {
            // 1) Pre-cutover: the JVM writer creates the exported v20 schema, FTS triggers and a seed row.
            val jvm = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
            createSchema(jvm)
            jvm.createStatement().use { statement ->
                checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                    .forEach(statement::execute)
                statement.execute(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                        "VALUES ('nhentai', 'COMIC', 'seed', 'Seed Title', '', '', 1, '{}')",
                )
            }
            // 2) Cutover closes the JVM writer: a JVM write attempt after cutover must fail.
            jvm.close()
            assertTrue(
                runCatching {
                    jvm.createStatement().use {
                        it.executeUpdate(
                            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                                "VALUES ('nhentai', 'COMIC', 'jvm-after-cutover', 'JVM', '', '', 2, '{}')",
                        )
                    }
                }.isFailure,
            )

            // 3) Sole writer: Rust connection on the same file; no JVM statement takes part.
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                assertEquals(
                    1,
                    connection.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES (?1, ?2, ?3, ?4, '', '', ?5, '{}')",
                        listOf("r34v", "COMIC", "rust-write", "Rust Title", 2),
                    ),
                )
                assertEquals(listOf("favorites"), connection.takeCommittedChanges())
                assertEquals(0, connection.execute("DELETE FROM favorites WHERE target_id = 'ghost'"))
            }

            // 4) Restart: a fresh JVM connection reads the Rust-written row and its FTS entry.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { restarted ->
                assertEquals(
                    listOf(listOf("rust-write")),
                    restarted.rows("SELECT target_id FROM favorites WHERE site_id = 'r34v'"),
                )
                assertEquals(
                    "1",
                    restarted.scalar(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:rust*'",
                    ),
                )
                assertEquals("ok", restarted.scalar("PRAGMA integrity_check"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cutover_reads_and_reactive_flows_work_without_room_database() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_rust_reads").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val runner = RustConnectionTransactionRunner(connection)
                runBlocking {
                    // Observe favorites with NO Room database open at all.
                    val initial = runner.read(Select.Favorites, native = { favorites(it) }) {
                        error("Room fallback must not be called in cutover mode")
                    }
                    val emitted = java.util.concurrent.LinkedBlockingQueue<List<String>>()
                    val collector = launch(kotlinx.coroutines.Dispatchers.IO) {
                        initial.collect { rows -> emitted.put(rows.map { it.targetId }) }
                    }
                    try {
                        assertEquals(emptyList<String>(), emitted.poll(5, java.util.concurrent.TimeUnit.SECONDS))

                        runner {
                            runner.write(
                                Change.SaveFavorite, "nhentai", "COMIC", "rust-read-1", "Rust Read", "https://example.invalid/1", "", 10L, "{}",
                            )
                            runner.write(
                                Change.SaveFavorite, "nhentai", "COMIC", "rust-read-2", "Rust Read Two", "https://example.invalid/2", "", 20L, "{}",
                            )
                        }
                        var latest = emptyList<String>()
                        val deadline = System.currentTimeMillis() + 5_000L
                        while (System.currentTimeMillis() < deadline && latest != listOf("rust-read-2", "rust-read-1")) {
                            latest = emitted.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS) ?: latest
                        }
                        assertEquals(listOf("rust-read-2", "rust-read-1"), latest)

                        // One-shot reads and watch progress round-trip without Room.
                        runner {
                            runner.write(
                                Change.SaveWatch, "r34v", "vid-1", "https://example.invalid/v1", "Video 1", "", 1_500L, 60_000L, 30L, false, "1080p", 500,
                            )
                        }
                        val watch = runner.read(Select.Watch, "r34v", "vid-1", native = { watch(it) }) {
                            error("Room fallback must not be called")
                        }
                        assertEquals("Video 1", watch?.title)
                        assertEquals(1_500L, watch?.positionMs)
                        assertEquals("1080p", watch?.quality)
                        assertEquals(false, watch?.completed)

                        // Invalid argument count must fail loudly on cutover instead of invoking Room fallback.
                        var fallbackCalled = false
                        val invalidRead = runCatching {
                            runner.read(Select.Watch, "only-one-arg", native = { watch(it) }) {
                                fallbackCalled = true
                                null
                            }
                        }
                        assertTrue("cutover read must refuse Room fallback", invalidRead.isFailure)
                        assertEquals(false, fallbackCalled)
                        assertTrue(
                            invalidRead.exceptionOrNull()?.message.orEmpty().contains("refusing Room fallback"),
                        )
                    } finally {
                        collector.cancel()
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rust_connection_runner_notifies_committed_tables_once_per_transaction() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_notify").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val notified = mutableListOf<List<String>>()
                val runner = RustConnectionTransactionRunner(connection, notifier = { tables -> notified += tables })
                runBlocking {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "notify-a", "A", "", "", 2L, "{}",
                        )
                    }
                }
                assertEquals(listOf(listOf("favorites")), notified)

                val rolledBack = runBlocking {
                    runCatching {
                        runner {
                            runner.write(
                                Change.SaveFavorite, "r34v", "COMIC", "notify-b", "B", "", "", 3L, "{}",
                            )
                            error("abort before commit")
                        }
                    }
                }
                assertTrue(rolledBack.isFailure)
                assertEquals("rollback must not notify", 1, notified.size)

                runBlocking {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "notify-c", "C", "", "", 4L, "{}",
                        )
                        runner {
                            runner.write(
                                Change.SaveFavorite, "r34v", "COMIC", "notify-d", "D", "", "", 5L, "{}",
                            )
                        }
                    }
                }
                assertEquals("nested transaction notifies once", 2, notified.size)
                assertEquals(listOf("favorites"), notified[1])
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun maintenance_window_waits_for_in_flight_and_blocks_new_transactions() = runBlocking(Dispatchers.Default) {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_window").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val runner = RustConnectionTransactionRunner(connection)
                val started = CompletableDeferred<Unit>()
                val releaseTransaction = CompletableDeferred<Unit>()
                val inFlight = launch {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "inflight", "In flight", "", "", 2L, "{}",
                        )
                        started.complete(Unit)
                        releaseTransaction.await()
                    }
                }
                started.await()
                val windowEntered = CompletableDeferred<Unit>()
                val releaseWindow = CompletableDeferred<Unit>()
                val maintenance = launch {
                    runner.maintenanceWindow {
                        windowEntered.complete(Unit)
                        releaseWindow.await()
                    }
                }
                yield()
                assertFalse("maintenance must wait for the in-flight transaction", windowEntered.isCompleted)
                releaseTransaction.complete(Unit)
                inFlight.join()
                windowEntered.await()
                val next = launch {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "after", "After", "", "", 3L, "{}",
                        )
                    }
                }
                yield()
                assertFalse("new transaction must wait for the maintenance window", next.isCompleted)
                releaseWindow.complete(Unit)
                maintenance.join()
                next.join()
                assertEquals(
                    listOf(listOf("after"), listOf("inflight")),
                    connection.query("SELECT target_id FROM favorites ORDER BY target_id"),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cutover_maintenance_seals_verifies_switches_and_is_repeatable() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_step4").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                    statement.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('nhentai', 'COMIC', 'seed', 'Seed Title', '', '', 1, '{}')",
                    )
                }
            }
            val cutover = DatabaseCutover(file)
            val first = cutover.run()
            assertEquals(DatabaseCutover.Phase.SWITCHED, first.phase)
            assertFalse(first.resumed)
            assertEquals(1L, first.keyRecords)
            assertEquals("SWITCHED", cutover.journalFile.readText().trim())
            assertFalse(File("${file.absolutePath}.cutover-snapshot").exists())

            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                jvm.createStatement().use { statement ->
                    statement.executeQuery(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:seed*'",
                    ).use { rows ->
                        assertTrue(rows.next())
                        assertEquals(1, rows.getInt(1))
                    }
                }
            }

            // A write after the switch survives repeating the procedure: the old snapshot is
            // already consumed and must never replace the live file again.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                jvm.createStatement().use {
                    it.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('nhentai', 'COMIC', 'post', 'Post', '', '', 2, '{}')",
                    )
                }
            }
            val again = DatabaseCutover(file).run()
            assertEquals(DatabaseCutover.Phase.SWITCHED, again.phase)
            assertTrue(again.resumed)
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                jvm.createStatement().use { statement ->
                    statement.executeQuery("SELECT target_id FROM favorites ORDER BY target_id").use { rows ->
                        val ids = buildList { while (rows.next()) add(rows.getString(1)) }
                        assertEquals(listOf("post", "seed"), ids)
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cutover_recovery_finishes_verified_snapshot_and_never_overwrites_new_writes() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_recover").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                    statement.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('nhentai', 'COMIC', 'seed', 'Seed Title', '', '', 1, '{}')",
                    )
                }
            }
            // Simulate a crash right after VERIFIED: snapshot exists, live is still the original.
            val snapshot = File(dir, "raven.db.cutover-snapshot")
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                check(connection.walCheckpointTruncate().first == 0)
                connection.snapshotTo(snapshot.absolutePath)
            }
            val journal = File(dir, "raven.db.cutover-journal")
            journal.writeText("VERIFIED")
            val recovered = DatabaseCutover(file).run()
            assertEquals(DatabaseCutover.Phase.SWITCHED, recovered.phase)
            assertTrue(recovered.resumed)
            assertEquals(1L, recovered.keyRecords)
            assertFalse(snapshot.exists())
            assertEquals("SWITCHED", journal.readText().trim())

            // Simulate a stale journal after the atomic rename: no snapshot exists, and a write
            // made after the switch must not be overwritten by recovery.
            journal.writeText("VERIFIED")
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                jvm.createStatement().use {
                    it.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('nhentai', 'COMIC', 'after-switch', 'After', '', '', 2, '{}')",
                    )
                }
            }
            val stale = DatabaseCutover(file).run()
            assertEquals(DatabaseCutover.Phase.SWITCHED, stale.phase)
            assertTrue(stale.resumed)
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                jvm.createStatement().use { statement ->
                    statement.executeQuery("SELECT target_id FROM favorites ORDER BY target_id").use { rows ->
                        val ids = buildList { while (rows.next()) add(rows.getString(1)) }
                        assertEquals(listOf("after-switch", "seed"), ids)
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rollback_drill_keeps_favorites_and_progress_written_after_cutover() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_rollback").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            assertEquals(DatabaseCutover.Phase.SWITCHED, DatabaseCutover(file).run().phase)

            // New writes after cutover go exclusively through the Rust connection.
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val runner = RustConnectionTransactionRunner(connection)
                val dao = CountingRejectingFavoriteDao()
                runBlocking {
                    FavoriteRepository(dao, runner, clock = { 7L }).add(
                        FavoriteItem(
                            siteId = SiteId.NHENTAI,
                            targetId = "after-cutover-fav",
                            kind = FavoriteKind.COMIC,
                            title = "After Cutover",
                            url = "https://example.invalid/fav",
                            coverUrl = "https://example.invalid/fav.jpg",
                            addedAt = 7L,
                        ),
                    )
                    runner {
                        assertEquals(
                            1,
                            runner.write(
                                Change.SaveWatch, "nhentai", "media-watch", "u-watch", "Watch Title", "c-watch",
                                1200L, 2400L, 9L, 0, null, 100,
                            ),
                        )
                        assertEquals(
                            1,
                            runner.write(
                                Change.SaveReading, "nhentai", "media-read", "u-read", "Read Title", "c-read",
                                "COMIC", 3L, 10L, 0L, 9L, 0, null, null, null,
                            ),
                        )
                    }
                }
                assertEquals(0, dao.writeAttempts)
                assertEquals("ok", connection.integrityCheck())
            }

            // Roll back to the old Room/JDBC stack: everything written after cutover is readable
            // and the old stack can still write to the same compatible v20 file.
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                assertEquals(
                    listOf(listOf("after-cutover-fav")),
                    jvm.rows("SELECT target_id FROM favorites WHERE site_id = 'nhentai'"),
                )
                assertEquals(
                    listOf(listOf("Watch Title", "1200")),
                    jvm.rows("SELECT title, position_ms FROM watch_progress WHERE media_id = 'media-watch'"),
                )
                assertEquals(
                    listOf(listOf("Read Title", "3")),
                    jvm.rows("SELECT title, current_page FROM reading_progress WHERE media_id = 'media-read'"),
                )
                assertEquals(
                    "1",
                    jvm.scalar(
                        "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:after*'",
                    ),
                )
                assertEquals("ok", jvm.scalar("PRAGMA integrity_check"))
                jvm.createStatement().use {
                    it.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) " +
                            "VALUES ('nhentai', 'COMIC', 'rollback-fav', 'Rollback', '', '', 10, '{}')",
                    )
                }
            }

            // Restart on the Rust connection: the old stack's rollback write is visible.
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                assertEquals(
                    listOf(listOf("rollback-fav")),
                    connection.query("SELECT target_id FROM favorites WHERE target_id = 'rollback-fav'"),
                )
                assertEquals("ok", connection.integrityCheck())
                assertTrue(
                    connection.query(
                        "SELECT (SELECT COUNT(*) FROM favorites) + (SELECT COUNT(*) FROM watch_progress) + " +
                            "(SELECT COUNT(*) FROM reading_progress)",
                    ).single().single() == 4L,
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun run_without_fts_triggers_drops_rebuilds_reinstalls_and_syncs_subsequent_writes() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_fts_bulk").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val notified = mutableListOf<List<String>>()
                val runner = RustConnectionTransactionRunner(connection, notifier = { notified += it })
                fun triggerCount(): Long = (connection.query(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
                ).single().single() as Number).toLong()
                fun ftsHits(match: String): Long = (connection.query(
                    "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH ?1",
                    listOf(match),
                ).single().single() as Number).toLong()

                runBlocking {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "pre", "Alpha Preexisting", "", "", 1L, "{}",
                        )
                    }
                    assertEquals(42L, triggerCount())
                    assertEquals(1L, ftsHits("search_text:alpha*"))

                    val triggersDuringBlock = runner.runWithoutFtsTriggers {
                        val during = triggerCount()
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "bulk-1", "Bravo Bulk", "", "", 2L, "{}",
                        )
                        // Re-entrant call joins the suspended-trigger transaction cleanly.
                        runner.runWithoutFtsTriggers {
                            runner.write(
                                Change.SaveFavorite, "r34v", "COMIC", "bulk-2", "Charlie Bulk", "", "", 3L, "{}",
                            )
                        }
                        assertEquals(0L, ftsHits("search_text:bravo*"))
                        during
                    }

                    assertEquals(0L, triggersDuringBlock)
                    assertEquals(42L, triggerCount())
                    assertEquals(1L, ftsHits("search_text:alpha*"))
                    assertEquals(1L, ftsHits("search_text:bravo*"))
                    assertEquals(1L, ftsHits("search_text:charlie*"))
                    assertTrue(notified.size == 2 && "favorites" in notified[1])

                    // Subsequent normal write updates FTS automatically, proving triggers were reinstalled.
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "post", "Delta Followup", "", "", 4L, "{}",
                        )
                    }
                    assertEquals(1L, ftsHits("search_text:delta*"))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun run_without_fts_triggers_rollback_restores_data_index_and_triggers() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_fts_rollback").toFile()
        val file = File(dir, "raven.db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val notified = mutableListOf<List<String>>()
                val runner = RustConnectionTransactionRunner(connection, notifier = { notified += it })
                fun triggerCount(): Long = (connection.query(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
                ).single().single() as Number).toLong()
                fun ftsHits(match: String): Long = (connection.query(
                    "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH ?1",
                    listOf(match),
                ).single().single() as Number).toLong()

                runBlocking {
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "kept", "Keepsake Original", "", "", 1L, "{}",
                        )
                    }
                    val beforeNotifyCount = notified.size

                    val failure = assertThrows(IllegalStateException::class.java) {
                        runBlocking {
                            runner.runWithoutFtsTriggers {
                                assertEquals(0L, triggerCount())
                                runner.write(
                                    Change.SaveFavorite, "r34v", "COMIC", "ghost", "Ghost Uncommitted", "", "", 2L, "{}",
                                )
                                connection.execute("DELETE FROM favorites WHERE target_id = 'kept'")
                                error("abort bulk restore")
                            }
                        }
                    }
                    assertEquals("abort bulk restore", failure.message)
                    assertTrue(failure.suppressedExceptions.isEmpty())
                    assertEquals("rollback must not notify", beforeNotifyCount, notified.size)
                    assertEquals(42L, triggerCount())
                    assertEquals(
                        listOf(listOf("kept")),
                        connection.query("SELECT target_id FROM favorites ORDER BY target_id"),
                    )
                    assertEquals(1L, ftsHits("search_text:keepsake*"))
                    assertEquals(0L, ftsHits("search_text:ghost*"))

                    // Restored triggers continue synchronizing subsequent normal writes.
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "after", "Echo Restored", "", "", 3L, "{}",
                        )
                    }
                    assertEquals(1L, ftsHits("search_text:echo*"))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun library_search_repository_rust_path_searches_without_room_dao() {
        assumeTrue(RustParsers.load())
        val dir = Files.createTempDirectory("raven_cutover_search_repo").toFile()
        val file = File(dir, "raven.db")
        val accessScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { jvm ->
                createSchema(jvm)
                jvm.createStatement().use { statement ->
                    checkNotNull(LibrarySearchIndex.nativeStatements(LibrarySearchIndex.Batch.INSTALL))
                        .forEach(statement::execute)
                }
            }
            NativeSqliteConnection.openForCutover(file.absolutePath).use { connection ->
                val runner = RustConnectionTransactionRunner(connection)
                val settings = SettingsDataStore(InMemoryPreferencesDataStore())
                runBlocking {
                    settings.sites.setSiteHidden(SiteId.NHENTAI, true)
                    val access = PrivateLibraryAccess(
                        settings = settings,
                        scope = accessScope,
                        transactionRunner = runner,
                    )
                    val repository = LibrarySearchRepository(
                        libraryFtsDao = null,
                        privateLibrary = access,
                        transactionRunner = runner,
                    )
                    runner {
                        runner.write(
                            Change.SaveFavorite, "r34v", "COMIC", "pub-1", "Starlight Public", "", "", 1L, "{}",
                        )
                        runner.write(
                            Change.SaveFavorite, "nhentai", "COMIC", "priv-1", "Starlight Private", "", "", 2L, "{}",
                        )
                    }
                    assertEquals(listOf("pub-1"), repository.search("Starlight").map { it.targetId })
                    access.unlock()
                    assertEquals(
                        setOf("pub-1", "priv-1"),
                        repository.search("Starlight").map { it.targetId }.toSet(),
                    )
                }
            }
        } finally {
            accessScope.cancel()
            dir.deleteRecursively()
        }
    }

    /** Counts any JVM/Room write attempt and fails loudly: after cutover there must be none. */
    private class CountingRejectingFavoriteDao : FavoriteDao {
        var writeAttempts = 0

        override fun observeAll(): Flow<List<FavoriteEntity>> = flowOf(emptyList())

        override fun observeBySite(siteId: String): Flow<List<FavoriteEntity>> = flowOf(emptyList())

        override fun observeByKind(kind: FavoriteKind): Flow<List<FavoriteEntity>> = flowOf(emptyList())

        override fun observeBySiteAndKind(siteId: String, kind: FavoriteKind): Flow<List<FavoriteEntity>> =
            flowOf(emptyList())

        override fun observeMediaFavorites(): Flow<List<FavoriteEntity>> = flowOf(emptyList())

        override fun observeExists(siteId: String, kind: FavoriteKind, targetId: String): Flow<Boolean> =
            flowOf(false)

        override suspend fun exists(siteId: String, kind: FavoriteKind, targetId: String): Boolean = false

        override suspend fun getAll(): List<FavoriteEntity> = emptyList()

        override suspend fun upsert(entity: FavoriteEntity) = reject("upsert")

        override suspend fun upsertAll(entities: List<FavoriteEntity>) = reject("upsertAll")

        override suspend fun delete(siteId: String, kind: FavoriteKind, targetId: String) = reject("delete")

        override suspend fun deleteBySite(siteId: String) = reject("deleteBySite")

        override suspend fun deleteAll() = reject("deleteAll")

        private fun reject(operation: String): Nothing {
            writeAttempts++
            error("JVM/Room write entry point ran after cutover: $operation")
        }
    }

    private fun createSchema(db: Connection, version: Int = RavenDatabase.SCHEMA_VERSION) {
        val stream = checkNotNull(
            javaClass.getResourceAsStream("/com.raven.app.core.database.RavenDatabase/$version.json"),
        )
        val schema = Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject
        val database = schema.getValue("database").jsonObject
        assertEquals(version, database.getValue("version").jsonPrimitive.content.toInt())
        if (version == RavenDatabase.SCHEMA_VERSION) {
            assertEquals(RavenDatabase.ROOM_IDENTITY_HASH, database.getValue("identityHash").jsonPrimitive.content)
        }
        db.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            database.getValue("entities").jsonArray.forEach { item ->
                val entity = item.jsonObject
                val table = entity.getValue("tableName").jsonPrimitive.content
                statement.execute(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                val indices = entity["indices"]?.jsonArray ?: return@forEach
                indices.forEach { index ->
                    val createSql = index.jsonObject.getValue("createSql").jsonPrimitive.content
                    statement.execute(createSql.replace("\${TABLE_NAME}", table))
                }
            }
            // Room also runs setupQueries (room_master_table + identity hash); real Room files keep it.
            database.getValue("setupQueries").jsonArray.forEach { query ->
                statement.execute(query.jsonPrimitive.content)
            }
            statement.execute("PRAGMA user_version = $version")
        }
    }

    private fun Connection.scalar(sql: String): String? = rows(sql).single().single()

    private fun Connection.rows(sql: String): List<List<String?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            val columns = 1..rows.metaData.columnCount
            buildList { while (rows.next()) add(columns.map(rows::getString)) }
        }
    }
}
