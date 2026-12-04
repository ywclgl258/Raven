package com.raven.app.feature.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReaderMode

@Composable
internal fun GalleryCover(
    uiState: GalleryDetailUiState,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
    item: MediaItem,
    coverAspect: Float,
    progressVal: ReadingProgress?,
    canReadImages: Boolean,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    val savedPage = uiState.completedStripPage()
    val savedPositionLabel = savedPage?.let { stringResource(R.string.gallery_last_read_position, it) }
    Box(
        modifier = Modifier
            .width(122.dp)
            .aspectRatio(coverAspect)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .let { base ->
                if (canReadImages) {
                    base
                        .ravenSpringPress(interactionSource = interactionSource)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = indication,
                            role = Role.Button,
                            onClickLabel = savedPositionLabel,
                        ) {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            val resume = uiState.resumeTarget
                            when {
                                savedPage != null -> onOpenReader(savedPage, uiState.isLocal)
                                resume != null -> onOpenResumeTarget(resume)
                                else -> onOpenReader(uiState.resumeStartPage, uiState.isLocal)
                            }
                        }
                } else {
                    base
                }
            },
    ) {
        RavenImage(
            url = item.coverUrl,
            siteId = item.siteId,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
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

@Composable
internal fun GalleryTitleAndCover(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit,
    item: MediaItem,
    primaryAuthor: AuthorRef?,
    coverAspect: Float,
    ratingVal: Float?,
    dateLabelVal: String?,
    languageVal: String?,
    sizeLabelVal: String?,
    downloadVal: DownloadItem?,
    progressVal: ReadingProgress?,
    canReadImages: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // Cover Poster
        GalleryCover(uiState, onOpenReader, onOpenResumeTarget, item, coverAspect, progressVal, canReadImages)

        // Metadata Column
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )

            GalleryAuthorLink(onOpenAuthor, onLongPressAuthor, primaryAuthor)

            GalleryFacts(uiState, detail, ratingVal, dateLabelVal, languageVal, sizeLabelVal, downloadVal)
        }
    }
}
