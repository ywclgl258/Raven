package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.SiteId

/**
 * Immutable event sink for the image-favorites screen, built once in [ImageFavoritesScreen] so
 * child composables never receive the ViewModel.
 */
@Stable
internal class ImageFavoritesScreenActions(
    val updateSearchQuery: (String) -> Unit,
    val selectSiteFilter: (SiteId?) -> Unit,
    val selectGrouping: (ImageFavoritesGrouping) -> Unit,
    val selectTag: (ImageFavoriteTag?) -> Unit,
    val enterSelection: () -> Unit,
    val exitSelection: () -> Unit,
    val toggleSelection: (String) -> Unit,
    val selectAllVisible: () -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val deleteImageFavorite: (String) -> Unit,
    val deleteSelected: () -> Unit,
    val clearVisibleScope: () -> Unit,
    val clearAll: () -> Unit,
    val clearMessage: () -> Unit,
)

/** Builds the immutable action sink for [ImageFavoritesScreen]; call inside `remember`. */
internal fun imageFavoritesScreenActions(viewModel: ImageFavoritesViewModel): ImageFavoritesScreenActions =
    ImageFavoritesScreenActions(
        updateSearchQuery = viewModel::updateSearchQuery,
        selectSiteFilter = viewModel::selectSiteFilter,
        selectGrouping = viewModel::selectGrouping,
        selectTag = viewModel::selectTag,
        enterSelection = viewModel::enterSelection,
        exitSelection = viewModel::exitSelection,
        toggleSelection = viewModel::toggleSelection,
        selectAllVisible = viewModel::selectAllVisible,
        selectRange = viewModel::selectRange,
        deleteImageFavorite = viewModel::deleteImageFavorite,
        deleteSelected = viewModel::deleteSelected,
        clearVisibleScope = viewModel::clearVisibleScope,
        clearAll = viewModel::clearAll,
        clearMessage = viewModel::clearMessage,
    )
