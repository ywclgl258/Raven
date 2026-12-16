package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HistoryViewModel(
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val controls = MutableStateFlow(HistoryControls())

    val uiState = observeHistory(historyRepository, shelfRepository, siteRegistry, controls, dispatchers, viewModelScope)

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectMediaFilter(filter: LibraryMediaFilter) {
        controls.update { it.copy(mediaFilter = filter) }
    }

    fun selectCompletionFilter(filter: ShelfCompletionFilter) {
        controls.update { it.copy(completionFilter = filter) }
    }

    fun selectSiteFilter(siteId: SiteId?) {
        controls.update { it.copy(siteFilter = siteId) }
    }

    fun resetFilters() {
        controls.update {
            it.copy(
                searchQuery = "",
                mediaFilter = LibraryMediaFilter.ALL,
                completionFilter = ShelfCompletionFilter.ALL,
                siteFilter = null,
            )
        }
    }

    fun toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
        controls.update {
            it.copy(
                selectionMode = enabled,
                selectedKeys = if (enabled) it.selectedKeys else emptySet(),
            )
        }
    }

    fun toggleSelectEntry(entry: HistoryEntryUi) {
        controls.update { current ->
            val next = if (entry.compositeKey in current.selectedKeys) {
                current.selectedKeys - entry.compositeKey
            } else {
                current.selectedKeys + entry.compositeKey
            }
            current.copy(selectionMode = true, selectedKeys = next)
        }
    }

    fun selectAllVisible() {
        val visible = uiState.value.entries.mapTo(linkedSetOf()) { it.compositeKey }
        controls.update { it.copy(selectionMode = true, selectedKeys = visible) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedKeys = emptySet()) }
    }

    fun removeEntry(entry: HistoryEntryUi) {
        viewModelScope.launch(dispatchers.io) {
            try {
                val captured = historyRepository.captureForUndo(entry)
                historyRepository.deleteEntry(entry)
                controls.update {
                    it.copy(message = null, pendingUndo = captured, undoToken = it.undoToken + 1)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                controls.update { it.copy(message = "删除失败：${error.message ?: "请重试"}") }
            }
        }
    }

    fun undoLastRemoval() = undoLastRemoval(expectedToken = null)

    fun undoLastRemoval(expectedToken: Long?) {
        val claimed = controls.getAndUpdate { current ->
            if (expectedToken == null || current.undoToken == expectedToken) current.copy(pendingUndo = null)
            else current
        }
        if (expectedToken != null && claimed.undoToken != expectedToken) return
        val pending = claimed.pendingUndo ?: return
        viewModelScope.launch(dispatchers.io) {
            val message = try {
                pending.watches.forEach { historyRepository.saveWatchProgress(it) }
                pending.readings.forEach { historyRepository.saveReadingProgress(it) }
                "已恢复刚才删除的历史记录"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                "恢复失败：${error.message ?: "请重试"}"
            }
            controls.update { current ->
                if (current.undoToken == claimed.undoToken) current.copy(message = message) else current
            }
        }
    }

    fun dismissUndo(expectedToken: Long? = null) {
        controls.update { current ->
            if (expectedToken == null || current.undoToken == expectedToken) current.copy(pendingUndo = null)
            else current
        }
    }

    fun removeSelected() {
        val snapshot = uiState.value
        val targets = snapshot.entries.filter { it.compositeKey in snapshot.selectedKeys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var removed = 0
            var failed = 0
            for (entry in targets) {
                libraryActionResult { historyRepository.deleteEntry(entry) }
                    .onSuccess { removed++ }
                    .onFailure { failed++ }
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = buildString {
                        append("已移除 $removed 条历史记录")
                        if (failed > 0) append("，$failed 条删除失败")
                    },
                )
            }
        }
    }

    fun clearHistory(siteId: SiteId? = null) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { historyRepository.clearVisibleHistory(siteId) }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "清空历史失败，请重试") }
                return@launch
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = if (siteId == null) {
                        "已清空当前可见的观看与阅读历史"
                    } else {
                        "已清空 ${siteRegistry.displayNameFor(siteId)} 当前可见的历史记录"
                    },
                )
            }
        }
    }

    fun addEntriesToShelf(shelfId: String, entries: List<HistoryEntryUi>) {
        if (entries.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val added = shelfRepository.addItems(
                shelfId = shelfId,
                items = entries.map { it.shelfMediaItem.toLibraryShelfItem(shelfId) },
            )
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedKeys = emptySet(),
                    message = if (added > 0) "已将 $added 项加入片单" else "所选作品已在目标片单中",
                )
            }
        }
    }

    fun createShelfAndAddEntries(shelfName: String, entries: List<HistoryEntryUi>) {
        if (entries.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                val created = shelfRepository.createShelf(name = shelfName)
                val added = shelfRepository.addItems(
                    shelfId = created.id,
                    items = entries.map { it.shelfMediaItem.toLibraryShelfItem(created.id) },
                )
                created.name to added
            }.onSuccess { (name, added) ->
                controls.update {
                    it.copy(
                        selectionMode = false,
                        selectedKeys = emptySet(),
                        message = "已创建「$name」并加入 $added 项作品",
                    )
                }
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "创建片单失败") }
            }
        }
    }

    fun clearMessage() {
        controls.update { it.copy(message = null) }
    }
}
