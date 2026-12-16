package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.SiteId

/** 搜索、标签与筛选面板。 */
@Stable
internal class DownloadsFilterActions(
    val updateSearchQuery: (String) -> Unit,
    val toggleFiltersExpanded: () -> Unit,
    val selectTab: (DownloadStatusTab) -> Unit,
    val selectKindFilter: (DownloadKindFilter) -> Unit,
    val selectSiteFilter: (SiteId?) -> Unit,
    val selectGroupFilter: (String?) -> Unit,
    val toggleTag: (String) -> Unit,
    val selectTagNamespace: (String?) -> Unit,
    val toggleTagMatchAll: () -> Unit,
    val clearTagFilters: () -> Unit,
    val resetExtraFilters: () -> Unit,
)

/** 排序、分组模式与折叠分区。 */
@Stable
internal class DownloadsViewActions(
    val selectSort: (DownloadSort) -> Unit,
    val selectGroupMode: (DownloadGroupMode) -> Unit,
    val toggleSection: (String) -> Unit,
)

/** 多选模式与批量选择。 */
@Stable
internal class DownloadsSelectionActions(
    val toggleSelectionMode: () -> Unit,
    val enterSelection: (String) -> Unit,
    val toggleSelection: (String) -> Unit,
    val selectRange: (Collection<String>) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
)

/** 单条下载的播放、暂停、优先级与删除。 */
@Stable
internal class DownloadsItemActions(
    val openPrimary: (DownloadItem) -> Unit,
    val pause: (String) -> Unit,
    val resume: (String) -> Unit,
    val retry: (String) -> Unit,
    val prioritize: (String) -> Unit,
    val movePriority: (String, Int) -> Unit,
    val cancelQueued: (DownloadItem) -> Unit,
    val togglePinnedKeep: (DownloadItem) -> Unit,
    val delete: (DownloadItem) -> Unit,
    val inspectIntegrity: (DownloadItem) -> Unit,
    val repairGallery: (DownloadItem) -> Unit,
    val dismissIntegritySheet: () -> Unit,
)

/** 超分与元数据编辑。 */
@Stable
internal class DownloadsToolActions(
    val startUpscale: (List<DownloadItem>) -> Unit,
    val cancelUpscale: () -> Unit,
    val openMetadataEditor: (DownloadItem) -> Unit,
    val saveMetadata: (String, String) -> Unit,
    val dismissMetadataEditor: () -> Unit,
)

/** 批量暂停、恢复与失败重试。 */
@Stable
internal class DownloadsBulkActions(
    val syncFromDisk: () -> Unit,
    val pauseAll: () -> Unit,
    val resumeAll: () -> Unit,
    val retryAllFailed: () -> Unit,
    val batchPauseSelected: () -> Unit = {},
    val batchResumeSelected: () -> Unit = {},
    val batchRetrySelected: () -> Unit = {},
    val cancelBatchEnqueue: () -> Unit,
    val dismissBatchErrors: () -> Unit,
    val openStorageHealth: () -> Unit = {},
)

/** 分组管理与批量分组。 */
@Stable
internal class DownloadsGroupingActions(
    val createGroup: (String, Set<String>) -> Unit,
    val renameGroup: (String, String) -> Unit,
    val clearGroup: (String) -> Unit,
    val setGroup: (String, String) -> Unit,
    val batchSetGroup: (String) -> Unit,
    val batchSetPinnedKeep: (Boolean) -> Unit,
    val batchDeleteSelected: (Boolean) -> Unit,
    val deleteCompletedDownloads: (Boolean) -> Unit,
)

