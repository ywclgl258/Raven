package com.raven.app.shared.library.state

import com.raven.app.shared.library.data.LibraryGateway
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.DownloadStatus
import com.raven.app.shared.library.model.LibraryFavoriteItem
import com.raven.app.shared.library.model.LibraryTab
import com.raven.app.shared.library.model.ShelfSummary
import com.raven.app.shared.library.model.SmartShelfRule
import com.raven.app.shared.library.model.SubscriptionSummary
import com.raven.app.shared.library.model.WATCH_LATER_SHELF_ID
import com.raven.app.shared.library.model.computeLibraryStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

private val REFRESH_TABLES: Set<String> = setOf("favorites", "watch_history", "reading_progress", "downloads")

/**
 * Unidirectional state holder for `:shared:feature-library`.
 * Reacts to Rust `dbInvalidations` and exposes guarded actions for favorites, shelves,
 * smart shelves, offline downloads, subscriptions, and CBZ inspection.
 */
class LibraryStateHolder(
    private val gateway: LibraryGateway,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
        observeGatewayCollections()
        observeDbInvalidations()
        refresh()
    }

    private fun observeGatewayCollections() {
        scope.launch {
            combine(
                gateway.shelves,
                gateway.smartShelves,
                gateway.downloads,
                gateway.subscriptions,
            ) { shelves, smartShelves, downloads, subscriptions ->
                Tuple4(shelves, smartShelves, downloads, subscriptions)
            }.collect { (shelves, smartShelves, downloads, subscriptions) ->
                _state.update { current ->
                    current.copy(
                        shelves = shelves,
                        smartShelves = smartShelves,
                        downloads = downloads,
                        subscriptions = subscriptions,
                        stats = computeLibraryStats(
                            favorites = current.favorites,
                            shelves = shelves,
                            smartShelves = smartShelves,
                            downloads = downloads,
                            subscriptions = subscriptions,
                        ),
                    )
                }
            }
        }
    }

    private fun observeDbInvalidations() {
        scope.launch {
            gateway.dbInvalidations.collect { event ->
                if (event.tables.any { it in REFRESH_TABLES }) {
                    _state.update {
                        it.copy(
                            lastInvalidationMs = event.timestampMs,
                            invalidationCount = it.invalidationCount + 1,
                        )
                    }
                    refreshInternal()
                }
            }
        }
    }

    fun selectTab(tab: LibraryTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        scope.launch { refreshInternal() }
    }

    private suspend fun refreshInternal() {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val favorites = gateway.listFavorites()
            val query = _state.value.searchQuery.trim()
            val hits = if (query.isNotEmpty()) gateway.searchLibrary(query, limit = 50) else emptyList()
            _state.update { current ->
                current.copy(
                    favorites = favorites,
                    searchHits = hits,
                    stats = computeLibraryStats(
                        favorites = favorites,
                        shelves = current.shelves,
                        smartShelves = current.smartShelves,
                        downloads = current.downloads,
                        subscriptions = current.subscriptions,
                    ),
                    isLoading = false,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            _state.update { it.copy(isLoading = false, errorMessage = ex.message ?: "片库刷新失败") }
        }
    }

    fun submitSearch(query: String = _state.value.searchQuery) {
        _state.update { it.copy(searchQuery = query) }
        scope.launch { runGuarded("搜索失败") { executeSearch(query.trim()) } }
    }

    private suspend fun executeSearch(trimmed: String) {
        val hits = if (trimmed.isEmpty()) emptyList() else gateway.searchLibrary(trimmed, limit = 50)
        _state.update { it.copy(searchHits = hits, errorMessage = null) }
    }

    fun addFavorite(title: String, siteId: String, kind: String, targetId: String, url: String) {
        val cleanTitle = title.trim()
        val cleanSite = siteId.trim()
        val cleanTarget = targetId.trim()
        if (cleanTitle.isEmpty() || cleanSite.isEmpty() || cleanTarget.isEmpty()) {
            _state.update { it.copy(errorMessage = "标题、站点和目标 ID 不能为空") }
            return
        }
        val item = LibraryFavoriteItem(
            siteId = cleanSite,
            kind = kind.trim().ifEmpty { "COMIC" },
            targetId = cleanTarget,
            title = cleanTitle,
            url = url.trim().ifEmpty { "https://example.invalid/$cleanSite/$cleanTarget" },
            addedAt = nowMs(),
        )
        scope.launch {
            runGuarded("添加收藏失败") {
                gateway.upsertFavorite(item)
                refreshInternal()
                _state.update { it.copy(showAddFavoriteSheet = false, statusMessage = "已收藏「$cleanTitle」") }
            }
        }
    }

    fun removeFavorite(item: LibraryFavoriteItem) {
        scope.launch {
            runGuarded("移除收藏失败") {
                gateway.deleteFavorite(item.siteId, item.kind, item.targetId)
                refreshInternal()
                _state.update { it.copy(statusMessage = "已移除「${item.title}」") }
            }
        }
    }

    fun createShelf(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(errorMessage = "书架名称不能为空") }
            return
        }
        scope.launch {
            runGuarded("创建书架失败") {
                val created = gateway.createShelf(trimmed)
                _state.update { it.copy(showCreateShelfSheet = false, statusMessage = "已创建书架「${created.name}」") }
            }
        }
    }

    fun requestDeleteShelf(shelf: ShelfSummary) {
        if (shelf.isProtected || shelf.id == WATCH_LATER_SHELF_ID) {
            _state.update { it.copy(errorMessage = "内置书架「${shelf.name}」受保护，无法删除") }
            return
        }
        _state.update { it.copy(confirmDeleteShelf = shelf) }
    }

    fun dismissDeleteShelf() {
        _state.update { it.copy(confirmDeleteShelf = null) }
    }

    fun confirmDeleteShelf() {
        val target = _state.value.confirmDeleteShelf ?: return
        _state.update { it.copy(confirmDeleteShelf = null) }
        deleteShelf(target.id)
    }

    fun deleteShelf(shelfId: String) {
        if (shelfId == WATCH_LATER_SHELF_ID) {
            _state.update { it.copy(errorMessage = "内置「稍后再看」书架受保护，禁止删除") }
            return
        }
        scope.launch {
            runGuarded("删除书架失败") {
                val deleted = gateway.deleteShelf(shelfId)
                val msg = if (deleted) "已删除书架" else "书架受保护或不存在"
                _state.update { it.copy(statusMessage = msg) }
            }
        }
    }

    fun addItemToShelf(shelfId: String, itemKey: String) {
        scope.launch { runGuarded("加入书架失败") { gateway.addItemToShelf(shelfId, itemKey) } }
    }

    fun removeItemFromShelf(shelfId: String, itemKey: String) {
        scope.launch { runGuarded("移出书架失败") { gateway.removeItemFromShelf(shelfId, itemKey) } }
    }

    fun createSmartShelf(name: String, siteId: String?, kind: String?, titleKeyword: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(errorMessage = "智能书架名称不能为空") }
            return
        }
        val rule = SmartShelfRule(
            id = "smart-${nowMs()}-${_state.value.smartShelves.size + 1}",
            name = trimmed,
            siteId = siteId?.trim()?.takeIf { it.isNotEmpty() },
            kind = kind?.trim()?.takeIf { it.isNotEmpty() },
            titleKeyword = titleKeyword.trim(),
        )
        scope.launch {
            runGuarded("创建智能书架失败") {
                gateway.upsertSmartShelf(rule)
                _state.update { it.copy(showCreateSmartShelfSheet = false, statusMessage = "已创建智能书架「$trimmed」") }
            }
        }
    }

    fun deleteSmartShelf(ruleId: String) {
        scope.launch { runGuarded("删除智能书架失败") { gateway.deleteSmartShelf(ruleId) } }
    }

    fun matchedItemsForRule(rule: SmartShelfRule): List<LibraryFavoriteItem> =
        _state.value.favorites.filter { rule.matches(it) }

    fun addDownload(item: DownloadItemState) {
        scope.launch { runGuarded("添加下载失败") { gateway.upsertDownload(item) } }
    }

    fun pauseDownload(id: String) {
        scope.launch { runGuarded("暂停下载失败") { gateway.updateDownloadStatus(id, DownloadStatus.PAUSED) } }
    }

    fun resumeDownload(id: String) {
        scope.launch { runGuarded("继续下载失败") { gateway.updateDownloadStatus(id, DownloadStatus.RUNNING) } }
    }

    fun retryDownload(id: String) {
        scope.launch {
            runGuarded("重试下载失败") {
                gateway.updateDownloadStatus(id, DownloadStatus.QUEUED, progress = 0f)
            }
        }
    }

    fun toggleDownloadPinnedKeep(id: String, pinnedKeep: Boolean) {
        scope.launch { runGuarded("更新保留标记失败") { gateway.setDownloadPinnedKeep(id, pinnedKeep) } }
    }

    fun cleanupCompletedDownloads() {
        scope.launch {
            runGuarded("清理已完成下载失败") {
                val removed = gateway.cleanupCompletedDownloads()
                _state.update { it.copy(statusMessage = "已清理 $removed 项已完成下载（保留锁定项不受影响）") }
            }
        }
    }

    fun addSubscription(subscription: SubscriptionSummary) {
        scope.launch { runGuarded("添加订阅失败") { gateway.upsertSubscription(subscription) } }
    }

    fun markSubscriptionRead(id: String) {
        scope.launch {
            runGuarded("标记已读失败") {
                gateway.markSubscriptionRead(id)
                _state.update { it.copy(statusMessage = "已标记为已读") }
            }
        }
    }

    fun markAllSubscriptionsRead() {
        scope.launch {
            runGuarded("全部已读失败") {
                gateway.markAllSubscriptionsRead()
                _state.update { it.copy(statusMessage = "全部订阅已标为已读") }
            }
        }
    }

    fun inspectCbz(path: String) {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            runGuarded("CBZ 校验失败") {
                val model = gateway.inspectCbzFile(trimmed)
                _state.update { it.copy(cbzInspectPath = trimmed, lastCbzInspect = model) }
            }
        }
    }

    fun toggleHiddenShelf(shelfId: String, hidden: Boolean) {
        val next = if (hidden) _state.value.hiddenShelfIds + shelfId else _state.value.hiddenShelfIds - shelfId
        scope.launch {
            runGuarded("更新隐藏书架失败") {
                gateway.setHiddenShelves(next.toList().sorted())
                _state.update { it.copy(hiddenShelfIds = next) }
            }
        }
    }

    fun setCreateShelfSheetVisible(visible: Boolean) = _state.update { it.copy(showCreateShelfSheet = visible) }
    fun setCreateSmartShelfSheetVisible(visible: Boolean) = _state.update { it.copy(showCreateSmartShelfSheet = visible) }
    fun setAddFavoriteSheetVisible(visible: Boolean) = _state.update { it.copy(showAddFavoriteSheet = visible) }
    fun clearMessages() = _state.update { it.copy(errorMessage = null, statusMessage = null) }

    private suspend fun runGuarded(fallbackError: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            _state.update { it.copy(errorMessage = ex.message ?: fallbackError) }
        }
    }

    private data class Tuple4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
