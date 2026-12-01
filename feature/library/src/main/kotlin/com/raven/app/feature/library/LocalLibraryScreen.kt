package com.raven.app.feature.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

enum class LocalLibraryKindFilter(val label: String, val kind: MediaKind?) {
    ALL("全部", null),
    COMIC("漫画 / 图集", MediaKind.COMIC),
    VIDEO("视频", MediaKind.VIDEO),
}

enum class LocalLibrarySort(val label: String) {
    RECENT("最新导入"),
    TITLE("标题 A-Z"),
    SIZE("体积最大"),
}

data class LocalLibraryUiState(
    val searchQuery: String = "",
    val kindFilter: LocalLibraryKindFilter = LocalLibraryKindFilter.ALL,
    val sort: LocalLibrarySort = LocalLibrarySort.RECENT,
    val totalCount: Int = 0,
    val totalBytes: Long = 0L,
    val availableBytes: Long? = null,
    val books: List<LocalBook> = emptyList(),
    val mediaItems: Map<String, MediaItem> = emptyMap(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val importState: LocalImportState = LocalImportState(),
    val message: String? = null,
)

private data class LocalLibraryControls(
    val searchQuery: String = "",
    val kindFilter: LocalLibraryKindFilter = LocalLibraryKindFilter.ALL,
    val sort: LocalLibrarySort = LocalLibrarySort.RECENT,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val importState: LocalImportState = LocalImportState(),
    val availableBytes: Long? = null,
    val message: String? = null,
)

class LocalLibraryViewModel(
    private val localLibraryImporter: LocalLibraryImporter,
    private val shelfRepository: ShelfRepository,
    private val historyRepository: HistoryRepository,
    private val dispatchers: AppDispatchers,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val favoriteRepository: FavoriteRepository? = null,
    private val bookmarkRepository: BookmarkRepository? = null,
) : ViewModel() {

    private val controls = MutableStateFlow(LocalLibraryControls())

    init {
        refreshStorageInfo()
        viewModelScope.launch(dispatchers.io) {
            runCatching { localLibraryImporter.refreshBooksSnapshot() }
        }
    }

    val uiState: StateFlow<LocalLibraryUiState> = combine(
        localLibraryImporter.books.filterLibraryMedia(privateLibrary, { SiteId.LOCAL }, { it.id }),
        shelfRepository.observeShelvesWithSummary(),
        controls,
    ) { allBooks, shelves, ctrl ->
        val query = ctrl.searchQuery.trim().lowercase()
        val filtered = allBooks.filter { book ->
            val meta = book.metadata
            val matchesQuery = query.isEmpty() ||
                book.title.lowercase().contains(query) ||
                meta?.title?.lowercase()?.contains(query) == true ||
                meta?.author?.lowercase()?.contains(query) == true ||
                meta?.series?.lowercase()?.contains(query) == true ||
                meta?.tags?.any { it.lowercase().contains(query) } == true
            val matchesKind = when (ctrl.kindFilter) {
                LocalLibraryKindFilter.ALL -> true
                LocalLibraryKindFilter.COMIC -> book.kind != MediaKind.VIDEO
                LocalLibraryKindFilter.VIDEO -> book.kind == MediaKind.VIDEO
            }
            matchesQuery && matchesKind
        }
        val sorted = when (ctrl.sort) {
            LocalLibrarySort.RECENT -> filtered.sortedByDescending { it.importedAt }
            LocalLibrarySort.TITLE -> filtered.sortedWith { a, b ->
                NaturalSortComparator.compare(a.title, b.title)
            }
            LocalLibrarySort.SIZE -> filtered.sortedByDescending { it.bytes }
        }
        val mediaMap = sorted.associate { book -> book.id to localLibraryImporter.toMediaItem(book) }
        val validIds = sorted.mapTo(mutableSetOf()) { it.id }

        LocalLibraryUiState(
            searchQuery = ctrl.searchQuery,
            kindFilter = ctrl.kindFilter,
            sort = ctrl.sort,
            totalCount = allBooks.size,
            totalBytes = allBooks.sumOf { it.bytes },
            availableBytes = ctrl.availableBytes,
            books = sorted,
            mediaItems = mediaMap,
            shelves = shelves,
            selectionMode = ctrl.selectionMode,
            selectedIds = ctrl.selectedIds.intersect(validIds),
            importState = ctrl.importState,
            message = ctrl.message,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LocalLibraryUiState(),
    )

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun selectKindFilter(filter: LocalLibraryKindFilter) {
        controls.update { it.copy(kindFilter = filter) }
    }

    fun selectSort(sort: LocalLibrarySort) {
        controls.update { it.copy(sort = sort) }
    }

    fun toggleSelectionMode(enabled: Boolean = !controls.value.selectionMode) {
        controls.update {
            it.copy(
                selectionMode = enabled,
                selectedIds = if (enabled) it.selectedIds else emptySet(),
            )
        }
    }

    fun toggleSelectBook(bookId: String) {
        controls.update { current ->
            val next = if (bookId in current.selectedIds) {
                current.selectedIds - bookId
            } else {
                current.selectedIds + bookId
            }
            current.copy(selectionMode = true, selectedIds = next)
        }
    }

    fun selectRange(ids: Collection<String>) {
        if (ids.isEmpty()) return
        controls.update { current ->
            current.copy(
                selectionMode = true,
                selectedIds = current.selectedIds + ids,
            )
        }
    }

    fun selectAllVisible() {
        val visibleIds = uiState.value.books.mapTo(linkedSetOf()) { it.id }
        controls.update { it.copy(selectionMode = true, selectedIds = visibleIds) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    fun importArchive(uri: Uri) = runImport("正在导入 CBZ / ZIP 压缩包…") {
        localLibraryImporter.importArchive(uri) { progress ->
            controls.update { it.copy(importState = it.importState.copy(progressMessage = progress)) }
        }
    }

    fun importDirectory(treeUri: Uri) = runImport("正在扫描图片目录…") {
        localLibraryImporter.importDirectory(treeUri) { progress ->
            controls.update { it.copy(importState = it.importState.copy(progressMessage = progress)) }
        }
    }

    fun importVideo(uri: Uri) = runImport("正在导入本地视频…") {
        localLibraryImporter.importVideo(uri) { progress ->
            controls.update { it.copy(importState = it.importState.copy(progressMessage = progress)) }
        }
    }

    fun removeBook(bookId: String) {
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                deleteLocalBookCompletely(
                    bookId = bookId,
                    localLibraryImporter = localLibraryImporter,
                    shelfRepository = shelfRepository,
                    historyRepository = historyRepository,
                    favoriteRepository = favoriteRepository,
                    bookmarkRepository = bookmarkRepository,
                )
            }.onSuccess {
                controls.update { it.copy(message = "已删除本地内容，并清理关联片单、收藏、书签与历史记录") }
                refreshStorageInfo()
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "删除失败") }
            }
        }
    }

    fun removeSelectedBooks() {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            var removed = 0
            var failed = 0
            for (id in ids) {
                runCatching {
                    deleteLocalBookCompletely(
                        bookId = id,
                        localLibraryImporter = localLibraryImporter,
                        shelfRepository = shelfRepository,
                        historyRepository = historyRepository,
                        favoriteRepository = favoriteRepository,
                        bookmarkRepository = bookmarkRepository,
                    )
                }.onSuccess { removed += 1 }
                    .onFailure { failed += 1 }
            }
            val message = when {
                failed == 0 -> "已删除 $removed 项本地内容，并清理关联片单、收藏、书签与历史记录"
                removed == 0 -> "$failed 项本地内容删除失败，请重试"
                else -> "已删除 $removed 项本地内容，$failed 项删除失败"
            }
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = message,
                )
            }
            refreshStorageInfo()
        }
    }

    fun addSelectedToShelf(shelfId: String) {
        val snapshot = uiState.value
        val selectedMedia = snapshot.books
            .filter { it.id in snapshot.selectedIds }
            .mapNotNull { snapshot.mediaItems[it.id] }
        if (selectedMedia.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val added = shelfRepository.addItems(
                shelfId = shelfId,
                items = selectedMedia.map { it.toLibraryShelfItem(shelfId) },
            )
            controls.update {
                it.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    message = if (added > 0) "已将 $added 项本地内容加入片单" else "所选内容已在目标片单中",
                )
            }
        }
    }

    fun createShelfAndAddSelected(shelfName: String) {
        val snapshot = uiState.value
        val selectedMedia = snapshot.books
            .filter { it.id in snapshot.selectedIds }
            .mapNotNull { snapshot.mediaItems[it.id] }
        if (selectedMedia.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            runCatching {
                val created = shelfRepository.createShelf(name = shelfName)
                val added = shelfRepository.addItems(
                    shelfId = created.id,
                    items = selectedMedia.map { it.toLibraryShelfItem(created.id) },
                )
                created.name to added
            }.onSuccess { (name, added) ->
                controls.update {
                    it.copy(
                        selectionMode = false,
                        selectedIds = emptySet(),
                        message = "已创建「$name」并加入 $added 项内容",
                    )
                }
            }.onFailure { error ->
                controls.update { it.copy(message = error.message ?: "创建片单失败") }
            }
        }
    }

    fun saveMetadata(value: LocalMediaMetadata, onSaved: () -> Unit) {
        viewModelScope.launch {
            try {
                localLibraryImporter.updateMetadata(value)
                controls.update { it.copy(message = "已保存元数据") }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                controls.update { it.copy(message = "保存元数据失败") }
            }
        }
    }

    fun clearMessage() {
        controls.update { it.copy(message = null) }
    }

    fun clearImportStatus() {
        controls.update { it.copy(importState = it.importState.copy(lastMessage = null, isError = false)) }
    }

    private fun refreshStorageInfo() {
        viewModelScope.launch(dispatchers.io) {
            val usableBytes = runCatching { localLibraryImporter.libraryRoot.usableSpace }.getOrNull()
            controls.update { it.copy(availableBytes = usableBytes) }
        }
    }

    private var importJob: Job? = null
    private var retryImportAction: (suspend () -> MediaItem)? = null

    private fun runImport(
        startMessage: String,
        action: suspend () -> MediaItem,
    ) {
        if (controls.value.importState.isImporting) return
        retryImportAction = action
        importJob = viewModelScope.launch(dispatchers.io) {
            controls.update {
                it.copy(
                    importState = LocalImportState(
                        isImporting = true,
                        progressMessage = startMessage,
                        canRetry = false,
                    ),
                )
            }
            try {
                val item = action()
                retryImportAction = null
                refreshStorageInfo()
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "已导入「${item.title}」",
                            isError = false,
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "已取消导入",
                            isError = false,
                            canRetry = retryImportAction != null,
                        ),
                    )
                }
                throw ce
            } catch (error: Throwable) {
                controls.update {
                    it.copy(
                        importState = LocalImportState(
                            isImporting = false,
                            lastMessage = "导入失败：${error.message ?: "请重试"}",
                            isError = true,
                            canRetry = retryImportAction != null,
                        ),
                    )
                }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
    }

    fun retryImport() {
        val action = retryImportAction ?: return
        runImport(startMessage = "正在重试导入…", action = action)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LocalLibraryScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    viewModel: LocalLibraryViewModel = koinViewModel(),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var removingBook by remember { mutableStateOf<LocalBook?>(null) }
    var bookActions by remember { mutableStateOf<LocalBook?>(null) }
    var editingBook by remember { mutableStateOf<LocalBook?>(null) }
    var showShelfPicker by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val gridState = rememberLazyStaggeredGridState()
    val scrollFraction by rememberRavenTopBarScrollFraction(gridState)
    val effectiveScrollSink = onScrollFractionChange ?: LocalLibraryHubScrollSink.current
    LaunchedEffect(embedded, scrollFraction, effectiveScrollSink) {
        if (embedded) {
            effectiveScrollSink?.invoke(scrollFraction)
        }
    }

    val archiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importArchive(uri)
    }
    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importDirectory(uri)
    }
    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importVideo(uri)
    }
    val launchArchivePicker = {
        archiveLauncher.launch(
            arrayOf(
                "application/zip",
                "application/x-cbz",
                "application/vnd.comicbook+zip",
                "application/octet-stream",
            ),
        )
    }

    val capacitySummary = buildString {
        append("${uiState.totalCount} 项 · 已用 ${RavenFormatters.formatByteSize(uiState.totalBytes)}")
        uiState.availableBytes?.let { available ->
            append(" · 可用 ${RavenFormatters.formatByteSize(available)}")
        }
    }

    if (!embedded) {
        val density = LocalDensity.current
        var topBarHeightPx by remember { mutableIntStateOf(0) }
        val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
        val gridTopPadding = if (topBarHeightPx > 0) {
            with(density) { topBarHeightPx.toDp() } + 8.dp
        } else {
            fallbackTopPadding
        }
        val topBarFrostedFraction = if (effectiveSearchExpanded) maxOf(scrollFraction, 1f) else scrollFraction

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(colors.canvas)
                .testTag("local_library_screen"),
        ) {
            LocalLibraryContents(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                gridState = gridState,
                contentTopPadding = gridTopPadding,
                launchArchivePicker = launchArchivePicker,
                launchFolderPicker = { folderLauncher.launch(null) },
                launchVideoPicker = { videoLauncher.launch(arrayOf("video/*")) },
                onBookActions = { bookActions = it },
                onAddToShelf = { showShelfPicker = true },
                onDeleteBatch = { showBatchDeleteConfirm = true },
                modifier = Modifier.fillMaxSize(),
            )

            LocalLibraryStandaloneTopBar(
                capacitySummary = capacitySummary,
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                frostedFraction = topBarFrostedFraction,
                collapseFraction = scrollFraction,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(colors.canvas)
                .testTag("local_library_screen"),
        ) {
            LocalLibraryEmbeddedHeader(
                capacitySummary = capacitySummary,
                uiState = uiState,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onSearchQueryChange = viewModel::updateSearchQuery,
                onToggleSelectionMode = viewModel::toggleSelectionMode,
            )

            LocalLibraryContents(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                gridState = gridState,
                contentTopPadding = 4.dp,
                launchArchivePicker = launchArchivePicker,
                launchFolderPicker = { folderLauncher.launch(null) },
                launchVideoPicker = { videoLauncher.launch(arrayOf("video/*")) },
                onBookActions = { bookActions = it },
                onAddToShelf = { showShelfPicker = true },
                onDeleteBatch = { showBatchDeleteConfirm = true },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }

    LocalLibraryBookDialogs(
        bookActions = bookActions,
        editingBook = editingBook,
        removingBook = removingBook,
        onBookActionsChange = { bookActions = it },
        onEditingBookChange = { editingBook = it },
        onRemovingBookChange = { removingBook = it },
        viewModel = viewModel,
    )

    LocalLibraryBatchDialogs(
        uiState = uiState,
        viewModel = viewModel,
        showBatchDeleteConfirm = showBatchDeleteConfirm,
        onDismissBatchDelete = { showBatchDeleteConfirm = false },
        showShelfPicker = showShelfPicker,
        onDismissShelfPicker = { showShelfPicker = false },
    )

}

@Composable
private fun LocalLibraryStandaloneTopBar(
    capacitySummary: String,
    uiState: LocalLibraryUiState,
    viewModel: LocalLibraryViewModel,
    navigator: LibraryNavigator,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    frostedFraction: Float,
    collapseFraction: Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenExpandableSearchTopBar(
        title = "本地库管理",
        subtitle = capacitySummary,
        searchQuery = uiState.searchQuery,
        onSearchQueryChange = viewModel::updateSearchQuery,
        searchExpanded = searchExpanded,
        onSearchExpandedChange = onSearchExpandedChange,
        searchPlaceholder = "搜索本地漫画或视频…",
        frostedFraction = frostedFraction,
        showBottomHairline = frostedFraction > 0.05f,
        collapseFraction = collapseFraction,
        ambientTint = colors.crimson,
        ambientGlowAlpha = 0.08f,
        navigationIcon = {
            IconButton(onClick = navigator::navigateBack) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            IconButton(
                onClick = viewModel::toggleSelectionMode,
                modifier = Modifier.testTag("local_library_multiselect_button"),
            ) {
                Icon(
                    imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = "批量管理",
                    tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
        },
        searchButtonTestTag = "local_library_search_button",
        modifier = modifier,
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LocalLibraryBookDialogs(
    bookActions: LocalBook?,
    editingBook: LocalBook?,
    removingBook: LocalBook?,
    onBookActionsChange: (LocalBook?) -> Unit,
    onEditingBookChange: (LocalBook?) -> Unit,
    onRemovingBookChange: (LocalBook?) -> Unit,
    viewModel: LocalLibraryViewModel,
) {
    bookActions?.let { book ->
        RavenBottomSheet(onDismissRequest = { onBookActionsChange(null) }, title = book.title) {
            RavenGroupedSection {
                RavenGroupedRow(title = "编辑元数据", showChevron = true, onClick = {
                    onBookActionsChange(null)
                    onEditingBookChange(book)
                })
                RavenGroupedDivider()
                RavenGroupedRow(title = "移除本地副本", destructive = true, onClick = {
                    onBookActionsChange(null)
                    onRemovingBookChange(book)
                })
            }
        }
    }
    editingBook?.let { book ->
        LocalMetadataEditor(
            book = book,
            onSave = { value -> viewModel.saveMetadata(value) { onEditingBookChange(null) } },
            onDismiss = { onEditingBookChange(null) },
        )
    }

    removingBook?.let { book ->
        RavenConfirmDialog(
            title = "移除本地内容「${book.title}」？",
            message = "将删除应用内副本（${RavenFormatters.formatByteSize(book.bytes)}），并同步清理关联片单、收藏、书签与观看/阅读历史，原外部文件不受影响。",
            confirmLabel = "移除",
            destructive = true,
            onConfirm = {
                onRemovingBookChange(null)
                viewModel.removeBook(book.id)
            },
            onDismissRequest = { onRemovingBookChange(null) },
        )
    }
}

@Composable
private fun LocalLibraryBatchDialogs(
    uiState: LocalLibraryUiState,
    viewModel: LocalLibraryViewModel,
    showBatchDeleteConfirm: Boolean,
    onDismissBatchDelete: () -> Unit,
    showShelfPicker: Boolean,
    onDismissShelfPicker: () -> Unit,
) {
    if (showBatchDeleteConfirm) {
        val selectedBytes = uiState.books
            .filter { it.id in uiState.selectedIds }
            .sumOf { it.bytes }
        RavenConfirmDialog(
            title = "删除已选 ${uiState.selectedIds.size} 项本地内容？",
            message = "将释放约 ${RavenFormatters.formatByteSize(selectedBytes)}，并同步清理这些内容的片单、收藏、书签与观看/阅读历史，操作不可撤销。",
            confirmLabel = "全部删除",
            destructive = true,
            onConfirm = {
                onDismissBatchDelete()
                viewModel.removeSelectedBooks()
            },
            onDismissRequest = onDismissBatchDelete,
        )
    }
    if (showShelfPicker) {
        ShelfPickerBottomSheet(
            shelves = uiState.shelves,
            itemCount = uiState.selectedIds.size,
            onSelectShelf = { shelfId -> viewModel.addSelectedToShelf(shelfId) },
            onCreateAndAdd = { name -> viewModel.createShelfAndAddSelected(name) },
            onDismiss = onDismissShelfPicker,
        )
    }
}

@Composable
private fun LocalLibraryContents(
    uiState: LocalLibraryUiState,
    viewModel: LocalLibraryViewModel,
    navigator: LibraryNavigator,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    launchArchivePicker: () -> Unit,
    launchFolderPicker: () -> Unit,
    launchVideoPicker: () -> Unit,
    onBookActions: (LocalBook) -> Unit,
    onAddToShelf: () -> Unit,
    onDeleteBatch: () -> Unit,
    modifier: Modifier,
) {
    Box(modifier = modifier) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columns = computeLibraryGridColumns(maxWidth.value.toInt())
            val orderedBookIds = remember(uiState.books) { uiState.books.map { it.id } }
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .libraryStaggeredDragSelect(
                        staggeredGridState = gridState,
                        orderedKeys = orderedBookIds,
                        keyResolver = { key -> (key as? String)?.removePrefix("book:")?.takeIf { key.startsWith("book:") } },
                        onSelectKeys = viewModel::selectRange,
                    ),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = contentTopPadding,
                    bottom = if (uiState.selectionMode) 96.dp else 28.dp,
                ),
                verticalItemSpacing = 10.dp,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!uiState.message.isNullOrBlank()) {
                    item(key = "local_msg", span = StaggeredGridItemSpan.FullLine) {
                        LibraryFeedbackBanner(
                            message = uiState.message.orEmpty(),
                            tone = RavenStatusTone.ACCENT,
                            onDismiss = viewModel::clearMessage,
                        )
                    }
                }

                item(key = "local_saf_actions", span = StaggeredGridItemSpan.FullLine) {
                    LocalImportPanel(
                        importState = uiState.importState,
                        onImportArchive = launchArchivePicker,
                        onImportFolder = launchFolderPicker,
                        onImportVideo = launchVideoPicker,
                        onDismissStatus = viewModel::clearImportStatus,
                        onCancelImport = viewModel::cancelImport,
                        onRetryImport = viewModel::retryImport,
                    )
                }

                item(key = "local_filters", span = StaggeredGridItemSpan.FullLine) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        RavenFilterChipRow(
                            items = LocalLibraryKindFilter.entries,
                            selectedItem = uiState.kindFilter,
                            labelProvider = { it.label },
                            onItemSelected = viewModel::selectKindFilter,
                            keyProvider = { it.name },
                            contentPadding = PaddingValues(horizontal = 0.dp),
                        )
                        RavenFilterChipRow(
                            items = LocalLibrarySort.entries,
                            selectedItem = uiState.sort,
                            labelProvider = { it.label },
                            onItemSelected = viewModel::selectSort,
                            keyProvider = { it.name },
                            contentPadding = PaddingValues(horizontal = 0.dp),
                        )
                    }
                }

                if (uiState.books.isEmpty()) {
                    item(key = "local_empty", span = StaggeredGridItemSpan.FullLine) {
                        RavenEmptyState(
                            title = if (uiState.totalCount == 0) "本地库为空" else "没有匹配的本地内容",
                            message = if (uiState.totalCount == 0) {
                                "导入 CBZ/ZIP、图片目录或视频文件，即可离线浏览并统一管理。"
                            } else {
                                "尝试更换关键词或切换类型筛选。"
                            },
                            icon = RavenIcons.Outlined.FolderZip,
                            actionLabel = if (uiState.totalCount == 0) "导入 CBZ / ZIP" else null,
                            onActionClick = if (uiState.totalCount == 0) launchArchivePicker else null,
                        )
                    }
                } else {
                    items(
                        items = uiState.books,
                        key = { book -> "book:${book.id}" },
                    ) { book ->
                        val mediaItem = uiState.mediaItems[book.id]
                        val isSelected = if (uiState.selectionMode) {
                            book.id in uiState.selectedIds
                        } else {
                            null
                        }
                        LocalBookGridCard(
                            book = book,
                            coverUrl = mediaItem?.coverUrl.orEmpty(),
                            selected = isSelected,
                            onClick = {
                                if (uiState.selectionMode) {
                                    viewModel.toggleSelectBook(book.id)
                                } else if (mediaItem != null) {
                                    navigator.openMedia(mediaItem, offlineOnly = true)
                                }
                            },
                            onLongClick = { viewModel.toggleSelectBook(book.id) },
                            onRemoveClick = { onBookActions(book) },
                        )
                    }
                }
            }
        }

        if (uiState.selectionMode) {
            RavenFloatingToolbar(
                selectedCount = uiState.selectedIds.size,
                onClearSelection = viewModel::clearSelection,
                actions = listOf(
                    RavenToolbarAction(
                        id = "select_all",
                        label = "全选",
                        icon = RavenIcons.Outlined.SelectAll,
                        enabled = uiState.books.isNotEmpty(),
                        onClick = viewModel::selectAllVisible,
                    ),
                    RavenToolbarAction(
                        id = "add_to_shelf",
                        label = "加入片单",
                        icon = RavenIcons.Outlined.BookmarkBorder,
                        enabled = uiState.selectedIds.isNotEmpty(),
                        onClick = onAddToShelf,
                    ),
                    RavenToolbarAction(
                        id = "delete",
                        label = "删除",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        enabled = uiState.selectedIds.isNotEmpty(),
                        onClick = onDeleteBatch,
                    ),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("local_library_floating_toolbar"),
            )
        }
    }
}

@Composable
private fun LocalLibraryEmbeddedHeader(
    capacitySummary: String,
    uiState: LocalLibraryUiState,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSelectionMode: () -> Unit,
) {
    val colors = LocalRavenColors.current
    LibraryExpandableInlineSearchRow(
        query = uiState.searchQuery,
        onQueryChange = onSearchQueryChange,
        expanded = searchExpanded,
        onExpandedChange = onSearchExpandedChange,
        placeholder = "搜索本地漫画或视频…",
        searchButtonTestTag = "local_library_search_button",
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        leadingContent = {
            Text(
                text = capacitySummary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        },
        trailingActions = {
            IconButton(
                onClick = onToggleSelectionMode,
                modifier = Modifier.testTag("local_library_multiselect_button"),
            ) {
                Icon(
                    imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = "批量管理",
                    tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
        },
    )
}
