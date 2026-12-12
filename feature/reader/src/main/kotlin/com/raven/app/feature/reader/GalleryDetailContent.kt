package com.raven.app.feature.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.TagRef

/** 图集详情页的派生展示状态：把 remember 结果与布局常量聚合成不可变载荷。 */
private data class GalleryDetailDerived(
    val colors: RavenExtendedColors,
    val allTags: List<TagRef>,
    val pageIndex: GalleryPreviewPageIndex,
    val totalPages: Int,
    val isSerialComic: Boolean,
    val previewNumbers: List<Int>,
    val showAllCommentsState: MutableState<Boolean>,
)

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
    navigation: GalleryDetailNavigation,
    actions: GalleryDetailActions,
) {
    val pagesByIndex = remember(detail.pages) { detail.pages.associateBy { it.index } }
    val bookmarkedPages = remember(uiState.pageBookmarks) { uiState.pageBookmarks.mapTo(hashSetOf()) { it.page } }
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

    GalleryDetailLayout(
        uiState = uiState,
        detail = detail,
        listState = listState,
        leftPaneScrollState = leftPaneScrollState,
        topContentInset = topContentInset,
        onAmbientTintResolved = onAmbientTintResolved,
        showAllPreviewPages = showAllPreviewPages,
        onExpandAllPages = onExpandAllPages,
        navigation = navigation,
        actions = actions,
        derived = GalleryDetailDerived(
            colors = LocalRavenColors.current,
            allTags = allTags,
            pageIndex = GalleryPreviewPageIndex(pagesByIndex, bookmarkedPages),
            totalPages = totalPages,
            isSerialComic = isSerialComic,
            previewNumbers = previewNumbers,
            showAllCommentsState = showAllCommentsState,
        ),
    )
}

/** 详情页布局：宽窄两栏分发、Hero、标签块与正文条目。 */
@Composable
private fun GalleryDetailLayout(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    listState: LazyListState,
    leftPaneScrollState: ScrollState,
    topContentInset: Dp,
    onAmbientTintResolved: (Color) -> Unit,
    showAllPreviewPages: Boolean,
    onExpandAllPages: () -> Unit,
    navigation: GalleryDetailNavigation,
    actions: GalleryDetailActions,
    derived: GalleryDetailDerived,
) {
    val colors = derived.colors
    val allTags = derived.allTags
    val pageIndex = derived.pageIndex
    val totalPages = derived.totalPages
    val isSerialComic = derived.isSerialComic
    val showAllCommentsState = derived.showAllCommentsState
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerMaxWidth = maxWidth
        val isWideTwoPane = containerMaxWidth >= RavenLayout.BREAKPOINT_LG_DP.dp
        val rightPaneWidth = if (isWideTwoPane) (containerMaxWidth * 0.62f) else containerMaxWidth
        val gridColumns = galleryPreviewColumns(rightPaneWidth)
        val previewRows = remember(derived.previewNumbers, gridColumns) {
            derived.previewNumbers.chunked(gridColumns)
        }

        val heroBlock: @Composable () -> Unit = {
            GalleryHeader(uiState, detail, topContentInset, onAmbientTintResolved, navigation, actions)
        }

        val tagsBlock: @Composable (compact: Boolean) -> Unit = { compact ->
            GalleryTagBlock(uiState, actions.metadataActions.formatTagLabel, navigation::openTag, actions.metadataActions.openTagActions, allTags, compact)
        }

        val detailBodyItems: LazyListScope.(includeTags: Boolean) -> Unit = { includeTags ->
            if (uiState.showDetailTutorial) {
                item(key = "gallery_detail_inline_guide") {
                    ReaderInlineGuide(
                        title = "作品详情页导览",
                        steps = galleryDetailGuideSteps(),
                        onComplete = actions.tutorialActions.completeDetailTutorial,
                        onSkipAll = actions.tutorialActions.skipAllTutorials,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        testTag = ReaderTestTags.GALLERY_DETAIL_INLINE_GUIDE,
                    )
                }
            }
            galleryWorkItems(detail, navigation::openVideo, allTags, includeTags, tagsBlock, colors)
            galleryChaptersItems(
                uiState, detail, actions.loadActions.refreshChapters, navigation::openChapter, navigation::openChapterDetail,
                navigation::openReader, actions.chapterActions.deleteBookmark, isSerialComic,
                onDownloadChapter = actions.chapterActions.downloadChapter,
                onDownloadNextChapters = actions.chapterActions.downloadNextUnreadChapters,
            )
            galleryPreviewItems(
                uiState, detail, showAllPreviewPages, onExpandAllPages, navigation::openReader,
                pageIndex, totalPages, isSerialComic, gridColumns, previewRows,
            )
            galleryRelatedItems(uiState, detail, navigation::openRelated, showAllCommentsState)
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

@Composable
private fun GalleryHeader(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    topContentInset: Dp,
    onAmbientTintResolved: (Color) -> Unit,
    navigation: GalleryDetailNavigation,
    actions: GalleryDetailActions,
) {
    GalleryHeroHeader(
        uiState = uiState,
        detail = detail,
        actions = GalleryHeroActions(
            onOpenReader = navigation::openReader,
            onOpenResumeTarget = navigation::openResume,
            onOpenAuthor = navigation::openAuthor,
            onLongPressAuthor = actions.metadataActions.openAuthorActions,
            onToggleWatchLater = actions.collectionActions.toggleWatchLater,
            onToggleFavorite = actions.collectionActions.toggleFavorite,
            onToggleLike = actions.collectionActions.toggleLike,
            onToggleSeriesFollow = actions.collectionActions.toggleSeriesFollow,
            onOpenShelfPicker = actions.collectionActions.openShelfPicker,
            onOpenDownloadSheet = actions.downloadActions.openDownloadSheet,
            onExportCbz = actions.downloadActions.exportCbz,
            onFindSameWork = navigation::findSameWork,
        ),
        topContentInset = topContentInset,
        onAmbientTintResolved = onAmbientTintResolved,
    )
}
