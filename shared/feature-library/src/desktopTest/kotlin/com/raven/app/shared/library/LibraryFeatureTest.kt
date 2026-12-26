package com.raven.app.shared.library

import com.raven.app.shared.bridge.DbInvalidationEventModel
import com.raven.app.shared.bridge.FavoriteRecordModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.library.data.BridgeLibraryGateway
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.DownloadMediaKind
import com.raven.app.shared.library.model.DownloadStatus
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.model.SubscriptionSummary
import com.raven.app.shared.library.model.WATCH_LATER_SHELF_ID
import com.raven.app.shared.library.state.LibraryStateHolder
import java.nio.file.Files
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFeatureTest {
    @Test
    fun fts4_search_and_db_invalidation_refresh() = runBlocking {
        val dbFile = Files.createTempFile("raven_lib_fts_", ".db")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeLibraryGateway(bridge, ioDispatcher = Dispatchers.IO)
                val holder = LibraryStateHolder(gateway, scope)

                holder.addFavorite(
                    title = "渡鸦星空幻想曲",
                    siteId = "ehentai",
                    kind = "COMIC",
                    targetId = "g-101",
                    url = "https://example.test/g/101",
                )
                withTimeout(5_000) {
                    holder.state.first { it.favorites.any { fav -> fav.targetId == "g-101" } }
                }

                holder.submitSearch("星空")
                val searched = withTimeout(5_000) {
                    holder.state.first { it.searchHits.isNotEmpty() }
                }
                assertEquals("g-101", searched.searchHits.first().targetId)

                // Verify external DB write triggers dbInvalidations reactive refresh.
                val beforeCount = holder.state.value.invalidationCount
                val invalidationSeen = CompletableDeferred<DbInvalidationEventModel>()
                val watcher = launch {
                    invalidationSeen.complete(
                        bridge.dbInvalidations.first { it.tables.contains("favorites") },
                    )
                }
                withTimeout(5_000) {
                    while (invalidationSeen.isActive) {
                        bridge.upsertFavorite(
                            FavoriteRecordModel(
                                siteId = "hanime1",
                                kind = "VIDEO",
                                targetId = "v-202",
                                title = "星海夜航",
                                url = "https://example.test/v/202",
                                addedAt = 1_700_000_050L,
                            ),
                        )
                        delay(25)
                    }
                }
                invalidationSeen.await()
                watcher.cancel()
                val refreshed = withTimeout(5_000) {
                    holder.state.first { it.invalidationCount > beforeCount }
                }
                assertTrue(refreshed.invalidationCount > beforeCount)
            }
        } finally {
            scope.cancel()
            cleanupDb(dbFile)
        }
    }

    @Test
    fun watch_later_protection_and_custom_shelf_lifecycle() = runBlocking {
        val dbFile = Files.createTempFile("raven_lib_shelf_", ".db")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeLibraryGateway(bridge, ioDispatcher = Dispatchers.IO)
                val holder = LibraryStateHolder(gateway, scope)

                val initial = withTimeout(5_000) {
                    holder.state.first { it.shelves.any { shelf -> shelf.id == WATCH_LATER_SHELF_ID } }
                }
                val watchLater = initial.shelves.first { it.id == WATCH_LATER_SHELF_ID }
                assertTrue(watchLater.isProtected)

                holder.deleteShelf(WATCH_LATER_SHELF_ID)
                assertFalse(gateway.deleteShelf(WATCH_LATER_SHELF_ID))
                assertNotNull(holder.state.value.errorMessage)
                assertTrue(holder.state.value.shelves.any { it.id == WATCH_LATER_SHELF_ID })

                holder.createShelf("精选漫画")
                val withCustom = withTimeout(5_000) {
                    holder.state.first { it.shelves.size == 2 }
                }
                val custom = withCustom.shelves.first { !it.isProtected }
                holder.deleteShelf(custom.id)
                val afterDelete = withTimeout(5_000) {
                    holder.state.first { it.shelves.size == 1 }
                }
                assertEquals(WATCH_LATER_SHELF_ID, afterDelete.shelves.single().id)
            }
        } finally {
            scope.cancel()
            cleanupDb(dbFile)
        }
    }

    @Test
    fun smart_shelf_matching_rules() {
        val favComic = LibraryFavoriteItem("ehentai", "COMIC", "1", "渡鸦星空幻想曲", "https://example.test/1", addedAt = 1L)
        val favVideo = LibraryFavoriteItem("hanime1", "VIDEO", "2", "星海航行", "https://example.test/2", addedAt = 2L)

        val comicRule = SmartShelfRule("r1", "EH 星空", siteId = "ehentai", kind = "comic", titleKeyword = "星空")
        assertTrue(comicRule.matches(favComic))
        assertFalse(comicRule.matches(favVideo))

        val starRule = SmartShelfRule("r2", "星系列", titleKeyword = "星")
        assertTrue(starRule.matches(favComic))
        assertTrue(starRule.matches(favVideo))
    }

    @Test
    fun downloads_lifecycle_pinned_keep_cleanup_subscriptions_and_stats() = runBlocking {
        val dbFile = Files.createTempFile("raven_lib_dl_", ".db")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeLibraryGateway(bridge, ioDispatcher = Dispatchers.IO)
                val holder = LibraryStateHolder(gateway, scope)

                holder.addFavorite("作品 A", "ehentai", "COMIC", "a1", "https://example.test/a1")
                holder.addFavorite("作品 B", "hanime1", "VIDEO", "b1", "https://example.test/b1")
                holder.addDownload(
                    DownloadItemState("d-run", "连载视频", "hanime1", DownloadMediaKind.VIDEO, DownloadStatus.RUNNING, 0.4f, sizeBytes = 1000L),
                )
                holder.addDownload(
                    DownloadItemState("d-fail", "失败漫画", "ehentai", DownloadMediaKind.COMIC, DownloadStatus.FAILED, 0.2f, sizeBytes = 500L),
                )
                holder.addDownload(
                    DownloadItemState("d-done-free", "已完成可清理", "ehentai", DownloadMediaKind.COMIC, DownloadStatus.COMPLETED, 1f, pinnedKeep = false, sizeBytes = 2000L),
                )
                holder.addDownload(
                    DownloadItemState("d-done-pin", "已完成已锁定", "hanime1", DownloadMediaKind.AUDIO, DownloadStatus.COMPLETED, 1f, pinnedKeep = true, sizeBytes = 4000L),
                )
                holder.addSubscription(SubscriptionSummary("s1", "ehentai", "作者甲", unreadCount = 3, lastUpdatedMs = 10L))
                holder.addSubscription(SubscriptionSummary("s2", "hanime1", "作者乙", unreadCount = 2, lastUpdatedMs = 20L))

                val loaded = withTimeout(5_000) {
                    holder.state.first { it.downloads.size == 4 && it.subscriptions.size == 2 && it.favorites.size == 2 }
                }
                assertEquals(2, loaded.stats.favoriteCount)
                assertEquals(2, loaded.stats.downloadCompletedCount)
                assertEquals(1, loaded.stats.downloadPinnedCount)
                assertEquals(7500L, loaded.stats.downloadTotalBytes)
                assertEquals(5, loaded.stats.unreadSubscriptionCount)
                assertEquals(1, loaded.stats.favoritesByKind["COMIC"])
                assertEquals(1, loaded.stats.favoritesBySite["hanime1"])

                holder.pauseDownload("d-run")
                withTimeout(5_000) {
                    holder.state.first { it.downloads.first { d -> d.id == "d-run" }.status == DownloadStatus.PAUSED }
                }
                holder.resumeDownload("d-run")
                withTimeout(5_000) {
                    holder.state.first { it.downloads.first { d -> d.id == "d-run" }.status == DownloadStatus.RUNNING }
                }
                holder.retryDownload("d-fail")
                withTimeout(5_000) {
                    holder.state.first { it.downloads.first { d -> d.id == "d-fail" }.status == DownloadStatus.QUEUED }
                }

                // Cleanup MUST remove only non-pinned COMPLETED items.
                holder.cleanupCompletedDownloads()
                val afterCleanup = withTimeout(5_000) {
                    holder.state.first { it.downloads.none { d -> d.id == "d-done-free" } }
                }
                assertTrue(afterCleanup.downloads.any { it.id == "d-done-pin" })
                assertTrue(afterCleanup.downloads.any { it.id == "d-run" })

                holder.markSubscriptionRead("s1")
                val afterRead = withTimeout(5_000) {
                    holder.state.first { it.stats.unreadSubscriptionCount == 2 }
                }
                assertEquals(0, afterRead.subscriptions.first { it.id == "s1" }.unreadCount)
            }
        } finally {
            scope.cancel()
            cleanupDb(dbFile)
        }
    }

    private fun cleanupDb(dbFile: java.nio.file.Path) {
        dbFile.deleteIfExists()
        dbFile.resolveSibling("${dbFile.fileName}-wal").deleteIfExists()
        dbFile.resolveSibling("${dbFile.fileName}-shm").deleteIfExists()
    }
}
