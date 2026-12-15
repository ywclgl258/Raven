package com.raven.app.feature.reader

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun ReaderThumbnailGrid(
    uiState: ReaderUiState,
    onLoadThumbnailBitmap: suspend (pageNumber: Int, targetSizePx: Int) -> Bitmap?,
    onSelectPage: (Int) -> Unit,
) {
    val activeDetail = uiState.activeDetail
    val activePages = uiState.activePageNumbers
    val activeCurrentPage = uiState.displayCurrentPage
    val activeBuffer = uiState.activeBufferState
    val pagesByIndex = remember(activeDetail?.pages) {
        activeDetail?.pages?.associateBy { it.index }.orEmpty()
    }
    val bookmarkedPages = remember(uiState.pageBookmarks, uiState.thumbnailPageBookmarks, uiState.displayMediaId) {
        val source = if (uiState.activeStripChapter != null) uiState.pageBookmarks else uiState.thumbnailPageBookmarks
        source.mapTo(hashSetOf()) { it.page }
    }
    val initialIndex = remember(activePages, activeCurrentPage) {
        activePages.indexOf(activeCurrentPage).coerceAtLeast(0)
    }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = initialIndex)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        contentPadding = PaddingValues(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .testTag(ReaderTestTags.READER_THUMBNAILS_SHEET),
    ) {
        items(
            items = activePages,
            contentType = { "thumbnail" },
            key = { pageNum -> "thumb_${uiState.displayMediaId}_$pageNum" },
        ) { pageNumber ->
            val isCurrent = pageNumber == activeCurrentPage
            val loaded = activeBuffer.pages[pageNumber]
            val pageMeta = pagesByIndex[pageNumber]
            ReaderThumbnailCell(
                siteId = uiState.siteId,
                pageNumber = pageNumber,
                pageMeta = pageMeta,
                loadedBitmap = loaded?.bitmap,
                offlineOnly = uiState.offlineOnly,
                isCurrent = isCurrent,
                isBookmarked = pageNumber in bookmarkedPages,
                onLoadThumbnailBitmap = onLoadThumbnailBitmap,
                onClick = { onSelectPage(pageNumber) },
            )
        }
    }
}
