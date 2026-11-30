package com.raven.app.feature.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.computeScrollChromeFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private const val SLIDE_DURATION_MS = 5_000L

enum class ImageFavoritesGrouping(val label: String) {
    SITE("按站点"),
    WORK("按作品"),
}

data class ImageFavoriteTag(val key: String, val label: String, val namespace: String)

data class ImageFavoritesSelection(
    val active: Boolean = false,
    val ids: Set<String> = emptySet(),
    val exportProgress: String? = null,
)

data class ImageFavoritesUiState(
    val searchQuery: String = "",
    val siteFilter: SiteId? = null,
    val totalCount: Int = 0,
    val items: List<ImageFavorite> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val grouping: ImageFavoritesGrouping = ImageFavoritesGrouping.SITE,
    val tagOptions: List<ImageFavoriteTag> = emptyList(),
    val selectedTag: ImageFavoriteTag? = null,
    val selection: ImageFavoritesSelection = ImageFavoritesSelection(),
    val message: String? = null,
)

private data class ImageFavoritesControls(
    val searchQuery: String = "",
    val siteFilter: SiteId? = null,
    val grouping: ImageFavoritesGrouping = ImageFavoritesGrouping.SITE,
    val tagFilter: String? = null,
    val selection: ImageFavoritesSelection = ImageFavoritesSelection(),
    val message: String? = null,
)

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
                images.forEachIndexed { index, favorite ->
                    setExportProgress("正在导出 ${index + 1} / ${images.size}")
                    try {
                        saveImage(favorite)
                        savedIds += favorite.id
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Leave failed images selected so retrying will not duplicate the successful exports.
                    }
                }
                val failures = images.size - savedIds.size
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
                runCatching { bookmarkRepository.deleteImageFavorite(id) }.onSuccess { removed += 1 }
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
                runCatching { bookmarkRepository.deleteImageFavorite(id) }.onSuccess { removed += 1 }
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
            bookmarkRepository.clearImageFavorites()
            controls.update { it.copy(selection = ImageFavoritesSelection(), message = "已清空全部单图收藏") }
        }
    }

    fun showMessage(message: String) = controls.update { it.copy(message = message) }

    fun clearMessage() = controls.update { it.copy(message = null) }
}

private val ImageFavorite.workKey: String get() = "${siteId.value}:$mediaId"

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

private data class ImageFavoritesSlides(val images: List<ImageFavorite>, val startPage: Int)

