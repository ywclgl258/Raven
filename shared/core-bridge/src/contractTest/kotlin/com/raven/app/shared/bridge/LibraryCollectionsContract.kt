package com.raven.app.shared.bridge

/** Same durable writes, visibility checks and readback on Windows, Android app and isolated tablet. */
internal fun verifyLibraryCollections(open: () -> RavenCoreBridge) {
    val photo = FavoriteRecordModel("coserslove", "PHOTO", "7|:9", "星野相册", "", addedAt = 10)
    val key = ShelfItemKey(photo.siteId, photo.kind, photo.targetId)
    val movie = photo.copy(kind = "VIDEO", title = "同号影片")
    val first = LibrarySubscriptionModel("same", "ehentai", "甲", 3, 10)
    val second = first.copy(siteId = "hanime1", title = "乙", unreadCount = 4)
    val rule = SmartShelfModel("rule", "动态星选", siteId = photo.siteId, kind = "photo", titleKeyword = "星野")
    val download = LibraryDownloadModel(
        "owned", photo.siteId, photo.targetId, photo.title, photo.kind,
        "COMPLETED", 1f, false, "PRIVATE", 123, null,
    )
    val shelfId = open().use { bridge ->
        check(!bridge.deleteLibraryShelf("watch-later"))
        bridge.upsertFavorite(photo)
        bridge.upsertFavorite(movie)
        val shelf = bridge.createLibraryShelf("私人图册")
        bridge.setShelfFavorite(shelf.id, key, true)
        bridge.setShelfFavorite(shelf.id, key, true)
        bridge.saveSmartShelf(rule)
        bridge.saveLibraryDownload(download)
        bridge.saveSubscriptionTotal(first)
        bridge.saveSubscriptionTotal(second)
        val visible = bridge.librarySnapshot()
        check(visible.shelves.single { it.id == shelf.id }.itemKeys == setOf(key))
        check(visible.smartShelves.single() == rule.copy(orderedMatches = listOf(key), totalMatches = 1))
        check(visible.stats.shelfCount == 2 && visible.stats.unreadSubscriptionCount == 7)
        check(visible.stats.favoritesByKind == mapOf("PHOTO" to 1, "VIDEO" to 1))
        check(bridge.searchLibrary("星野", 10).map { it.source }.toSet() == setOf("favorites", "shelf_items", "download_items"))
        bridge.setShelfHidden(shelf.id, true)
        bridge.setSiteHidden(second.siteId, true)
        shelf.id
    }
    open().use { bridge ->
        val hidden = bridge.librarySnapshot()
        check(hidden.hiddenShelfIds == setOf(shelfId))
        val managed = hidden.shelves.single { it.id == shelfId }
        check(managed.hidden && managed.itemKeys.isEmpty())
        check(hidden.favorites.isEmpty() && hidden.downloads.isEmpty())
        check(hidden.stats.favoriteCount == 0 && hidden.stats.shelfCount == 1 && hidden.stats.downloadTotalBytes == 0L)
        check(hidden.smartShelves.single().matches.isEmpty())
        check(bridge.searchLibrary("星野", 10).isEmpty() && bridge.searchLibrary("私人图册", 10).isEmpty())
        check(bridge.listFavorites().isEmpty() && bridge.listLibraryDownloads().isEmpty())
        check(!bridge.deleteLibraryShelf(shelfId))
        check(bridge.cleanupCompletedDownloads() == 0)
        check(hidden.subscriptions == listOf(first))
        bridge.markAllSubscriptionsRead()
        bridge.setSiteHidden(second.siteId, false)
        bridge.setShelfHidden(shelfId, false)
    }
    open().use { bridge ->
        val visible = bridge.librarySnapshot()
        check(visible.stats.unreadSubscriptionCount == second.unreadCount)
        check(visible.subscriptions.toSet() == setOf(first.copy(unreadCount = 0), second))
        check(visible.downloads == listOf(download))
        check(visible.stats.shelfCount == 2 && visible.stats.downloadTotalBytes == 123L)
        check(visible.smartShelves.single().matches == setOf(key))
        bridge.saveSubscriptionTotal(first.copy(unreadCount = 9, lastUpdatedMs = 11))
        bridge.markSubscriptionRead(second)
        bridge.saveSubscriptionTotal(second)
        check(bridge.librarySnapshot().stats.unreadSubscriptionCount == 9)
        bridge.deleteFavorite(movie.siteId, movie.kind, movie.targetId)
        check(bridge.librarySnapshot().shelves.single { it.id == shelfId }.itemKeys == setOf(key))
        bridge.deleteFavorite(photo.siteId, photo.kind, photo.targetId)
        check(bridge.librarySnapshot().shelves.single { it.id == shelfId }.itemKeys.isEmpty())
        check(bridge.searchLibrary("星野", 10).single().source == "download_items")
        bridge.upsertFavorite(photo)
        bridge.setShelfFavorite(shelfId, key, true)
        bridge.setShelfFavorite(shelfId, key, false)
        check(bridge.librarySnapshot().shelves.single { it.id == shelfId }.itemKeys.isEmpty())
        bridge.setShelfFavorite(shelfId, key, true)
        check(bridge.deleteLibraryShelf(shelfId))
        bridge.deleteSmartShelf(rule.id)
    }
    open().use { bridge ->
        val restored = bridge.librarySnapshot()
        check(restored.shelves.single().isProtected && restored.smartShelves.isEmpty())
        check(restored.favorites == listOf(photo) && restored.stats.unreadSubscriptionCount == 9)
        check(bridge.searchLibrary("动态星选", 10).isEmpty())
        check(bridge.searchLibrary("星野", 10).none { it.source == "shelf_items" })
    }
}
