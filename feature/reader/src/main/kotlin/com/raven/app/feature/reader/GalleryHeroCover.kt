package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenWorkCover
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMode

@Composable
internal fun GalleryCover(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onRead: () -> Unit,
) {
    val item = detail.item
    val colors = LocalRavenColors.current
    val progressVal = uiState.workResumeProgress
    val savedPage = uiState.completedStripPage()
    val savedPositionLabel = savedPage?.let { stringResource(R.string.gallery_last_read_position, it) }
    val read = if (savedPage != null) ({ onOpenReader(savedPage, uiState.isLocal) }) else onRead
    RavenWorkCover(
        url = item.coverUrl,
        siteId = item.siteId,
        title = item.title,
        contentScale = if ((item.coverAspectRatio ?: 0f) > 1f) ContentScale.Fit else ContentScale.Crop,
        clickLabel = savedPositionLabel,
        onClick = read.takeIf { uiState.hasReadableContent(detail) },
    ) {
        if (progressVal != null && progressVal.progressFraction > 0f) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (savedPositionLabel != null) {
                    Text(
                        text = savedPositionLabel,
                        modifier = Modifier.fillMaxWidth().background(colors.surface1).padding(4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary,
                        textAlign = TextAlign.Center,
                    )
                }
                RavenCrimsonProgressBar(fraction = progressVal.progressFraction, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun GalleryDetailUiState.completedStripPage(): Int? {
    val gallery = detail ?: return null
    val progress = readingProgress ?: return null
    if (readerMode != ReaderMode.STRIP || !workSeriesId.isNullOrBlank() ||
        gallery.item.kind == MediaKind.SERIAL_COMIC || !gallery.chaptersUrl.isNullOrBlank()
    ) return null
    return progress.currentPage.takeIf {
        progress.completed && progress.mediaId == gallery.item.id && it in 2..gallery.pageCount.coerceAtLeast(gallery.pages.size)
    }
}
