package com.raven.app.feature.library

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LibraryHubViewModel(
    private val shelfRepository: ShelfRepository,
    private val historyRepository: HistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val downloadGateway: LibraryDownloadGateway,
    private val localLibraryImporter: LocalLibraryImporter,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    clockMs: () -> Long = System::currentTimeMillis,
    private val preferencesRepository: PreferencesRepository? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val selectedTab = savedStateHandle.getMutableStateFlow("libraryHubTab", LibraryHubTab.FAVORITES)
    private val importState = MutableStateFlow(LocalImportState())
    private val imports = LocalLibraryImports(
        scope = viewModelScope,
        dispatchers = dispatchers,
        localLibraryImporter = localLibraryImporter,
        state = { importState.value },
        updateState = { importState.update(it) },
        errorFallback = "请确认文件完整且空间充足",
    )
    private val shelfActions = LibraryHubShelves(shelfRepository)
    private val transientMessage = MutableStateFlow<String?>(null)
    private val allSiteOptions = siteRegistry.buildSiteFilterOptions(
        presentSiteIds = emptyList(),
        includeAllRegistered = true,
    )
    internal val visibility = privateLibrary?.observe() ?: flowOf(null)
    internal fun currentVisibility() = privateLibrary?.snapshot()

    private val initialState = LibraryHubUiState(selectedTab = selectedTab.value)
    private var policySeen = false
    private var lastPolicy: PrivateLibraryVisibility? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val contentFlow = visibility.flatMapLatest { policy ->
        // Only seed the empty loading state on the first collection or an actual visibility change.
        // A plain re-subscribe (returning from background) must keep the retained content so the
        // list scroll position survives instead of flashing back to the top.
        val policyChanged = !policySeen || policy != lastPolicy
        policySeen = true
        lastPolicy = policy
        val content = observeLibraryHubContent(
            shelfRepository, siteRegistry, clockMs, preferencesRepository, policy,
            allSiteOptions, importState, transientMessage,
        )
        if (policyChanged) content.onStart { emit(initialState.copy(visibility = policy)) } else content
    }.flowOn(dispatchers.default)

    val uiState = combine(
        contentFlow,
        selectedTab,
    ) { content, tab ->
        content.copy(selectedTab = tab)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = initialState,
    )

    fun selectTab(tab: LibraryHubTab) {
        selectedTab.value = tab
    }

    fun clearMessage() {
        transientMessage.value = null
    }

    fun clearImportStatus() {
        importState.update { it.copy(lastMessage = null, isError = false) }
    }

    fun completeLibraryTutorial() {
        val repo = preferencesRepository ?: return
        viewModelScope.launch(dispatchers.io) {
            repo.tutorials.markTutorialSeen(FeatureTutorialIds.LIBRARY_HUB)
        }
    }

    fun skipAllTutorials() {
        val repo = preferencesRepository ?: return
        viewModelScope.launch(dispatchers.io) {
            repo.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
    }

    fun removeFromWatchLater(item: ShelfItem) {
        runShelfAction("移出稍后观看失败") { shelfActions.removeFromWatchLater(item) }
    }

    fun createShelf(name: String, note: String = "", isPinned: Boolean = false) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            transientMessage.value = "请输入片单名称"
            return
        }
        runShelfAction("创建片单失败") { shelfActions.create(cleanName, note, isPinned) }
    }

    fun updateShelf(shelfId: String, name: String, note: String, isPinned: Boolean) {
        runShelfAction("更新片单失败") { shelfActions.update(shelfId, name, note, isPinned) }
    }

    fun toggleShelfPinned(shelf: Shelf) {
        runShelfAction("更新置顶状态失败") { shelfActions.togglePinned(shelf) }
    }

    fun deleteShelf(shelfId: String) {
        if (shelfId == Shelf.WATCH_LATER_ID) {
            transientMessage.value = "内置「稍后看」片单不可删除"
            return
        }
        runShelfAction("删除片单失败") { shelfActions.delete(shelfId) }
    }

    fun saveSmartShelf(
        id: String = "",
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec = SmartShelfFilterSpec(),
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            transientMessage.value = "请输入智能片单名称"
            return
        }
        runShelfAction("保存智能片单失败") {
            shelfActions.saveSmart(id, cleanName, rule, mediaKindFilter, siteIdFilter, isPinned, filterSpec)
        }
    }

    fun deleteSmartShelf(id: String) {
        runShelfAction("删除智能片单失败") { shelfActions.deleteSmart(id) }
    }

    private fun runShelfAction(errorFallback: String, action: suspend () -> String?) {
        viewModelScope.launch(dispatchers.io) {
            try {
                action()?.let { transientMessage.value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                transientMessage.value = error.message ?: errorFallback
            }
        }
    }

    fun resolveLinkText(rawText: String): ResolvedLinkPreview? {
        val (plugin, link) = siteRegistry.resolveLinkFromText(rawText) ?: return null
        val policy = privateLibrary?.snapshot(includeUnlocked = true)
        if (policy != null && !policy.allowsSite(plugin.id)) return null
        val kindLabel = when (link) {
            is ResolvedLink.Video -> "视频"
            is ResolvedLink.Audio -> "音声"
            is ResolvedLink.Gallery -> if (link.pageIndex != null) "图集 · 第 ${link.pageIndex} 页" else "漫画 / 图集"
            is ResolvedLink.Feed -> "站点列表 / 标签"
            is ResolvedLink.Directory -> "站点目录"
            is ResolvedLink.Novel -> if (link.chapterId != null) "轻小说 · 章节" else "轻小说"
        }
        return ResolvedLinkPreview(plugin.id, plugin.descriptor.displayName, kindLabel, link)
    }

    fun importArchive(uri: Uri) = imports.importArchive(uri)

    fun importDirectory(treeUri: Uri) = imports.importDirectory(treeUri)

    fun importVideo(uri: Uri) = imports.importVideo(uri)

    fun removeLocalBook(bookId: String) {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult {
                deleteLocalBookCompletely(
                    bookId = bookId,
                    localLibraryImporter = localLibraryImporter,
                    shelfRepository = shelfRepository,
                    historyRepository = historyRepository,
                    favoriteRepository = favoriteRepository,
                    bookmarkRepository = bookmarkRepository,
                )
            }.onSuccess {
                transientMessage.value = "已移除本地内容，并清理关联片单、收藏、书签与历史记录"
            }.onFailure { error ->
                transientMessage.value = error.message ?: "移除本地内容失败"
            }
        }
    }

    fun refreshLocalBooks() {
        viewModelScope.launch(dispatchers.io) {
            localLibraryImporter.refreshBooksSnapshot()
        }
    }

    fun cancelImport() = imports.cancelImport()

    fun retryImport() = imports.retryImport()
}
