package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail

@Composable
internal fun GalleryHeroBlock(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    topContentInset: Dp,
    onAmbientTintResolved: (Color) -> Unit,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onFindSameWork: () -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,

) {
    GalleryHeroHeader(
        uiState = uiState,
        detail = detail,
        onOpenReader = onOpenReader,
        onOpenResumeTarget = onOpenResumeTarget,
        onOpenAuthor = onOpenAuthor,
        onLongPressAuthor = onLongPressAuthor,
        onToggleWatchLater = onToggleWatchLater,
        onToggleFavorite = onToggleFavorite,
        onToggleLike = onToggleLike,
        onToggleSeriesFollow = onToggleSeriesFollow,
        onOpenShelfPicker = onOpenShelfPicker,
        onFindSameWork = onFindSameWork,
        onOpenDownloadSheet = onOpenDownloadSheet,
        onExportCbz = onExportCbz,
        topContentInset = topContentInset,
        onAmbientTintResolved = onAmbientTintResolved,

    )
}
