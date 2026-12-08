package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId

/**
 * Immutable event sink for the favorites screen, built once in [FavoritesScreen] so child
 * composables receive lambdas instead of the ViewModel.
 */
@Stable
internal class FavoritesScreenActions(
    val updateSearchQuery: (String) -> Unit,
    val selectGroupMode: (FavoriteGroupMode) -> Unit,
    val toggleSection: (String) -> Unit,
    val toggleSelectionMode: () -> Unit,
    val toggleSelectItem: (FavoriteItem) -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
    val removeFavorite: (FavoriteItem) -> Unit,
    val removeSelected: () -> Unit,
    val clearSiteFavorites: (SiteId) -> Unit,
    val addFavoritesToShelf: (String, List<FavoriteItem>) -> Unit,
    val createShelfAndAddFavorites: (String, List<FavoriteItem>) -> Unit,
    val createFolder: (String) -> Unit,
    val renameFolder: (String, String) -> Unit,
    val deleteFolder: (String) -> Unit,
    val reorderFolders: (List<String>) -> Unit,
    val setFoldersForItems: (List<FavoriteItem>, Set<String>) -> Unit,
    val setAuthorOverride: (FavoriteItem, String) -> Unit,
    val setTagOverride: (FavoriteItem, List<String>) -> Unit,
)

/** Builds the immutable action sink for [FavoritesScreen]; call inside `remember`. */
internal fun favoritesScreenActions(viewModel: FavoritesViewModel): FavoritesScreenActions =
    FavoritesScreenActions(
        updateSearchQuery = viewModel::updateSearchQuery,
        selectGroupMode = viewModel::selectGroupMode,
        toggleSection = viewModel::toggleSection,
        toggleSelectionMode = { viewModel.toggleSelectionMode() },
        toggleSelectItem = viewModel::toggleSelectItem,
        selectRange = viewModel::selectRange,
        selectAllVisible = viewModel::selectAllVisible,
        clearSelection = viewModel::clearSelection,
        removeFavorite = viewModel::removeFavorite,
        removeSelected = viewModel::removeSelected,
        clearSiteFavorites = viewModel::clearSiteFavorites,
        addFavoritesToShelf = viewModel::addFavoritesToShelf,
        createShelfAndAddFavorites = viewModel::createShelfAndAddFavorites,
        createFolder = viewModel::createFolder,
        renameFolder = viewModel::renameFolder,
        deleteFolder = viewModel::deleteFolder,
        reorderFolders = viewModel::reorderFolders,
        setFoldersForItems = viewModel::setFoldersForItems,
        setAuthorOverride = viewModel::setAuthorOverride,
        setTagOverride = viewModel::setTagOverride,
    )
