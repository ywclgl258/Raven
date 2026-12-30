package com.raven.app.shared.bridge

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustCoreStartupVerifier
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Runs in its own test APK without starting either installed Raven app. */
@RunWith(AndroidJUnit4::class)
class StandaloneBridgeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun asset(name: String) = context.assets.open("v2-plugins/$name")

    @Test
    fun rollbackInspectionPreservesBothLibraries() {
        val root = context.cacheDir.resolve("rollback-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val schema = context.assets.open(ROOM_V20_SCHEMA).bufferedReader().use { it.readText() }
            val sample = verifyRollbackInspection(root, schema) { file, sql ->
                SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                    db.beginTransaction()
                    try {
                        sql.forEach { db.execSQL(it) }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            }
            instrumentation.sendStatus(2, Bundle().apply {
                putString("rollbackSample", "rows=10000 $sample")
            })
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun bundledPluginsMatchLiveSiteIdsKindsAndDigests() = runBlocking {
        // Cold start uses the platform JNI entry points before JNA resolves the same library.
        RustCoreStartupVerifier.requireReady(requirePlugins = true, requireSqlite = true)
        val catalog = BundledWasm.readCatalog(asset("manifest.sha256"))
        val names = context.assets.list("v2-plugins").orEmpty().filter { it.endsWith(".wasm") }
        check(names.sorted() == catalog.values.map { it.filename }.sorted())
        RavenCoreBridge.open(":memory:").use { bridge ->
            verifyBundledPlugins(bridge, catalog, ::asset) { row ->
                instrumentation.sendStatus(2, Bundle().apply { putString("ravenPlugin", row) })
            }
            RustCoreStartupVerifier.requireReady(requirePlugins = true, requireSqlite = true)
        }
    }

    @Test
    fun rustHostChecksVerifiedLoginModes() = runBlocking {
        val catalog = BundledWasm.readCatalog(asset("manifest.sha256"))
        val root = context.cacheDir.resolve("host-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val path = root.resolve("raven-v2.db").absolutePath
            RavenCoreBridge.open(path).use { bridge ->
                val choices = listOf(
                    PluginSummaryModel("hanime1", "视频", "VIDEO", "1"),
                    PluginSummaryModel("asmr100", "音频", "AUDIO", "1"),
                    PluginSummaryModel("jmcomic", "漫画", "COMIC", "1"),
                )
                bridge.beginCrossSearch("raven", choices, "VIDEO").use { search ->
                    check(search.plan(false).pending == listOf("hanime1"))
                }
                check(bridge.activeVideoVisible("hanime1", "123"))
                check(!bridge.activeVideoVisible("asmr100", "123"))
                bridge.setPlatformPrivacy(false, listOf("jmcomic"), listOf("hanime1"))
                check(!bridge.activeVideoVisible("hanime1", "123") && bridge.isIncognito("jmcomic"))
                bridge.setSiteHidden("hanime1", false)
                check("hanime1" in bridge.privacySettings().hiddenSiteIds)
                bridge.setSiteHidden("asmr100", true)
                bridge.setPlatformPrivacy(true, emptyList(), emptyList())
                check(bridge.isIncognito("hanime1") && bridge.directoryScopes("asmr100").isEmpty())
                check(runCatching { bridge.toggleGlobalIncognito() }.isFailure)
                bridge.setPlatformPrivacy(false, emptyList(), emptyList())
                check(!bridge.isIncognito("jmcomic") && bridge.activeVideoVisible("hanime1", "123"))
                check(bridge.privacySettings().hiddenSiteIds == setOf("asmr100"))
                bridge.setSiteHidden("asmr100", false)
                bridge.setAccountPort { _, _, _ -> error("Login policy lookup must not access the vault") }
                check(bridge.siteAuth("coserslove") == SiteAuthMode.UNAVAILABLE)
                check(bridge.siteAuth("unknown") == SiteAuthMode.UNAVAILABLE)
                val web = catalog.getValue("hanime1")
                bridge.setSiteHidden(web.id, true)
                check(bridge.siteAuth(web.id) == SiteAuthMode.UNAVAILABLE)
                check(bridge.listPlugins().isEmpty())
                bridge.setSiteHidden(web.id, false)
                check(bridge.siteAuth(web.id) == SiteAuthMode.LOAD_PLUGIN)
                val audio = catalog.getValue("asmr100")
                val audioScopes = listOf("tags", "vas", "circles")
                check(bridge.directoryScopes(audio.id).map { it.key } == audioScopes)
                check(bridge.directoryScopes("unknown").isEmpty())
                val anonymous = catalog.getValue("jmcomic")
                check(runCatching { web.load(bridge, asset(audio.filename)) { asset(anonymous.filename) } }.isFailure)
                check(bridge.listPlugins().isEmpty())
                web.load(bridge, asset(audio.filename)) { asset(web.filename) }
                check(bridge.siteAuth(web.id) == SiteAuthMode.WEB_VIEW)
                audio.load(bridge, asset(audio.filename))
                check(bridge.directoryScopes(audio.id).map { it.key } == audioScopes)
                bridge.setSiteHidden(audio.id, true)
                check(bridge.directoryScopes(audio.id).isEmpty())
                bridge.setSiteHidden(audio.id, false)
                val request = checkNotNull(bridge.browserLogin(web.id))
                check(request.siteId == web.id && request.targetUrl == "https://hanime1.me/")
                check(request.allowedHosts.none { it.endsWith("e-hentai.org") })
                check(bridge.browserLogin(audio.id) == null)
                check(bridge.siteAuth(audio.id) == SiteAuthMode.JWT)
                anonymous.load(bridge, asset(anonymous.filename))
                check(bridge.siteAuth(anonymous.id) == SiteAuthMode.NO_LOGIN)
                bridge.setSiteHidden(web.id, true)
                check(bridge.siteAuth(web.id) == SiteAuthMode.UNAVAILABLE)
                check(!bridge.activeVideoVisible(web.id, "123"))
                check(bridge.browserLogin(web.id) == null && bridge.browserLogin(anonymous.id) == null)
                check(bridge.listPlugins().map { it.id }.toSet() == setOf(web.id, audio.id, anonymous.id))
            }
            val source = "c6b2a3a735903cbb574791d5e929a8c0eacfc5c6d3700cb84e94955323e0ef5b"
            seedUnreadSearch(path, source)
            RavenCoreBridge.open(path).use { bridge ->
                bridge.setSiteHidden("hanime1", false)
                check(!bridge.backgroundSearchEnabled())
                check(bridge.backgroundInbox().follows.isEmpty())
                bridge.setBackgroundSearch(true)
                check(bridge.backgroundInbox() == BackgroundInboxModel(listOf(BackgroundSourceModel(source, "hanime1")), 1))
                check(bridge.toggleGlobalIncognito())
                check(bridge.backgroundInbox().follows.isEmpty())
                check(!bridge.toggleGlobalIncognito())
                bridge.setSiteHidden("hanime1", true)
                check(bridge.backgroundInbox().unread == 0)
                bridge.setBackgroundSearch(false)
                val book = root.resolve("local.cbz")
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                ZipOutputStream(book.outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("001.png"))
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                }
                bitmap.recycle()
                val record = bridge.importLocalBook(book.absolutePath)
                bridge.openOfflineWork(record.siteId, record.targetId, null).use { opened ->
                    check(opened.route == WorkRoute.LOCAL_READER && opened.book?.pageCount == 1)
                }
                check(runCatching { bridge.openOfflineWork(record.siteId, record.targetId, "AUDIO").close() }.isFailure)
                check(runCatching { bridge.openOfflineWork("copynovel", "missing", "NOVEL").close() }.isFailure)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun seedUnreadSearch(path: String, source: String) {
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL(
                """INSERT INTO saved_searches
                   (id,name,query,scope,site_ids,sort,language,filters,created_at,baseline_site_ids)
                   VALUES (?,'raven','raven','RAVEN_SITE_V2','["hanime1"]','latest','zh','{}',1,'["hanime1"]')""",
                arrayOf(source),
            )
            db.execSQL(
                """INSERT INTO update_inbox VALUES ('new','SAVED_SEARCH',?,'raven','hanime1','12345',?,2,0)""",
                arrayOf(source, """{"id":"12345","title":"样片","kind":"VIDEO","url":"https://hanime1.me/watch?v=12345"}"""),
            )
        }
    }

    @Test
    fun rustDiscoveryHonorsVisibilityAndScopedRetries() = runBlocking {
        val root = context.cacheDir.resolve("discovery-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val path = root.resolve("raven-v2.db").absolutePath
            val source = "c6b2a3a735903cbb574791d5e929a8c0eacfc5c6d3700cb84e94955323e0ef5b"
            RavenCoreBridge.open(path).use { bridge ->
                val sites = listOf(
                    PluginSummaryModel("hanime1", "视频", "VIDEO", "1"),
                    PluginSummaryModel("asmr100", "音频", "AUDIO", "1"),
                    PluginSummaryModel("jmcomic", "漫画", "COMIC", "1"),
                    PluginSummaryModel("copynovel", "小说", "NOVEL", "1"),
                    PluginSummaryModel("coserslove", "冻结", "PHOTO", "1"),
                )
                check(bridge.activeAudioVisible("asmr100", "123"))
                check(!bridge.activeAudioVisible("hanime1", "123"))
                bridge.setSiteHidden("asmr100", true)
                check(!bridge.activeAudioVisible("asmr100", "123"))
                check(runCatching { bridge.beginCrossSearch(" ", sites).close() }.isFailure)
                bridge.beginCrossSearch("raven", sites).use { session ->
                    val first = session.plan(false)
                    check(first.pending.size == 2 && first.failed.isEmpty())
                    val partial = session.next(emptyList())
                    check(partial.pending.size == 1 && partial.failed == first.pending)
                    val last = session.next(emptyList())
                    check(last.pending.isEmpty() && last.failed.toSet() == setOf("hanime1", "jmcomic", "copynovel"))
                    check(session.plan(true).pending == first.pending)
                    check(runCatching { session.follow("hanime1") }.isFailure)
                }
                check(bridge.searchInbox().follows.isEmpty())
            }
            seedUnreadSearch(path, source)
            RavenCoreBridge.open(path).use { bridge ->
                val before = bridge.searchInbox()
                check(before.follows.single() == FollowedSearchModel(source, "hanime1", "raven"))
                val item = before.entries.single()
                check(item.canOpen && !item.read && item.title == "样片")
                check(bridge.toggleGlobalIncognito())
                bridge.openInboxItem(item.id).use { check(it.mediaId == "12345") }
                check(!bridge.searchInbox().entries.single().read)
                check(!bridge.toggleGlobalIncognito())
                bridge.setSiteHidden("hanime1", true)
                check(bridge.searchInbox() == InboxSnapshotModel(emptyList(), emptyList()))
                check(runCatching { bridge.openInboxItem(item.id).close() }.isFailure)
                bridge.setSiteHidden("hanime1", false)
                bridge.openInboxItem(item.id).use { check(it.route == WorkRoute.LIVE_PLAYER) }
                check(bridge.searchInbox().entries.single().read)
                bridge.forgetSearch(source)
                check(bridge.searchInbox() == InboxSnapshotModel(emptyList(), emptyList()))
                check(bridge.listPlugins().isEmpty())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rustLaunchResolvesOnlyConfirmedVisibleLinks() = runBlocking {
        val root = context.cacheDir.resolve("launch-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val path = root.resolve("raven-v2.db").absolutePath
            val text = "分享作品：https://hanime1.me/watch?v=12345。"
            val entry = BundledWasm.readCatalog(asset("manifest.sha256")).getValue("hanime1")
            RavenCoreBridge.open(path).use { bridge ->
                check(bridge.previewSharedText(text) == SharedLinkPreview(listOf(entry.id), "hanime1.me"))
                val novel = "https://www.mangacopy.com/book/raven"
                check(bridge.previewSharedText(novel).siteIds.toSet() == setOf("copynovel", "mangacopy"))
                check(bridge.listPlugins().isEmpty())
                check(runCatching { bridge.previewSharedText("$text $text") }.isFailure)
                check(runCatching { bridge.previewSharedText("https://user@hanime1.me/watch?v=1") }.isFailure)
                check(runCatching { bridge.previewSharedText("https://hanime1.me.invalid/watch?v=1") }.isFailure)
                check(runCatching { bridge.openLatestWork(readingOnly = true).close() }.isFailure)
                entry.load(bridge, asset(entry.filename))
                bridge.setSiteHidden(entry.id, true)
                check(runCatching { bridge.openSharedText(text).close() }.isFailure)
                bridge.setSiteHidden(entry.id, false)
                bridge.openSharedText(text).use {
                    check(it.route == WorkRoute.LIVE_PLAYER && it.siteId == entry.id && it.mediaId == "12345")
                }
                check(bridge.toggleGlobalIncognito())
            }
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL(
                    "INSERT INTO watch_progress VALUES " +
                        "('hanime1','12345','https://hanime1.me/watch?v=12345','示例','',9,42,6,0,NULL)",
                )
                db.execSQL(
                    "INSERT INTO reading_progress VALUES " +
                        "('copynovel','raven:1','','章节','','NOVEL',1,9,0,4,0," +
                        "'raven','示例','https://www.mangacopy.com/book/raven')",
                )
            }
            RavenCoreBridge.open(path).use { bridge ->
                check(bridge.privacySettings().globalIncognito)
                check(!bridge.toggleGlobalIncognito())
                bridge.openLatestWork(false).use { check(it.mediaId == "12345") }
                bridge.openLatestWork(true).use { check(it.mediaId == "raven" && it.route == WorkRoute.LIVE_READER) }
                bridge.setSiteHidden(entry.id, true)
                bridge.openLatestWork(false).use { check(it.mediaId == "raven") }
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun cardChecksSiteAndCurrentPrivacyBeforeLoadingAnyGuest() {
        RavenCoreBridge.open(":memory:").use { bridge ->
            val site = "hanime1"
            val page = "https://hanime1.me/watch?v=12345"
            fun open(url: String) = bridge.openBrowseCard(site, "12345", "样片", "VIDEO", url)
            open(page).use { check(it.route == WorkRoute.LIVE_PLAYER && it.url == page) }
            check(runCatching { open("https://invalid.example/watch?v=12345") }.isFailure)
            bridge.setSiteHidden(site, true)
            check(runCatching { open(page) }.isFailure)
            bridge.setSiteHidden(site, false)
            open(page).close()
            check(bridge.listPlugins().isEmpty())
        }
    }

    @Test
    fun offlineAudioPageRoundTrip() = runBlocking {
        val entry = BundledWasm.readCatalog(asset("manifest.sha256")).getValue("asmr100")
        RavenCoreBridge.open(":memory:").use { bridge ->
            entry.load(bridge, asset(entry.filename))
            repeat(5) { verifyEmptyAudioPage(bridge) }
            val nanos = List(50) {
                val start = SystemClock.elapsedRealtimeNanos()
                verifyEmptyAudioPage(bridge)
                SystemClock.elapsedRealtimeNanos() - start
            }
            if (Build.VERSION.SDK_INT >= 26) {
                instrumentation.addResults(Bundle().apply {
                    putString("ravenArch", bridge.healthCheck().targetArch)
                    putString("ravenBrowseNanos", nanos.joinToString(","))
                })
            }
        }
    }

    @Test
    fun visibleCollectionSnapshotAfterReopen() {
        val root = File(context.cacheDir, "snapshot-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val db = root.resolve("snapshot.db").absolutePath
            RavenCoreBridge.open(db).use { bridge ->
                val shelves = List(4) { bridge.createLibraryShelf("书架 $it") }
                repeat(128) { index ->
                    val key = ShelfItemKey("ehentai", "COMIC", index.toString())
                    bridge.upsertFavorite(
                        FavoriteRecordModel(key.siteId, key.kind, key.targetId, "图册 $index", "", addedAt = index.toLong()),
                    )
                    bridge.setShelfFavorite(shelves[index % shelves.size].id, key, true)
                }
                bridge.setShelfHidden(shelves.first().id, true)
                repeat(4) { index ->
                    bridge.saveSmartShelf(SmartShelfModel("", "匹配 $index", titleKeyword = index.toString()))
                    bridge.saveSubscriptionTotal(LibrarySubscriptionModel("$index", "ehentai", "作者 $index", index, 1L))
                }
            }
            RavenCoreBridge.open(db).use { bridge ->
                fun verify(snapshot: LibrarySnapshotModel) {
                    check(snapshot.favorites.size == 96 && snapshot.stats.favoriteCount == 96)
                    check(snapshot.stats.shelfCount == 4 && snapshot.stats.unreadSubscriptionCount == 6)
                    check(snapshot.shelves.single { it.hidden }.itemKeys.isEmpty())
                    check(snapshot.shelves.sumOf { it.itemCount } == 96 && snapshot.smartShelves.size == 4)
                    val visible = snapshot.favorites.map { it.targetId }.toSet()
                    check(visible.none { it.toInt() % 4 == 0 })
                    snapshot.smartShelves.forEach { rule ->
                        check(rule.matches.map { it.targetId }.toSet() == visible.filter { rule.titleKeyword in it }.toSet())
                    }
                }
                repeat(5) { verify(bridge.librarySnapshot()) }
                val samples = List(50) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val snapshot = bridge.librarySnapshot()
                    val elapsed = SystemClock.elapsedRealtimeNanos() - start
                    verify(snapshot)
                    elapsed
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    instrumentation.addResults(Bundle().apply {
                        putString("ravenCollectionNanos", samples.joinToString(","))
                    })
                }
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun readerProgressSurvivesReopen() = runBlocking {
        val root = File(context.cacheDir, "reader-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            verifyReaderProgress(root)
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun legacyCatalogOpensWithoutFavoritesAndRejectsStaleResults() {
        val root = File(context.cacheDir, "smart-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val path = root.resolve("legacy.db").absolutePath
            val shelf = RavenCoreBridge.open(path).use { bridge ->
                val group = bridge.createLibraryShelf("旧书架")
                bridge.saveLibraryDownload(
                    LibraryDownloadModel(
                        "pending", "asmr100", "album", "未完成专辑", "AUDIO", "PAUSED",
                        0.25f, false, "PRIVATE", 1024, null,
                    ),
                )
                group.id
            }
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.beginTransaction()
                try {
                    db.execSQL("INSERT INTO smart_shelves VALUES('all','近一个月','RECENT',NULL,NULL,0,1,'')")
                    db.execSQL("INSERT INTO smart_shelves VALUES('books','继续阅读','UNFINISHED',NULL,NULL,0,2,'')")
                    db.execSQL(
                        "INSERT INTO reading_progress VALUES('ehentai','book','','仅阅读进度','','COMIC',1,3,0,9,0,NULL,NULL,NULL)",
                    )
                    db.execSQL(
                        "INSERT INTO reading_progress VALUES('mangacopy','m:2','','系列 · 第二章','','SERIAL_COMIC',3,3,0,10,1,NULL,NULL,NULL)",
                    )
                    db.execSQL(
                        "INSERT INTO reading_progress VALUES('mangacopy','m:1','','系列 · 第一章','','SERIAL_COMIC',1,3,0,8,0,'m','连载漫画','https://www.mangacopy.com/comic/m')",
                    )
                    val addedAt = System.currentTimeMillis() - 60_000
                    repeat(502) { index ->
                        db.execSQL(
                            "INSERT INTO shelf_items VALUES(?,'cospie',?,'','PHOTO',?,'',?,?,0,NULL,NULL,NULL)",
                            arrayOf<Any>(shelf, index.toString(), "图集 $index", index, addedAt),
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            val serial = ShelfItemKey("mangacopy", "SERIAL_COMIC", "m")
            val frozen = ShelfItemKey("cospie", "PHOTO", "0")
            RavenCoreBridge.open(path).use { bridge ->
                val snapshot = bridge.librarySnapshot()
                check(snapshot.favorites.isEmpty() && snapshot.stats.favoriteCount == 0)
                val recent = snapshot.smartShelves.single { it.id == "all" }
                check(recent.totalMatches == 503 && recent.orderedMatches.size == 500)
                check(recent.orderedMatches[1] == frozen && recent.orderedMatches.last().targetId == "498")
                val pending = recent.orderedMatches.first()
                check(pending.targetId == "album" && recent.downloadIds.isEmpty())
                bridge.openSmartRecord(recent.id, pending).use { check(it.route == WorkRoute.SAVED_INFO && it.url.isEmpty()) }
                bridge.openSmartRecord(recent.id, frozen).use { check(it.route == WorkRoute.SAVED_INFO && it.url.isEmpty()) }
                val books = snapshot.smartShelves.single { it.id == "books" }
                check(books.totalMatches == 2 && books.orderedMatches.first() == serial)
                check(books.recordTitles[serial] == "连载漫画")
                bridge.openSmartRecord(books.id, serial).use {
                    check(it.route == WorkRoute.LIVE_READER && it.url == "https://www.mangacopy.com/comic/m")
                }
                check(bridge.listPlugins().isEmpty())
                bridge.setShelfHidden(shelf, true)
                bridge.setSiteHidden(serial.siteId, true)
            }
            RavenCoreBridge.open(path).use { bridge ->
                val rules = bridge.librarySnapshot().smartShelves.associateBy { it.id }
                check(rules.getValue("all").totalMatches == 1 && rules.getValue("books").totalMatches == 1)
                check(frozen !in rules.getValue("all").recordTitles && serial !in rules.getValue("books").recordTitles)
                rejected("记录已移除") { bridge.openSmartRecord("all", frozen) }
                rejected("记录已移除") { bridge.openSmartRecord("books", serial) }
                bridge.setSiteHidden(serial.siteId, false)
                bridge.deleteSmartShelf("books")
                rejected("记录已移除") { bridge.openSmartRecord("books", serial) }
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun collectionsRemainConsistentAfterReopen() {
        val root = File(context.cacheDir, "collections-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            val db = root.resolve("collections.db")
            verifyLibraryCollections { RavenCoreBridge.open(db.absolutePath) }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun storedWorksOpenWithoutLivePlugins() {
        val root = File(context.cacheDir, "offline-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            verifyLibraryOpening(
                root,
                withoutReadPermission = { file, verifyDenied ->
                    val mode = Os.stat(file.path).st_mode and 0x1ff
                    Os.chmod(file.path, 0)
                    try {
                        check(!file.canRead())
                        verifyDenied()
                    } finally {
                        Os.chmod(file.path, mode)
                    }
                    check(file.canRead())
                },
                checkFrame = { uri ->
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, Uri.parse(uri))
                        val frame = checkNotNull(retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
                        check(frame.width == 32 && frame.height == 32)
                        frame.recycle()
                    } finally {
                        retriever.release()
                    }
                },
                checkPage = { bytes ->
                    val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    check(bitmap.width == 1 && bitmap.height == 1)
                    bitmap.recycle()
                },
            )
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun libraryReopensWithPrivacyAndFavorites() = runBlocking {
        val root = File(context.cacheDir, "bridge-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val file = File(root, "test.db")
            verifyLibraryRoundTrip { RavenCoreBridge.open(file.absolutePath) }
        } finally {
            check(root.deleteRecursively())
        }
    }
}
