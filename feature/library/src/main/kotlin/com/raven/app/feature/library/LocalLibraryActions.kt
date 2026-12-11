package com.raven.app.feature.library

import android.net.Uri
import androidx.compose.runtime.Stable
import com.raven.app.core.model.LocalMediaMetadata

/** 搜索、类型筛选与排序。 */
@Stable
internal class LocalLibraryFilterActions(
    val updateSearchQuery: (String) -> Unit,
    val selectKindFilter: (LocalLibraryKindFilter) -> Unit,
    val selectSort: (LocalLibrarySort) -> Unit,
)

/** 多选模式与批量选择。 */
@Stable
internal class LocalLibrarySelectionActions(
    val toggleSelectionMode: () -> Unit,
    val toggleSelectBook: (String) -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
)

/** 条目删除、加入片单与元数据保存。 */
@Stable
internal class LocalLibraryItemActions(
    val removeBook: (String) -> Unit,
    val removeSelectedBooks: () -> Unit,
    val addSelectedToShelf: (String) -> Unit,
    val createShelfAndAddSelected: (String) -> Unit,
    val saveMetadata: (LocalMediaMetadata, () -> Unit) -> Unit,
)

/** 本地导入流程与提示。 */
@Stable
internal class LocalLibraryImportActions(
    val clearMessage: () -> Unit,
    val clearImportStatus: () -> Unit,
    val importArchive: (Uri) -> Unit,
    val importDirectory: (Uri) -> Unit,
    val importVideo: (Uri) -> Unit,
    val importNovel: (Uri) -> Unit,
    val cancelImport: () -> Unit,
    val retryImport: () -> Unit,
)

/**
 * Immutable event sink for the local library screen, built once in [LocalLibraryScreen] so child
 * composables never receive the ViewModel.
 */
@Stable
internal class LocalLibraryActions(
    val filters: LocalLibraryFilterActions,
    val selection: LocalLibrarySelectionActions,
    val item: LocalLibraryItemActions,
    val imports: LocalLibraryImportActions,
)

/** Builds the immutable action sink for [LocalLibraryScreen]; call inside `remember`. */
internal fun localLibraryActions(viewModel: LocalLibraryViewModel): LocalLibraryActions =
    LocalLibraryActions(
        filters = LocalLibraryFilterActions(
            updateSearchQuery = viewModel::updateSearchQuery,
            selectKindFilter = viewModel::selectKindFilter,
            selectSort = viewModel::selectSort,
        ),
        selection = LocalLibrarySelectionActions(
            toggleSelectionMode = { viewModel.toggleSelectionMode() },
            toggleSelectBook = viewModel::toggleSelectBook,
            selectRange = viewModel::selectRange,
            selectAllVisible = viewModel::selectAllVisible,
            clearSelection = viewModel::clearSelection,
        ),
        item = LocalLibraryItemActions(
            removeBook = viewModel::removeBook,
            removeSelectedBooks = viewModel::removeSelectedBooks,
            addSelectedToShelf = viewModel::addSelectedToShelf,
            createShelfAndAddSelected = viewModel::createShelfAndAddSelected,
            saveMetadata = viewModel::saveMetadata,
        ),
        imports = LocalLibraryImportActions(
            clearMessage = viewModel::clearMessage,
            clearImportStatus = viewModel::clearImportStatus,
            importArchive = viewModel::importArchive,
            importDirectory = viewModel::importDirectory,
            importVideo = viewModel::importVideo,
            importNovel = viewModel::importNovel,
            cancelImport = viewModel::cancelImport,
            retryImport = viewModel::retryImport,
        ),
    )
