package com.raven.app.feature.library

import android.net.Uri
import androidx.compose.runtime.Stable
import com.raven.app.core.model.LocalMediaMetadata

/**
 * Immutable event sink for the local library screen, built once in [LocalLibraryScreen] so child
 * composables never receive the ViewModel.
 */
@Stable
internal class LocalLibraryActions(
    val updateSearchQuery: (String) -> Unit,
    val selectKindFilter: (LocalLibraryKindFilter) -> Unit,
    val selectSort: (LocalLibrarySort) -> Unit,
    val toggleSelectionMode: () -> Unit,
    val toggleSelectBook: (String) -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
    val removeBook: (String) -> Unit,
    val removeSelectedBooks: () -> Unit,
    val addSelectedToShelf: (String) -> Unit,
    val createShelfAndAddSelected: (String) -> Unit,
    val saveMetadata: (LocalMediaMetadata, () -> Unit) -> Unit,
    val clearMessage: () -> Unit,
    val clearImportStatus: () -> Unit,
    val importArchive: (Uri) -> Unit,
    val importDirectory: (Uri) -> Unit,
    val importVideo: (Uri) -> Unit,
    val importNovel: (Uri) -> Unit,
    val cancelImport: () -> Unit,
    val retryImport: () -> Unit,
)

/** Builds the immutable action sink for [LocalLibraryScreen]; call inside `remember`. */
internal fun localLibraryActions(viewModel: LocalLibraryViewModel): LocalLibraryActions =
    LocalLibraryActions(
        updateSearchQuery = viewModel::updateSearchQuery,
        selectKindFilter = viewModel::selectKindFilter,
        selectSort = viewModel::selectSort,
        toggleSelectionMode = { viewModel.toggleSelectionMode() },
        toggleSelectBook = viewModel::toggleSelectBook,
        selectRange = viewModel::selectRange,
        selectAllVisible = viewModel::selectAllVisible,
        clearSelection = viewModel::clearSelection,
        removeBook = viewModel::removeBook,
        removeSelectedBooks = viewModel::removeSelectedBooks,
        addSelectedToShelf = viewModel::addSelectedToShelf,
        createShelfAndAddSelected = viewModel::createShelfAndAddSelected,
        saveMetadata = viewModel::saveMetadata,
        clearMessage = viewModel::clearMessage,
        clearImportStatus = viewModel::clearImportStatus,
        importArchive = viewModel::importArchive,
        importDirectory = viewModel::importDirectory,
        importVideo = viewModel::importVideo,
        importNovel = viewModel::importNovel,
        cancelImport = viewModel::cancelImport,
        retryImport = viewModel::retryImport,
    )
