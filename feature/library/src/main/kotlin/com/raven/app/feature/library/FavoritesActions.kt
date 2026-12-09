package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Folder/author/shelf mutations for the favorites screen, kept out of the ViewModel to respect the
 * 250-line redline. All work dispatches to IO and reports through [LibraryActionFeedback].
 */
internal class FavoritesActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val folderRepository: FavoriteFolderRepository,
    private val authorOverrideRepository: MediaAuthorOverrideRepository,
    private val tagOverrideRepository: MediaTagOverrideRepository,
    private val shelfRepository: ShelfRepository,
    private val feedback: LibraryActionFeedback,
    private val onSelectionClear: () -> Unit,
) {
    fun createFolder(name: String) {
        scope.launch(dispatchers.io) {
            libraryActionResult { folderRepository.create(name) }
                .onSuccess { feedback.show("已创建文件夹「${it.name}」") }
                .onFailure { feedback.showFailure(it, "创建文件夹失败") }
        }
    }

    fun renameFolder(id: String, name: String) {
        scope.launch(dispatchers.io) { libraryActionResult { folderRepository.rename(id, name) } }
    }

    fun deleteFolder(id: String) {
        scope.launch(dispatchers.io) {
            libraryActionResult { folderRepository.delete(id) }.onSuccess { feedback.show("已删除文件夹") }
        }
    }

    fun reorderFolders(orderedIds: List<String>) {
        scope.launch(dispatchers.io) { libraryActionResult { folderRepository.reorder(orderedIds) } }
    }

    fun setFoldersForItems(items: List<FavoriteItem>, folderIds: Set<String>) {
        scope.launch(dispatchers.io) {
            items.forEach { libraryActionResult { folderRepository.setFoldersForItem(it, folderIds) } }
            onSelectionClear()
            feedback.show("已更新文件夹归属")
        }
    }

    fun setAuthorOverride(item: FavoriteItem, authorLabel: String) {
        val label = authorLabel.trim()
        scope.launch(dispatchers.io) {
            libraryActionResult {
                if (label.isEmpty()) authorOverrideRepository.clear(item.siteId, item.targetId)
                else authorOverrideRepository.set(
                    item.siteId, item.targetId,
                    listOf(TagRef(slug = label.lowercase(), label = label, namespace = "author")),
                )
            }.onSuccess { feedback.show(if (label.isEmpty()) "已清除作者" else "已更新作者") }
        }
    }

    fun setTagOverride(item: FavoriteItem, tags: List<String>) {
        val custom = parseCustomWorkTags(tags.joinToString("，"))
        scope.launch(dispatchers.io) {
            libraryActionResult { tagOverrideRepository.set(item.siteId, item.targetId, custom) }
                .onSuccess { feedback.show(if (custom.isEmpty()) "已恢复站点标签" else "已更新作品标签") }
        }
    }

    fun addFavoritesToShelf(shelfId: String, items: List<FavoriteItem>) {
        val shelfItems = items.mapNotNull { it.toShelfItemOrNull(shelfId) }
        if (shelfItems.isEmpty()) { feedback.show("仅支持将视频、漫画、写真作品加入片单"); return }
        scope.launch(dispatchers.io) {
            libraryActionResult { shelfRepository.addItems(shelfId, shelfItems) }
                .onSuccess { added ->
                    onSelectionClear()
                    feedback.show(if (added > 0) "已将 $added 项作品加入片单" else "所选作品已在目标片单中")
                }
                .onFailure { feedback.showFailure(it, "加入片单失败，请重试") }
        }
    }

    fun createShelfAndAddFavorites(shelfName: String, items: List<FavoriteItem>) {
        val shelfItems = items.mapNotNull { it.toShelfItemOrNull() }
        if (shelfItems.isEmpty()) { feedback.show("仅支持将视频、漫画、写真作品加入片单"); return }
        scope.launch(dispatchers.io) {
            libraryActionResult {
                val created = shelfRepository.createShelf(name = shelfName)
                created.name to shelfRepository.addItems(created.id, shelfItems)
            }.onSuccess { (name, added) -> onSelectionClear(); feedback.show("已创建「$name」并加入 $added 项作品") }
                .onFailure { error -> feedback.showFailure(error, "创建片单失败") }
        }
    }
}

/** Keeps cancellation out of the operation's failure message and batch counters. */
internal inline fun <T> libraryActionResult(action: () -> T): Result<T> = try {
    Result.success(action())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
