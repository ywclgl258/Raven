package com.raven.app.feature.library

import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ImageFavoritesViewModel(
    private val bookmarkRepository: BookmarkRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(ImageFavoritesControls())
    private val cachedTags = mediaTagCacheRepository?.observeAllTags() ?: flowOf(emptyMap())

    val uiState: StateFlow<ImageFavoritesUiState> = combine(
        bookmarkRepository.observeImageFavorites(),
        cachedTags,
        controls,
    ) { allImages, workTags, ctrl ->
        val query = ctrl.searchQuery.trim().lowercase(Locale.ROOT)
        val siteLabels = allImages.map { it.siteId }.distinct().associateWith(siteRegistry::displayNameFor)
        val tagsByWork = allImages.map(ImageFavorite::workKey).distinct().associateWith { key ->
            workTags[key].orEmpty().mapNotNull(TagRef::toImageFavoriteTag)
        }
        val tagOptions = tagsByWork.values.flatten().distinctBy(ImageFavoriteTag::key)
            .sortedWith(compareBy<ImageFavoriteTag> { it.label }.thenBy { it.namespace })
        val selectedTag = tagOptions.firstOrNull { it.key == ctrl.tagFilter }
        val filtered = allImages.filter { favorite ->
            val matchesQuery = query.isEmpty() || favorite.mediaTitle.lowercase(Locale.ROOT).contains(query) ||
                siteLabels.getValue(favorite.siteId).lowercase(Locale.ROOT).contains(query) ||
                favorite.siteId.value.lowercase(Locale.ROOT).contains(query)
            val matchesSite = ctrl.siteFilter == null || favorite.siteId == ctrl.siteFilter
            val matchesTag = selectedTag == null || tagsByWork.getValue(favorite.workKey).any { it.key == selectedTag.key }
            matchesQuery && matchesSite && matchesTag
        }
        val existingIds = allImages.mapTo(HashSet(), ImageFavorite::id)
        ImageFavoritesUiState(
            searchQuery = ctrl.searchQuery,
            siteFilter = ctrl.siteFilter,
            totalCount = allImages.size,
            items = filtered,
            siteOptions = siteRegistry.buildSiteFilterOptions(allImages.map(ImageFavorite::siteId)),
            siteLabels = siteLabels,
            grouping = ctrl.grouping,
            tagOptions = tagOptions,
            selectedTag = selectedTag,
            selection = ctrl.selection.copy(ids = ctrl.selection.ids.intersect(existingIds)),
            message = ctrl.message,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ImageFavoritesUiState(),
    )

    fun updateSearchQuery(query: String) = controls.update { it.copy(searchQuery = query) }

    fun selectSiteFilter(siteId: SiteId?) = controls.update { it.copy(siteFilter = siteId) }

    fun selectGrouping(grouping: ImageFavoritesGrouping) = controls.update { it.copy(grouping = grouping) }

    fun selectTag(tag: ImageFavoriteTag?) = controls.update { it.copy(tagFilter = tag?.key) }

    fun enterSelection() = updateSelection { it.copy(active = true) }

    fun exitSelection() = updateSelection { ImageFavoritesSelection() }

    fun toggleSelection(id: String) = updateSelection {
        val ids = if (id in it.ids) it.ids - id else it.ids + id
        it.copy(active = true, ids = ids)
    }

    fun selectAllVisible() = updateSelection { selection ->
        selection.copy(ids = selection.ids + uiState.value.items.map(ImageFavorite::id))
    }

    fun selectRange(ids: Collection<String>) {
        if (ids.isEmpty()) return
        updateSelection { selection ->
            selection.copy(active = true, ids = selection.ids + ids)
        }
    }

    private fun updateSelection(transform: (ImageFavoritesSelection) -> ImageFavoritesSelection) {
        controls.update { if (it.selection.exportProgress == null) it.copy(selection = transform(it.selection)) else it }
    }

    fun exportSelected(saveImage: suspend (ImageFavorite) -> Unit) {
        val selection = controls.value.selection
        if (selection.ids.isEmpty() || selection.exportProgress != null) return
        setExportProgress("正在准备导出…")
        viewModelScope.launch(dispatchers.io) {
            val savedIds = mutableSetOf<String>()
            var message: String? = null
            try {
                val images = bookmarkRepository.observeImageFavorites().first().filter { it.id in selection.ids }
                var failures = 0
                images.forEachIndexed { index, favorite ->
                    setExportProgress("正在导出 ${index + 1} / ${images.size}")
                    try {
                        saveImage(favorite)
                        savedIds += favorite.id
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failures++
                    }
                }
                message = when {
                    images.isEmpty() -> "所选图片已不在收藏中"
                    failures == 0 -> "已保存 ${savedIds.size} 张图片到系统相册"
                    else -> "已保存 ${savedIds.size} 张，$failures 张导出失败"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "无法导出所选图片"
            } finally {
                controls.update {
                    val remaining = it.selection.ids - savedIds
                    it.copy(
                        selection = ImageFavoritesSelection(active = remaining.isNotEmpty(), ids = remaining),
                        message = message,
                    )
                }
            }
        }
    }

    private fun setExportProgress(text: String) = controls.update {
        it.copy(selection = it.selection.copy(exportProgress = text), message = null)
    }

    fun deleteImageFavorite(id: String) {
        viewModelScope.launch(dispatchers.io) {
            bookmarkRepository.deleteImageFavorite(id)
            controls.update { it.copy(selection = it.selection.copy(ids = it.selection.ids - id), message = "已取消单图收藏") }
        }
    }

    fun deleteSelected() {
        val ids = controls.value.selection.ids
        if (ids.isEmpty() || controls.value.selection.exportProgress != null) return
        viewModelScope.launch(dispatchers.io) {
            var removed = 0
            ids.forEach { id ->
                libraryActionResult { bookmarkRepository.deleteImageFavorite(id) }
                    .onSuccess { removed += 1 }
            }
            controls.update {
                it.copy(
                    selection = ImageFavoritesSelection(),
                    message = "已取消收藏 $removed 张单图",
                )
            }
        }
    }

    fun clearVisibleScope() {
        val visibleIds = uiState.value.items.map(ImageFavorite::id)
        if (visibleIds.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var removed = 0
            visibleIds.forEach { id ->
                libraryActionResult { bookmarkRepository.deleteImageFavorite(id) }
                    .onSuccess { removed += 1 }
            }
            controls.update {
                it.copy(
                    selection = ImageFavoritesSelection(),
                    message = "已清空当前筛选范围内的 $removed 张单图收藏",
                )
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch(dispatchers.io) {
            libraryActionResult { bookmarkRepository.clearImageFavorites() }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "清空单图收藏失败，请重试") }
                return@launch
            }
            controls.update { it.copy(selection = ImageFavoritesSelection(), message = "已清空当前可见的单图收藏") }
        }
    }

    fun showMessage(message: String) = controls.update { it.copy(message = message) }

    fun clearMessage() = controls.update { it.copy(message = null) }
}

internal data class ImageFavoritesControls(
    val searchQuery: String = "",
    val siteFilter: SiteId? = null,
    val grouping: ImageFavoritesGrouping = ImageFavoritesGrouping.SITE,
    val tagFilter: String? = null,
    val selection: ImageFavoritesSelection = ImageFavoritesSelection(),
    val message: String? = null,
)

internal val ImageFavorite.workKey: String get() = "${siteId.value}:$mediaId"

internal fun TagRef.toImageFavoriteTag(): ImageFavoriteTag? {
    val (embeddedNamespace, bareSlug) = TagDictionary.splitNamespace(slug)
    val normalizedSlug = TagDictionary.normalizeBareSlug(bareSlug)
    if (normalizedSlug.isBlank()) return null
    val tagNamespace = namespace.trim().ifBlank { embeddedNamespace }.lowercase(Locale.ROOT)
    return ImageFavoriteTag(
        key = "$tagNamespace:$normalizedSlug",
        label = label.ifBlank { bareSlug },
        namespace = tagNamespace,
    )
}

internal fun groupImageFavorites(
    images: List<ImageFavorite>,
    grouping: ImageFavoritesGrouping,
): Map<String, List<ImageFavorite>> = when (grouping) {
    ImageFavoritesGrouping.SITE -> images.groupBy { it.siteId.value }
    ImageFavoritesGrouping.WORK -> images.groupBy(ImageFavorite::workKey)
}
