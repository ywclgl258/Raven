package com.raven.app.feature.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.TagRef

@Composable
internal fun GalleryDetailContent(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    listState: LazyListState,
    leftPaneScrollState: ScrollState,
    topContentInset: Dp,
    onAmbientTintResolved: (Color) -> Unit,
    showAllPreviewPages: Boolean,
    onExpandAllPages: () -> Unit,
    viewModel: GalleryDetailViewModel,
    navigation: GalleryDetailNavigation,
) {
    val colors = LocalRavenColors.current
    val pagesByIndex = remember(detail.pages) { detail.pages.associateBy { it.index } }
    val bookmarkedPages = remember(uiState.pageBookmarks) {
        uiState.pageBookmarks.mapTo(hashSetOf()) { it.page }
    }
    val totalPages = detail.pageCount.coerceAtLeast(detail.pages.size)
    val isSerialComic = !detail.chaptersUrl.isNullOrBlank()
    val previewCount = if (showAllPreviewPages) totalPages else minOf(totalPages, INITIAL_PREVIEW_PAGE_LIMIT)
    val previewNumbers = remember(previewCount) { (1..previewCount).toList() }
    val showAllCommentsState = rememberSaveable(uiState.siteId.value, uiState.mediaId) {
        mutableStateOf(false)
    }
    val allTags = remember(detail.categories, detail.characters, detail.tags) {
        (detail.categories + detail.characters + detail.tags).distinctBy { "${it.namespace}:${it.slug}".lowercase() }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerMaxWidth = maxWidth
        val isWideTwoPane = containerMaxWidth >= RavenLayout.BREAKPOINT_LG_DP.dp
        val rightPaneWidth = if (isWideTwoPane) (containerMaxWidth * 0.62f) else containerMaxWidth
        val gridColumns = galleryPreviewColumns(rightPaneWidth)
        val previewRows = remember(previewNumbers, gridColumns) {
            previewNumbers.chunked(gridColumns)
        }

        val heroBlock: @Composable () -> Unit = {
            GalleryHeroBlock(
                uiState = uiState,
                detail = detail,
                topContentInset = topContentInset,
                onAmbientTintResolved = onAmbientTintResolved,
                onOpenReader = navigation::openReader,
                onOpenResumeTarget = navigation::openResume,
                onOpenAuthor = navigation::openAuthor,
                onFindSameWork = navigation::findSameWork,
                onLongPressAuthor = viewModel::openAuthorActions,
                onToggleWatchLater = viewModel::toggleWatchLater,
                onToggleFavorite = viewModel::toggleFavorite,
                onToggleLike = viewModel::toggleLike,
                onToggleSeriesFollow = viewModel::toggleSeriesFollow,
                onOpenShelfPicker = viewModel::openShelfPicker,
                onOpenDownloadSheet = viewModel::openDownloadSheet,
                onExportCbz = { viewModel.exportCbz() },
            )
        }

        val tagsBlock: @Composable (compact: Boolean) -> Unit = { compact ->
            GalleryTagBlock(uiState, viewModel::formatTagLabel, navigation::openTag, viewModel::openTagActions, allTags, compact)
        }

        val detailBodyItems: LazyListScope.(includeTags: Boolean) -> Unit = { includeTags ->
            galleryDetailBodyItems(
                detail, uiState, viewModel, navigation, allTags, colors, pagesByIndex,
                bookmarkedPages, totalPages, isSerialComic, gridColumns, previewRows,
                showAllPreviewPages, onExpandAllPages, tagsBlock, showAllCommentsState, includeTags,
            )
        }

        if (isWideTwoPane) {
            GalleryWideDetail(
                listState, leftPaneScrollState, topContentInset, containerMaxWidth, allTags,
                tagsBlock, heroBlock, detailBodyItems, colors,
            )
        } else {
            GalleryNarrowDetail(listState, heroBlock, detailBodyItems)
        }
    }
}

private val previewBreakpoints = listOf(960.dp to 6, 720.dp to 5, 520.dp to 4)

private fun galleryPreviewColumns(width: Dp): Int =
    previewBreakpoints.firstOrNull { (minimum, _) -> width >= minimum }?.second ?: 3

/** 作品详情主体条目：简介 / 内嵌视频 / 标签 / 章节 / 预览 / 相关推荐。 */
private fun LazyListScope.galleryDetailBodyItems(
    detail: GalleryDetail,
    uiState: GalleryDetailUiState,
    viewModel: GalleryDetailViewModel,
    navigation: GalleryDetailNavigation,
    allTags: List<TagRef>,
    colors: RavenExtendedColors,
    pagesByIndex: Map<Int, GalleryPage>,
    bookmarkedPages: Set<Int>,
    totalPages: Int,
    isSerialComic: Boolean,
    gridColumns: Int,
    previewRows: List<List<Int>>,
    showAllPreviewPages: Boolean,
    onExpandAllPages: () -> Unit,
    tagsBlock: @Composable (Boolean) -> Unit,
    showAllCommentsState: MutableState<Boolean>,
    includeTags: Boolean,
) {
    galleryWorkItems(detail, navigation::openVideo, allTags, includeTags, tagsBlock, colors)

    galleryChaptersItems(
        uiState, detail, viewModel::refreshChapters, navigation::openChapter, navigation::openChapterDetail,
        navigation::openReader, viewModel::deleteBookmark, isSerialComic,
    )

    galleryPreviewItems(
        uiState, detail, showAllPreviewPages, onExpandAllPages, navigation::openReader, pagesByIndex,
        bookmarkedPages, totalPages, isSerialComic, gridColumns, previewRows,
    )

    galleryRelatedItems(uiState, detail, navigation::openRelated, showAllCommentsState)
}
