package com.raven.app.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LocalLibraryViewModel(
    private val localLibraryImporter: LocalLibraryImporter,
    private val shelfRepository: ShelfRepository,
    private val historyRepository: HistoryRepository,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val favoriteRepository: FavoriteRepository? = null,
    private val bookmarkRepository: BookmarkRepository? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(LocalLibraryControls())

    private val imports = LocalLibraryImports(
        scope = viewModelScope,
        dispatchers = dispatchers,
        localLibraryImporter = localLibraryImporter,
        state = { controls.value.importState },
        updateState = { transform -> controls.update { it.copy(importState = transform(it.importState)) } },
        refreshStorageInfo = ::refreshStorageInfo,
    )

    init {
        refreshStorageInfo()
        viewModelScope.launch(dispatchers.io) {
            runCatching { localLibraryImporter.refreshBooksSnapshot() }
        }
    }

    val uiState: StateFlow<LocalLibraryUiState> = combine(
        localLibraryImporter.books.filterLibraryMedia(privateLibrary, { SiteId.LOCAL }, { it.id }),
        shelfRepository.observeShelvesWithSummary(),
        controls,
    ) { allBooks, shelves, ctrl ->
        ctrl.toUiState(allBooks, shelves, localLibraryImporter)
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LocalLibraryUiState(),
    )

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectKindFilter(filter: LocalLibraryKindFilter) {
        controls.update { it.copy(kindFilter = filter) }
    }

    fun selectSort(sort: LocalLibrarySort) {
        controls.update { it.copy(sort = sort) }
    }

    fun toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
        controls.update {
            it.copy(
                selectionMode = enabled,
                selectedIds = if (enabled) it.selectedIds else emptySet(),
            )
        }
    }

    fun toggleSelectBook(bookId: String) {
        controls.update { current ->
            val next = if (bookId in current.selectedIds) {
                current.selectedIds - bookId
            } else {
                current.selectedIds + bookId
            }
            current.copy(selectionMode = true, selectedIds = next)
        }
    }

    fun selectRange(ids: Collection<String>) {
        if (ids.isEmpty()) return
        controls.update { current ->
            current.copy(
                selectionMode = true,
                selectedIds = current.selectedIds + ids,
            )
        }
    }

    fun selectAllVisible() {
        val visibleIds = uiState.value.books.mapTo(linkedSetOf()) { it.id }
        controls.update { it.copy(selectionMode = true, selectedIds = visibleIds) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    fun importArchive(uri: Uri) = imports.importArchive(uri)
    fun importDirectory(treeUri: Uri) = imports.importDirectory(treeUri)
    fun importVideo(uri: Uri) = imports.importVideo(uri)
    fun cancelImport() = imports.cancelImport()
    fun retryImport() = imports.retryImport()

    fun removeBook(bookId: String) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                deleteBook(bookId)
            }.onSuccess {
                controls.update { it.copy(message = "已删除本地内容，并清理关联片单、收藏、书签与历史记录") }
                refreshStorageInfo()
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "删除失败") }
            }
        }
    }

    private suspend fun deleteBook(bookId: String) = deleteLocalBookCompletely(
        bookId = bookId,
        localLibraryImporter = localLibraryImporter,
        shelfRepository = shelfRepository,
        historyRepository = historyRepository,
        favoriteRepository = favoriteRepository,
        bookmarkRepository = bookmarkRepository,
    )

    fun removeSelectedBooks() {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var removed = 0
            var failed = 0
            for (id in ids) {
                libraryActionResult {
                    deleteBook(id)
                }.onSuccess { removed += 1 }
                    .onFailure { failed += 1 }
            }
            val message = when {
                failed == 0 -> "已删除 $removed 项本地内容，并清理关联片单、收藏、书签与历史记录"
                removed == 0 -> "$failed 项本地内容删除失败，请重试"
                else -> "已删除 $removed 项本地内容，$failed 项删除失败"
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = message,
                )
            }
            refreshStorageInfo()
        }
    }

    fun addSelectedToShelf(shelfId: String) {
        val selectedMedia = selectedMedia()
        if (selectedMedia.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val added = shelfRepository.addItems(
                shelfId = shelfId,
                items = selectedMedia.map { it.toLibraryShelfItem(shelfId) },
            )
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = if (added > 0) "已将 $added 项本地内容加入片单" else "所选内容已在目标片单中",
                )
            }
        }
    }

    fun createShelfAndAddSelected(shelfName: String) {
        val selectedMedia = selectedMedia()
        if (selectedMedia.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                val created = shelfRepository.createShelf(name = shelfName)
                val added = shelfRepository.addItems(
                    shelfId = created.id,
                    items = selectedMedia.map { it.toLibraryShelfItem(created.id) },
                )
                created.name to added
            }.onSuccess { (name, added) ->
                controls.update {
                    it.copy(
                        selectionMode = false,
                        selectedIds = emptySet(),
                        message = "已创建「$name」并加入 $added 项内容",
                    )
                }
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "创建片单失败") }
            }
        }
    }

    private fun selectedMedia(): List<MediaItem> {
        val snapshot = uiState.value
        return snapshot.books.filter { it.id in snapshot.selectedIds }.mapNotNull { snapshot.mediaItems[it.id] }
    }

    fun saveMetadata(value: LocalMediaMetadata, onSaved: () -> Unit) {
        viewModelScope.launch {
            try {
                localLibraryImporter.updateMetadata(value)
                controls.update { it.copy(message = "已保存元数据") }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                controls.update { it.copy(message = "保存元数据失败") }
            }
        }
    }

    fun clearMessage() = controls.update { it.copy(message = null) }

    fun clearImportStatus() {
        controls.update { it.copy(importState = it.importState.copy(lastMessage = null, isError = false)) }
    }

    private fun refreshStorageInfo() {
        viewModelScope.launch(dispatchers.io) {
            val usableBytes = runCatching { localLibraryImporter.libraryRoot.usableSpace }.getOrNull()
            controls.update { it.copy(availableBytes = usableBytes) }
        }
    }
}
