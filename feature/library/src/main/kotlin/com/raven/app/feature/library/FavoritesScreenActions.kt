package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId

/** 搜索、分组模式与折叠分区。 */
@Stable
internal class FavoritesFilterActions(
    val updateSearchQuery: (String) -> Unit,
    val selectGroupMode: (FavoriteGroupMode) -> Unit,
    val toggleSection: (String) -> Unit,
    val resetFilters: () -> Unit = {},
)

/** 多选模式与批量选择。 */
@Stable
internal class FavoritesSelectionActions(
    val toggleSelectionMode: () -> Unit,
    val toggleSelectItem: (FavoriteItem) -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
)

/** 单条收藏的移除、批量移除与加入片单。 */
@Stable
internal class FavoritesItemActions(
    val removeFavorite: (FavoriteItem) -> Unit,
    val removeSelected: () -> Unit,
    val clearSiteFavorites: (SiteId) -> Unit,
    val addFavoritesToShelf: (String, List<FavoriteItem>) -> Unit,
    val createShelfAndAddFavorites: (String, List<FavoriteItem>) -> Unit,
)

/** 收藏夹分组的增删改与排序。 */
@Stable
internal class FavoritesFolderActions(
    val createFolder: (String) -> Unit,
    val renameFolder: (String, String) -> Unit,
    val deleteFolder: (String) -> Unit,
    val reorderFolders: (List<String>) -> Unit,
    val setFoldersForItems: (List<FavoriteItem>, Set<String>) -> Unit,
)

/** 作者与标签的本地译名覆盖。 */
@Stable
internal class FavoritesMetadataActions(
    val setAuthorOverride: (FavoriteItem, String) -> Unit,
    val setTagOverride: (FavoriteItem, List<String>) -> Unit,
)

/**
 * Immutable event sink for the favorites screen, built once in [FavoritesScreen] so child
 * composables receive lambdas instead of the ViewModel.
 */
@Stable
internal class FavoritesScreenActions(
    val filters: FavoritesFilterActions,
    val selection: FavoritesSelectionActions,
    val item: FavoritesItemActions,
    val folders: FavoritesFolderActions,
    val metadata: FavoritesMetadataActions,
)

/** Builds the immutable action sink for [FavoritesScreen]; call inside `remember`. */
internal fun favoritesScreenActions(viewModel: FavoritesViewModel): FavoritesScreenActions =
    FavoritesScreenActions(
        filters = FavoritesFilterActions(
            updateSearchQuery = viewModel::updateSearchQuery,
            selectGroupMode = viewModel::selectGroupMode,
            toggleSection = viewModel::toggleSection,
            resetFilters = viewModel::resetFilters,
        ),
        selection = FavoritesSelectionActions(
            toggleSelectionMode = { viewModel.toggleSelectionMode() },
            toggleSelectItem = viewModel::toggleSelectItem,
            selectRange = viewModel::selectRange,
            selectAllVisible = viewModel::selectAllVisible,
            clearSelection = viewModel::clearSelection,
        ),
        item = FavoritesItemActions(
            removeFavorite = viewModel::removeFavorite,
            removeSelected = viewModel::removeSelected,
            clearSiteFavorites = viewModel::clearSiteFavorites,
            addFavoritesToShelf = viewModel::addFavoritesToShelf,
            createShelfAndAddFavorites = viewModel::createShelfAndAddFavorites,
        ),
        folders = FavoritesFolderActions(
            createFolder = viewModel::createFolder,
            renameFolder = viewModel::renameFolder,
            deleteFolder = viewModel::deleteFolder,
            reorderFolders = viewModel::reorderFolders,
            setFoldersForItems = viewModel::setFoldersForItems,
        ),
        metadata = FavoritesMetadataActions(
            setAuthorOverride = viewModel::setAuthorOverride,
            setTagOverride = viewModel::setTagOverride,
        ),
    )
