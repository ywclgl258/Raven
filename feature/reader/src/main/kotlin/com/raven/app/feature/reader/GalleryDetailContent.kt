package com.raven.app.feature.reader

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenWorkDetailLayout
import com.raven.app.core.designsystem.component.RavenWorkDetailList
import com.raven.app.core.designsystem.component.ravenWorkSections
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.WorkSection

@Composable
internal fun GalleryDetailContent(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    layout: RavenWorkDetailLayout,
    showAllPreviewPages: Boolean,
    onExpandAllPages: () -> Unit,
    navigation: GalleryDetailNavigation,
    actions: GalleryDetailActions,
) {
    val pagesByIndex = remember(detail.pages) { detail.pages.associateBy { it.index } }
    val bookmarkedPages = remember(uiState.pageBookmarks) { uiState.pageBookmarks.mapTo(hashSetOf()) { it.page } }
    val pageIndex = GalleryPreviewPageIndex(pagesByIndex, bookmarkedPages)
    val savedPages = uiState.downloadedPages.takeIf { uiState.offlineOnly }
    val totalPages = savedPages?.size ?: detail.pageCount.coerceAtLeast(detail.pages.size)
    val isSerialComic = !detail.chaptersUrl.isNullOrBlank()
    val previewCount = if (showAllPreviewPages) totalPages else minOf(totalPages, INITIAL_PREVIEW_PAGE_LIMIT)
    val gridColumns = galleryPreviewColumns(layout.bodyWidth)
    val previewRows = remember(savedPages, previewCount, gridColumns) {
        savedPages?.take(previewCount)?.chunked(gridColumns) ?: (1..previewCount).chunked(gridColumns)
    }
    val showAllCommentsState = rememberSaveable(uiState.siteId.value, uiState.mediaId) { mutableStateOf(false) }

    RavenWorkDetailList(
        layout = layout,
        modifier = if (layout.twoPane) Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_TWO_PANE) else Modifier,
        horizontalPadding = 0.dp,
        itemSpacing = RavenSpacing.Section,
        overview = { GalleryHeader(uiState, detail, navigation, actions) },
    ) {
        if (uiState.showDetailTutorial) {
            item(key = "gallery_detail_inline_guide", contentType = "guide") {
                ReaderInlineGuide(
                    title = "作品详情页导览",
                    steps = galleryDetailGuideSteps(),
                    onComplete = actions.tutorialActions.completeDetailTutorial,
                    onSkipAll = actions.tutorialActions.skipAllTutorials,
                    modifier = Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal),
                    testTag = ReaderTestTags.GALLERY_DETAIL_INLINE_GUIDE,
                )
            }
        }
        ravenWorkSections(
            actions.work.layout,
            WorkSection.VIDEOS to { galleryWorkItems(detail, navigation::openVideo) },
            WorkSection.CHAPTERS to {
                galleryChaptersItems(
                    uiState, detail, actions.loadActions.refreshChapters, navigation::openChapter, navigation::openChapterDetail,
                    navigation::openReader, actions.chapterActions.deleteBookmark, isSerialComic,
                    onDownloadChapter = actions.chapterActions.downloadChapter,
                    onDownloadNextChapters = actions.chapterActions.downloadNextUnreadChapters,
                )
            },
            WorkSection.PREVIEWS to {
                galleryPreviewItems(
                    uiState, detail, showAllPreviewPages, onExpandAllPages, navigation::openReader,
                    pageIndex, totalPages, isSerialComic, gridColumns, previewRows, actions.loadActions.loadPreview,
                )
            },
            WorkSection.COMMENTS to { galleryCommentItems(detail, showAllCommentsState, actions.work) },
            WorkSection.RELATED to {
                galleryRelatedItems(uiState, navigation::openRelated, actions.loadActions.loadSimilarWorks)
            },
        )
    }
}

private val previewBreakpoints = listOf(960.dp to 6, 720.dp to 5, 520.dp to 4)

private fun galleryPreviewColumns(width: Dp): Int =
    previewBreakpoints.firstOrNull { (minimum, _) -> width >= minimum }?.second ?: 3

@Composable
private fun GalleryHeader(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    navigation: GalleryDetailNavigation,
    actions: GalleryDetailActions,
) {
    GalleryHeroHeader(
        uiState = uiState,
        detail = detail,
        workLayout = actions.work.layout,
        actions = GalleryHeroActions(
            onOpenReader = navigation::openReader,
            onRead = navigation::openPrimary,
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
        tags = {
            GalleryTagBlock(
                uiState, actions.metadataActions.formatTagLabel, navigation::openTag,
                actions.metadataActions.openTagActions, detail,
            )
        },
    )
}