@Composable
fun ImageFavoritesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    viewModel: ImageFavoritesViewModel = koinViewModel(),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    val context = LocalContext.current
    val galleryPages = koinInject<GalleryPageRepository>()
    val exporter = koinInject<GalleryExporter>()
    val sites = koinInject<SiteRegistry>()
    val media = remember(context.applicationContext, galleryPages, exporter, sites) {
        ImageFavoritesAlbumMedia(context.applicationContext, galleryPages, exporter, sites)
    }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.exportSelected(media::saveImage)
        else viewModel.showMessage("需要存储权限才能保存到系统相册")
    }
    val sections = remember(uiState.items, uiState.grouping) { groupImageFavorites(uiState.items, uiState.grouping) }
    var previewTarget by remember { mutableStateOf<ImageFavorite?>(null) }
    var slides by remember { mutableStateOf<ImageFavoritesSlides?>(null) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var clearAllInsteadOfFiltered by rememberSaveable { mutableStateOf(false) }
    var showBatchDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    val isExporting = uiState.selection.exportProgress != null
    val hasActiveFilter = uiState.siteFilter != null || uiState.selectedTag != null || uiState.searchQuery.isNotBlank()
    val confirmClear = {
        clearAllInsteadOfFiltered = !hasActiveFilter
        showClearConfirm = true
    }
    val startSlideshow: (ImageFavorite?) -> Unit = { favorite ->
        val images = sections.values.flatten()
        if (images.isNotEmpty()) {
            slides = ImageFavoritesSlides(images, images.indexOfFirst { it.id == favorite?.id }.coerceAtLeast(0))
        }
    }

    BackHandler(enabled = uiState.selection.active && !isExporting, onBack = viewModel::exitSelection)
    Box(modifier.fillMaxSize().background(colors.canvas).testTag("image_favorites_screen")) {
        Column(Modifier.fillMaxSize()) {
            if (!embedded) {
                RavenTopBar(
                    title = "单图收藏",
                    subtitle = "共 ${uiState.items.size} / ${uiState.totalCount} 张",
                    navigationIcon = {
                        IconButton(onClick = navigator::navigateBack) {
                            Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回", tint = colors.inkPrimary)
                        }
                    },
                    actions = {
                        if (uiState.totalCount > 0) ImageFavoritesClearButton(confirmClear, enabled = !isExporting)
                    },
                )
            }
            ImageFavoritesGrid(
                uiState = uiState,
                sections = sections,
                viewModel = viewModel,
                onPreview = { previewTarget = it },
                onPlay = { startSlideshow(null) },
                onFilterTags = { showTagFilter = true },
                onClear = confirmClear.takeIf { embedded && uiState.totalCount > 0 },
                onScrollFractionChange = if (embedded) (onScrollFractionChange ?: LocalLibraryHubScrollSink.current) else null,
                modifier = Modifier.weight(1f),
            )
        }
        if (uiState.selection.active) {
            val exporting = uiState.selection.exportProgress != null
            RavenFloatingToolbar(
                selectedCount = uiState.selection.ids.size,
                onClearSelection = if (!exporting) viewModel::exitSelection else null,
                actions = listOf(
                    RavenToolbarAction(
                        id = "select_all",
                        label = "全选",
                        icon = RavenIcons.Outlined.SelectAll,
                        enabled = !exporting && uiState.items.isNotEmpty(),
                        onClick = viewModel::selectAllVisible,
                    ),
                    RavenToolbarAction(
                        id = "export",
                        label = uiState.selection.exportProgress ?: "导出相册",
                        icon = RavenIcons.Outlined.Download,
                        enabled = !exporting && uiState.selection.ids.isNotEmpty(),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(
                                    context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                viewModel.exportSelected(media::saveImage)
                            } else {
                                permissionRequest.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }
                        },
                    ),
                    RavenToolbarAction(
                        id = "delete",
                        label = "取消收藏",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        enabled = !exporting && uiState.selection.ids.isNotEmpty(),
                        onClick = { showBatchDeleteConfirm = true },
                    ),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .testTag("image_favorites_floating_toolbar"),
            )
        }
    }

    if (showBatchDeleteConfirm) {
        val selectedCount = uiState.selection.ids.size
        RavenConfirmDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = "批量取消收藏 $selectedCount 张单图？",
            message = "将从单图收藏中移除所选图片记录，原作品与下载文件不受影响。",
            confirmLabel = "取消收藏",
            destructive = true,
            onConfirm = {
                showBatchDeleteConfirm = false
                viewModel.deleteSelected()
            },
        )
    }

    previewTarget?.let { favorite ->
        ImageFavoritePreview(
            favorite = favorite,
            siteLabel = uiState.siteLabels[favorite.siteId] ?: favorite.siteId.value,
            onDismiss = { previewTarget = null },
            onPlay = {
                previewTarget = null
                startSlideshow(favorite)
            },
            onDelete = {
                previewTarget = null
                viewModel.deleteImageFavorite(favorite.id)
            },
            onOpenReader = {
                previewTarget = null
                navigator.openReader(
                    siteId = favorite.siteId,
                    mediaId = favorite.mediaId,
                    url = favorite.pageUrl,
                    startPage = favorite.pageIndex.coerceAtLeast(1),
                    offlineOnly = favorite.siteId.isLocal,
                )
            },
        )
    }
    slides?.let { ImageFavoritesSlideshow(it, media, onDismiss = { slides = null }) }
    if (showTagFilter) {
        ImageFavoritesTagSheet(
            tags = uiState.tagOptions,
            selectedTag = uiState.selectedTag,
            onSelect = {
                viewModel.selectTag(it)
                showTagFilter = false
            },
            onDismiss = { showTagFilter = false },
        )
    }
    if (showClearConfirm) {
        val clearingAll = clearAllInsteadOfFiltered || !hasActiveFilter
        val targetCount = if (clearingAll) uiState.totalCount else uiState.items.size
        RavenConfirmDialog(
            onDismissRequest = { showClearConfirm = false },
            title = if (clearingAll) "清空全部单图收藏？" else "清空当前筛选的单图收藏？",
            message = if (clearingAll) {
                "共 ${uiState.totalCount} 张单图收藏记录将被清除，原作品与下载文件不受影响。"
            } else {
                "将仅清除当前筛选范围内的 ${uiState.items.size} 张单图收藏（全部共 ${uiState.totalCount} 张），原作品与下载文件不受影响。"
            },
            confirmLabel = "确认清空 ($targetCount)",
            destructive = true,
            confirmEnabled = targetCount > 0,
            onConfirm = {
                showClearConfirm = false
                if (clearingAll) viewModel.clearAll() else viewModel.clearVisibleScope()
            },
            extraContent = if (hasActiveFilter) {
                {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RavenShapes.ControlShape)
                            .background(colors.surface1)
                            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                            .clickable(role = Role.Checkbox) {
                                clearAllInsteadOfFiltered = !clearAllInsteadOfFiltered
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RavenCheckbox(
                            checked = clearAllInsteadOfFiltered,
                            onCheckedChange = null,
                        )
                        Text(
                            text = "改为清空全部 ${uiState.totalCount} 张单图收藏",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun ImageFavoritesGrid(
    uiState: ImageFavoritesUiState,
    sections: Map<String, List<ImageFavorite>>,
    viewModel: ImageFavoritesViewModel,
    onPreview: (ImageFavorite) -> Unit,
    onPlay: () -> Unit,
    onFilterTags: () -> Unit,
    onClear: (() -> Unit)?,
    onScrollFractionChange: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val selection = uiState.selection
    val gridState = rememberLazyGridState()
    val thresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    val scrollFraction by remember(gridState, thresholdPx) {
        derivedStateOf {
            computeScrollChromeFraction(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }
    }
    LaunchedEffect(scrollFraction, onScrollFractionChange) {
        onScrollFractionChange?.invoke(scrollFraction)
    }
    val orderedIds = remember(sections) { sections.values.flatten().map(ImageFavorite::id) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(computeLibraryGridColumns(maxWidth.value.toInt())),
            modifier = Modifier
                .fillMaxSize()
                .libraryGridDragSelect(
                    gridState = gridState,
                    orderedKeys = orderedIds,
                    keyResolver = { key ->
                        val str = key as? String ?: return@libraryGridDragSelect null
                        if (str.startsWith("favorite:")) str.removePrefix("favorite:") else null
                    },
                    enabled = selection.exportProgress == null,
                    onSelectKeys = viewModel::selectRange,
                ),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 10.dp,
                end = 16.dp,
                bottom = if (selection.active) 96.dp else 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            uiState.message?.let { message ->
                item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
                    LibraryFeedbackBanner(message, tone = RavenStatusTone.ACCENT, onDismiss = viewModel::clearMessage)
                }
            }
            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RavenSearchField(
                        query = uiState.searchQuery,
                        onQueryChange = viewModel::updateSearchQuery,
                        placeholder = "按作品标题或站点筛选单图…",
                        modifier = Modifier.weight(1f),
                    )
                    onClear?.let { ImageFavoritesClearButton(it, enabled = selection.exportProgress == null) }
                }
            }
            if (uiState.siteOptions.isNotEmpty()) {
                item(key = "sites", span = { GridItemSpan(maxLineSpan) }) {
                    LibrarySiteFilterChips(
                        uiState.siteOptions,
                        uiState.siteFilter,
                        viewModel::selectSiteFilter,
                        contentPadding = PaddingValues(0.dp),
                    )
                }
            }
            if (uiState.totalCount > 0) {
                item(key = "album_controls", span = { GridItemSpan(maxLineSpan) }) {
                    ImageFavoritesAlbumControls(uiState, viewModel, onPlay, onFilterTags)
                }
            }
            if (sections.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    RavenEmptyState(
                        title = if (uiState.totalCount == 0) "暂无单图收藏" else "没有匹配的单图",
                        message = if (uiState.totalCount == 0) "在漫画或写真阅读器中收藏喜欢的单页图片。"
                        else "尝试清除关键词、站点或标签筛选。",
                        icon = RavenIcons.Outlined.Collections,
                    )
                }
            }
            sections.forEach { (key, favorites) ->
                item(key = "section:$key", span = { GridItemSpan(maxLineSpan) }) {
                    val first = favorites.first()
                    val siteLabel = uiState.siteLabels[first.siteId] ?: first.siteId.value
                    ImageFavoritesSectionHeading(first, siteLabel, uiState.grouping, favorites.size)
                }
                items(favorites, key = { "favorite:${it.id}" }) { favorite ->
                    ImageFavoriteCard(
                        favorite = favorite,
                        siteLabel = uiState.siteLabels[favorite.siteId] ?: favorite.siteId.value,
                        selection = selection,
                        onOpen = { onPreview(favorite) },
                        onSelect = { viewModel.toggleSelection(favorite.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageFavoritesClearButton(onClick: () -> Unit, enabled: Boolean) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.testTag("image_favorites_clear_button")) {
        Icon(RavenIcons.Outlined.DeleteOutline, contentDescription = "清空单图收藏")
    }
}

@Composable
private fun ImageFavoritesAlbumControls(
    uiState: ImageFavoritesUiState,
    viewModel: ImageFavoritesViewModel,
    onPlay: () -> Unit,
    onFilterTags: () -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!uiState.selection.active) {
            item {
                RavenTextButton(
                    text = "幻灯片",
                    onClick = onPlay,
                    enabled = uiState.items.isNotEmpty(),
                    leadingIcon = RavenIcons.Outlined.PlayArrow,
                )
            }
            item { RavenTextButton("多选", viewModel::enterSelection, enabled = uiState.items.isNotEmpty()) }
        }
        items(ImageFavoritesGrouping.entries, key = { it.name }) { grouping ->
            RavenFilterChip(grouping.label, uiState.grouping == grouping, { viewModel.selectGrouping(grouping) })
        }
        if (uiState.tagOptions.isNotEmpty()) {
            item {
                RavenFilterChip(
                    label = uiState.selectedTag?.label ?: "标签筛选",
                    selected = uiState.selectedTag != null,
                    onClick = onFilterTags,
                    leadingIcon = RavenIcons.Outlined.FilterList,
                )
            }
        }
    }
}

@Composable
private fun ImageFavoritesSectionHeading(
    first: ImageFavorite,
    siteLabel: String,
    grouping: ImageFavoritesGrouping,
    count: Int,
) {
    val colors = LocalRavenColors.current
    val bySite = grouping == ImageFavoritesGrouping.SITE
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = if (bySite) siteLabel else first.mediaTitle.ifBlank { first.mediaId },
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
        )
        Text(
            text = if (bySite) "$count 张" else "$siteLabel · $count 张",
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = colors.inkSecondary,
        )
    }
}

@Composable
private fun ImageFavoriteCard(
    favorite: ImageFavorite,
    siteLabel: String,
    selection: ImageFavoritesSelection,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val selected = favorite.id in selection.ids
    val displayPage = favorite.pageIndex.coerceAtLeast(1)
    val interaction = if (selection.active) {
        Modifier.toggleable(selected, enabled = selection.exportProgress == null, role = Role.Checkbox) { onSelect() }
    } else {
        Modifier.combinedClickable(role = Role.Button, onClick = onOpen, onLongClick = onSelect, onLongClickLabel = "选择图片")
    }
    Column(
        modifier = Modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(if (selected) 2.dp else 0.5.dp, if (selected) colors.crimson else colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .then(interaction)
            .testTag("image_favorite_card_${favorite.id}"),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.74f).background(colors.surface2)) {
            RavenImage(
                url = favorite.imageUrl.ifBlank { favorite.pageUrl },
                siteId = favorite.siteId,
                contentDescription = "第 $displayPage 页",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .clip(RavenShapes.BadgeShape).background(colors.badgeBackdrop)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text("P$displayPage", style = MaterialTheme.typography.labelSmall.tabular(), color = colors.inkPrimary)
            }
            if (selected) {
                Icon(
                    imageVector = RavenIcons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RavenShapes.BadgeShape).background(colors.badgeBackdrop).padding(4.dp),
                    tint = colors.crimson,
                )
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = favorite.mediaTitle.ifBlank { favorite.mediaId },
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(siteLabel, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1)
        }
    }
}

@Composable
private fun ImageFavoritesSelectionBar(
    selection: ImageFavoritesSelection,
    hasVisibleImages: Boolean,
    onSelectAll: () -> Unit,
    onDone: () -> Unit,
    onExport: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val exporting = selection.exportProgress != null
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.surface1).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "已选 ${selection.ids.size} 张",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = colors.inkPrimary,
            )
            RavenTextButton("全选当前结果", onSelectAll, enabled = !exporting && hasVisibleImages, size = RavenButtonSize.Small)
            RavenTextButton("完成", onDone, enabled = !exporting, size = RavenButtonSize.Small)
        }
        RavenPrimaryButton(
            text = selection.exportProgress ?: "导出到系统相册",
            onClick = onExport,
            modifier = Modifier.fillMaxWidth().testTag("image_favorites_export"),
            enabled = selection.ids.isNotEmpty(),
            loading = exporting,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageFavoritesTagSheet(
    tags: List<ImageFavoriteTag>,
    selectedTag: ImageFavoriteTag?,
    onSelect: (ImageFavoriteTag?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val normalized = query.trim()
    val filtered = remember(tags, normalized) {
        tags.filter { it.label.contains(normalized, ignoreCase = true) || it.key.contains(normalized, ignoreCase = true) }
    }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "标签筛选") {
        RavenSearchField(query, { query = it }, placeholder = "搜索标签", modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { RavenFilterChip("所有标签", selectedTag == null, onClick = { onSelect(null) }) }
            items(filtered, key = ImageFavoriteTag::key) { tag ->
                val label = if (tag.namespace.isBlank()) tag.label else "${tag.label} · ${tag.namespace}"
                RavenFilterChip(label, selectedTag?.key == tag.key, onClick = { onSelect(tag) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageFavoritePreview(
    favorite: ImageFavorite,
    siteLabel: String,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onOpenReader: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val displayPage = favorite.pageIndex.coerceAtLeast(1)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = favorite.mediaTitle.ifBlank { favorite.mediaId },
        subtitle = "$siteLabel · 第 $displayPage 页 · ${formatRelativeTime(favorite.addedAt)}",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RavenImage(
                url = favorite.imageUrl.ifBlank { favorite.pageUrl },
                siteId = favorite.siteId,
                contentDescription = favorite.mediaTitle,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.85f).clip(RavenShapes.CardShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
            )
            RavenTextButton("从此页播放幻灯片", onPlay, leadingIcon = RavenIcons.Outlined.PlayArrow)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RavenDangerButton("取消收藏", onDelete, Modifier.weight(1f), outlined = true, maxLines = 2)
                RavenPrimaryButton(
                    text = "打开第 $displayPage 页",
                    onClick = onOpenReader,
                    modifier = Modifier.weight(1f),
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun ImageFavoritesSlideshow(
    slides: ImageFavoritesSlides,
    media: ImageFavoritesAlbumMedia,
    onDismiss: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motionReduced = LocalMotionReduced.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.Inherit,
        ),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            // The dialog owns the immersive flags, so closing it restores the host window's policy.
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            onDispose { }
        }
        val pager = rememberPagerState(initialPage = slides.startPage) { slides.images.size }
        val settledPage = pager.settledPage
        LaunchedEffect(lifecycle, settledPage, motionReduced) {
            if (slides.images.size < 2) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                do {
                    delay(SLIDE_DURATION_MS)
                } while (pager.isScrollInProgress)
                val next = (settledPage + 1) % slides.images.size
                if (motionReduced || next == 0) pager.scrollToPage(next) else pager.animateScrollToPage(next)
            }
        }
        val slideColors = LocalRavenColors.current
        HorizontalPager(
            state = pager,
            key = { slides.images[it].id },
            modifier = Modifier.fillMaxSize().background(slideColors.canvas).testTag("image_favorites_slideshow"),
        ) { index ->
            val favorite = slides.images[index]
            var bitmap by remember(favorite) { mutableStateOf<ImageBitmap?>(null) }
            var loading by remember(favorite) { mutableStateOf(true) }
            LaunchedEffect(media, favorite) {
                loading = true
                bitmap = try {
                    media.loadSlide(favorite).asImageBitmap()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    loading = false
                }
            }
            Box(
                modifier = Modifier.fillMaxSize().clickable(onClickLabel = "关闭幻灯片", onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                val loaded = bitmap
                when {
                    loaded != null -> Image(
                        bitmap = loaded,
                        contentDescription = "${favorite.mediaTitle} · 第 ${favorite.pageIndex.coerceAtLeast(1)} 页",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                    loading -> RavenCircularProgress(color = slideColors.crimson)
                    else -> Text(
                        text = "无法加载图片（点击退出）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = slideColors.inkSecondary,
                    )
                }
            }
        }
    }
}