/**
 * Immutable event sink for the downloads screen. Built once in [DownloadsScreen] from the
 * ViewModel and threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class DownloadsScreenActions(
    val filters: DownloadsFilterActions,
    val view: DownloadsViewActions,
    val selection: DownloadsSelectionActions,
    val item: DownloadsItemActions,
    val tools: DownloadsToolActions,
    val batch: DownloadsBulkActions,
    val groups: DownloadsGroupingActions,
)

/** Builds the immutable action sink for [DownloadsScreen]; call inside `remember`. */
internal fun downloadsScreenActions(
    viewModel: DownloadsViewModel,
    navigator: LibraryNavigator,
): DownloadsScreenActions = DownloadsScreenActions(
    filters = DownloadsFilterActions(
        updateSearchQuery = viewModel::updateSearchQuery,
        toggleFiltersExpanded = viewModel::toggleFiltersExpanded,
        selectTab = viewModel::selectTab,
        selectKindFilter = viewModel::selectKindFilter,
        selectSiteFilter = viewModel::selectSiteFilter,
        selectGroupFilter = viewModel::selectGroupFilter,
        toggleTag = viewModel::toggleTag,
        selectTagNamespace = viewModel::selectTagNamespace,
        toggleTagMatchAll = viewModel::toggleTagMatchAll,
        clearTagFilters = viewModel::clearTagFilters,
        resetExtraFilters = viewModel::resetExtraFilters,
    ),
    view = DownloadsViewActions(
        selectSort = viewModel::selectSort,
        selectGroupMode = viewModel::selectGroupMode,
        toggleSection = viewModel::toggleSection,
    ),
    selection = DownloadsSelectionActions(
        toggleSelectionMode = { viewModel.toggleSelectionMode() },
        enterSelection = viewModel::enterSelection,
        toggleSelection = viewModel::toggleSelection,
        selectRange = viewModel::selectRange,
        selectAllVisible = viewModel::selectAllVisible,
        clearSelection = viewModel::clearSelection,
    ),
    item = DownloadsItemActions(
        openPrimary = { item ->
            handleDownloadPrimaryAction(navigator, item, viewModel::pause, viewModel::resume, viewModel::retry)
        },
        pause = viewModel::pause,
        resume = viewModel::resume,
        retry = viewModel::retry,
        prioritize = viewModel::prioritize,
        movePriority = viewModel::movePriority,
        cancelQueued = viewModel::cancelQueued,
        togglePinnedKeep = viewModel::togglePinnedKeep,
        delete = viewModel::delete,
        inspectIntegrity = viewModel::inspectIntegrity,
        repairGallery = viewModel::repairGallery,
        dismissIntegritySheet = viewModel::dismissIntegritySheet,
    ),
    tools = DownloadsToolActions(
        startUpscale = viewModel::startUpscale,
        cancelUpscale = viewModel::cancelUpscale,
        openMetadataEditor = viewModel::openMetadataEditor,
        saveMetadata = viewModel::saveMetadata,
        dismissMetadataEditor = viewModel::dismissMetadataEditor,
    ),
    batch = DownloadsBulkActions(
        syncFromDisk = viewModel::syncFromDisk,
        pauseAll = viewModel::pauseAll,
        resumeAll = viewModel::resumeAll,
        retryAllFailed = viewModel::retryAllFailed,
        batchPauseSelected = viewModel::batchPauseSelected,
        batchResumeSelected = viewModel::batchResumeSelected,
        batchRetrySelected = viewModel::batchRetrySelected,
        cancelBatchEnqueue = viewModel::cancelBatchEnqueue,
        dismissBatchErrors = viewModel::dismissBatchErrors,
        openStorageHealth = navigator::openStorageHealth,
    ),
    groups = DownloadsGroupingActions(
        createGroup = viewModel::createGroup,
        renameGroup = viewModel::renameGroup,
        clearGroup = viewModel::clearGroup,
        setGroup = viewModel::setGroup,
        batchSetGroup = viewModel::batchSetGroup,
        batchSetPinnedKeep = viewModel::batchSetPinnedKeep,
        batchDeleteSelected = viewModel::batchDeleteSelected,
        deleteCompletedDownloads = viewModel::deleteCompletedDownloads,
    ),
)
