package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage

/** 图集预览页的页码索引与已加书签的页码集合。 */
internal data class GalleryPreviewPageIndex(
    val pagesByIndex: Map<Int, GalleryPage>,
    val bookmarkedPages: Set<Int>,
)

internal fun LazyListScope.galleryPreviewItems(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    showAllPreviewPages: Boolean,
    onExpandAllPages: () -> Unit,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    pageIndex: GalleryPreviewPageIndex,
    totalPages: Int,
    isSerialComic: Boolean,
    gridColumns: Int,
    previewRows: List<List<Int>>,
    loadPreview: suspend (Int) -> android.graphics.Bitmap?,
) {
    val pagesByIndex = pageIndex.pagesByIndex
    val bookmarkedPages = pageIndex.bookmarkedPages
    if (!isSerialComic && totalPages > 0) {
        item(key = "thumbs_header") {
            RavenSectionHeader(
                title = "图页预览",
                subtitle = if (uiState.offlineOnly && totalPages < detail.pageCount) {
                    "已下载 $totalPages / ${detail.pageCount} 页"
                } else {
                    "共 $totalPages 页"
                },
                modifier = Modifier.testTag(ReaderTestTags.GALLERY_DETAIL_THUMBNAILS),
            )
        }

        items(
            items = previewRows,
            key = { row -> "thumb_row_${detail.item.siteId.value}:${detail.item.id}:${row.first()}" },
        ) { rowPages ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowPages.forEach { pageNumber ->
                    val pageInfo = pagesByIndex[pageNumber]
                    PreviewPageTile(
                        siteId = detail.item.siteId,
                        pageNumber = pageNumber,
                        page = pageInfo,
                        offlineOnly = uiState.isLocal || uiState.offlineOnly,
                        loadPreview = loadPreview,
                        isCurrentPage = uiState.readingProgress?.currentPage == pageNumber,
                        isBookmarked = pageNumber in bookmarkedPages,
                        onClick = { onOpenReader(pageNumber, uiState.isLocal || uiState.offlineOnly) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(gridColumns - rowPages.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        if (!showAllPreviewPages && totalPages > INITIAL_PREVIEW_PAGE_LIMIT) {
            item(key = "expand_preview_pages") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    RavenSecondaryButton(
                        text = "展开全部 $totalPages 页预览",
                        onClick = onExpandAllPages,
                        modifier = Modifier.fillMaxWidth(),
                        variant = RavenSecondaryButtonVariant.Surface1,
                    ) {
                        Text(
                            text = "展开全部 $totalPages 页预览",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                        )
                    }
                }
            }
        }
    }
}
