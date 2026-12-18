package com.raven.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class FavoritesViewModel(
    private val favoriteRepository: FavoriteRepository,
    private val folderRepository: FavoriteFolderRepository,
    private val authorOverrideRepository: MediaAuthorOverrideRepository,
    private val tagOverrideRepository: MediaTagOverrideRepository,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
    private val preferencesRepository: PreferencesRepository,
    private val shelfRepository: ShelfRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val initialSiteId: SiteId? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private data class UndoFavoriteEntry(val item: FavoriteItem, val folderIds: Set<String>)
    private data class FavoriteUndoSnapshot(val token: Long, val entries: List<UndoFavoriteEntry>)

    private val controls = MutableStateFlow(FavoritesControls(siteFilter = initialSiteId))
    private val feedback = LibraryActionFeedback(viewModelScope)
    internal val actionFeedback = feedback.messages
    internal val feedbackEvents = feedback.feedbackEvents
    private val undoTokenSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val pendingUndo = MutableStateFlow<FavoriteUndoSnapshot?>(null)
    private val actions = FavoritesActions(
        scope = viewModelScope,
        dispatchers = dispatchers,
        folderRepository = folderRepository,
        authorOverrideRepository = authorOverrideRepository,
        tagOverrideRepository = tagOverrideRepository,
        shelfRepository = shelfRepository,
        feedback = feedback,
        onSelectionClear = ::clearSelection,
    )

    internal val visibility = privateLibrary?.observe() ?: flowOf(null)
    internal fun currentVisibility() = privateLibrary?.snapshot()

    init {
        viewModelScope.launch(dispatchers.io) {
            runCatching { preferencesRepository.settings.first() }.getOrNull()?.let { settings ->
                controls.update { it.copy(groupMode = FavoriteGroupMode.fromPreference(settings.favoritesGroupMode)) }
            }
        }
    }

    private var policySeen = false
    private var lastPolicy: PrivateLibraryVisibility? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<FavoritesUiState> = visibility.flatMapLatest { policy ->
        // Re-subscribing after a background pause must reuse the retained state; only the first
        // collection or a real visibility change should seed the empty loading state.
        val policyChanged = !policySeen || policy != lastPolicy
        policySeen = true
        lastPolicy = policy
        val content = observeFavoritesState(
            policy, favoriteRepository, shelfRepository, folderRepository,
            mediaTagCacheRepository, authorOverrideRepository, tagOverrideRepository, siteRegistry, controls,
        )
        if (policyChanged) content.onStart { emit(FavoritesUiState(visibility = policy)) } else content
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FavoritesUiState(),
    )

    fun pluginFor(siteId: SiteId): SitePlugin? = siteRegistry.record(siteId)

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectSiteFilter(siteId: SiteId?) {
        controls.update { it.copy(siteFilter = siteId) }
    }

    fun selectGroupMode(mode: FavoriteGroupMode) {
        controls.update { it.copy(groupMode = mode) }
        viewModelScope.launch(dispatchers.io) { runCatching { preferencesRepository.downloads.setFavoritesGroupMode(mode.name) } }
    }

    fun toggleSection(key: String) {
        controls.update {
            it.copy(collapsedKeys = if (key in it.collapsedKeys) it.collapsedKeys - key else it.collapsedKeys + key)
        }
    }

    fun resetFilters() {
        controls.update { it.copy(searchQuery = "", siteFilter = initialSiteId) }
    }

    fun toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
        controls.update {
            it.copy(selectionMode = enabled, selectedKeys = if (enabled) it.selectedKeys else emptySet())
        }
    }

    fun toggleSelectItem(item: FavoriteItem) {
        controls.update { current ->
            val next = if (item.compositeKey in current.selectedKeys) current.selectedKeys - item.compositeKey
            else current.selectedKeys + item.compositeKey
            current.copy(selectionMode = true, selectedKeys = next)
        }
    }

    fun selectRange(keys: Collection<String>) {
        if (keys.isEmpty()) return
        controls.update { it.copy(selectionMode = true, selectedKeys = it.selectedKeys + keys) }
    }

    fun selectAllVisible() {
        val visibleKeys = uiState.value.items.mapTo(linkedSetOf()) { it.compositeKey }
        controls.update { it.copy(selectionMode = true, selectedKeys = visibleKeys) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedKeys = emptySet()) }
    }

    fun removeFavorite(item: FavoriteItem) {
        viewModelScope.launch(dispatchers.io) {
            val folderIds = snapshotFolderIds(listOf(item))[item.compositeKey].orEmpty()
            libraryActionResult { folderRepository.removeItemFromAllFolders(item) }
            libraryActionResult { favoriteRepository.remove(item.siteId, item.kind, item.targetId) }
                .onSuccess {
                    val token = recordUndo(listOf(UndoFavoriteEntry(item, folderIds)))
                    feedback.show("已取消收藏", actionLabel = "撤销") { undoRemoval(token) }
                }
                .onFailure { feedback.show("取消收藏失败，请重试") }
        }
    }

    fun removeSelected() {
        val snapshot = uiState.value
        val targets = snapshot.items.filter { it.compositeKey in snapshot.selectedKeys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val foldersByKey = snapshotFolderIds(targets)
            val removed = targets.filter { item ->
                libraryActionResult {
                    folderRepository.removeItemFromAllFolders(item)
                    favoriteRepository.remove(item.siteId, item.kind, item.targetId)
                }.isSuccess
            }
            val failed = targets.size - removed.size
            if (failed == 0) clearSelection()
            else controls.update { it.copy(selectedKeys = it.selectedKeys - removed.mapTo(hashSetOf()) { r -> r.compositeKey }) }
            val message = when {
                failed == 0 -> "已移除 ${removed.size} 项收藏"
                removed.isEmpty() -> "移除收藏失败，请重试"
                else -> "已移除 ${removed.size} 项收藏，$failed 项移除失败"
            }
            if (removed.isNotEmpty()) {
                val token = recordUndo(removed.map { UndoFavoriteEntry(it, foldersByKey[it.compositeKey].orEmpty()) })
                feedback.show(message, actionLabel = "撤销") { undoRemoval(token) }
            } else {
                feedback.show(message)
            }
        }
    }

    private suspend fun snapshotFolderIds(items: List<FavoriteItem>): Map<String, Set<String>> {
        val memberships = libraryActionResult { folderRepository.observeMemberships().first() }.getOrDefault(emptyList())
        if (memberships.isEmpty()) return emptyMap()
        return items.associate { item ->
            val ids = memberships
                .filter { it.siteId == item.siteId.value && it.kind == item.kind && it.targetId == item.targetId }
                .mapTo(linkedSetOf()) { it.folderId }
            item.compositeKey to ids
        }
    }

    private fun recordUndo(entries: List<UndoFavoriteEntry>): Long {
        val token = undoTokenSeq.incrementAndGet()
        pendingUndo.value = FavoriteUndoSnapshot(token, entries)
        return token
    }

    internal fun undoRemoval(token: Long) {
        val claimed = pendingUndo.getAndUpdate { if (it?.token == token) null else it } ?: return
        if (claimed.token != token) return
        viewModelScope.launch(dispatchers.io) {
            var restored = 0
            for (entry in claimed.entries) {
                libraryActionResult {
                    favoriteRepository.add(entry.item)
                    if (entry.folderIds.isNotEmpty()) {
                        folderRepository.setFoldersForItem(entry.item, entry.folderIds)
                    }
                    restored++
                }
            }
            feedback.show(if (restored > 0) "已恢复 $restored 项收藏" else "撤销收藏失败，请重试")
        }
    }

    fun clearSiteFavorites(siteId: SiteId) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { favoriteRepository.clearBySite(siteId) }
                .onSuccess { clearSelection(); feedback.show("已清空 ${siteRegistry.displayNameFor(siteId)} 当前可见的收藏") }
                .onFailure { feedback.showFailure(it, "清空收藏失败，请重试") }
        }
    }

    fun addFavoritesToShelf(shelfId: String, items: List<FavoriteItem>) = actions.addFavoritesToShelf(shelfId, items)

    fun createShelfAndAddFavorites(shelfName: String, items: List<FavoriteItem>) =
        actions.createShelfAndAddFavorites(shelfName, items)

    fun createFolder(name: String) = actions.createFolder(name)
    fun renameFolder(id: String, name: String) = actions.renameFolder(id, name)
    fun deleteFolder(id: String) = actions.deleteFolder(id)
    fun reorderFolders(orderedIds: List<String>) = actions.reorderFolders(orderedIds)
    fun setFoldersForItems(items: List<FavoriteItem>, folderIds: Set<String>) =
        actions.setFoldersForItems(items, folderIds)
    fun setAuthorOverride(item: FavoriteItem, authorLabel: String) =
        actions.setAuthorOverride(item, authorLabel)
    fun setTagOverride(item: FavoriteItem, tags: List<String>) =
        actions.setTagOverride(item, tags)
}
