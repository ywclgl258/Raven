package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.SiteId

/** 搜索、站点、分组与标签筛选。 */
@Stable
internal class ImageFavoritesFilterActions(
    val updateSearchQuery: (String) -> Unit,
    val selectSiteFilter: (SiteId?) -> Unit,
    val selectGrouping: (ImageFavoritesGrouping) -> Unit,
    val selectTag: (ImageFavoriteTag?) -> Unit,
)

/** 多选模式与批量选择。 */
@Stable
internal class ImageFavoritesSelectionActions(
    val enterSelection: () -> Unit,
    val exitSelection: () -> Unit,
    val toggleSelection: (String) -> Unit,
    val selectAllVisible: () -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val deleteSelected: () -> Unit,
)

/** 单条收藏删除与范围清理。 */
@Stable
internal class ImageFavoritesItemActions(
    val deleteImageFavorite: (String) -> Unit,
    val clearVisibleScope: () -> Unit,
    val clearAll: () -> Unit,
    val clearMessage: () -> Unit,
)

/**
 * Immutable event sink for the image-favorites screen, built once in [ImageFavoritesScreen] so
 * child composables never receive the ViewModel.
 */
@Stable
internal class ImageFavoritesScreenActions(
    val filters: ImageFavoritesFilterActions,
    val selection: ImageFavoritesSelectionActions,
    val items: ImageFavoritesItemActions,
)

/** Builds the immutable action sink for [ImageFavoritesScreen]; call inside `remember`. */
internal fun imageFavoritesScreenActions(viewModel: ImageFavoritesViewModel): ImageFavoritesScreenActions =
    ImageFavoritesScreenActions(
        filters = ImageFavoritesFilterActions(
            updateSearchQuery = viewModel::updateSearchQuery,
            selectSiteFilter = viewModel::selectSiteFilter,
            selectGrouping = viewModel::selectGrouping,
            selectTag = viewModel::selectTag,
        ),
        selection = ImageFavoritesSelectionActions(
            enterSelection = viewModel::enterSelection,
            exitSelection = viewModel::exitSelection,
            toggleSelection = viewModel::toggleSelection,
            selectAllVisible = viewModel::selectAllVisible,
            selectRange = viewModel::selectRange,
            deleteSelected = viewModel::deleteSelected,
        ),
        items = ImageFavoritesItemActions(
            deleteImageFavorite = viewModel::deleteImageFavorite,
            clearVisibleScope = viewModel::clearVisibleScope,
            clearAll = viewModel::clearAll,
            clearMessage = viewModel::clearMessage,
        ),
    )
