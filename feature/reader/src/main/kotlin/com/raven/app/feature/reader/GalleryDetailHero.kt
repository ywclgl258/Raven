package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GalleryHeroHeader(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    onOpenResumeTarget: (GalleryResumeTarget) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit = {},
    onOpenShelfPicker: () -> Unit = {},
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
    onFindSameWork: () -> Unit = {},

    topContentInset: Dp = 0.dp,
    onAmbientTintResolved: ((Color) -> Unit)? = null,
) {
    val item = detail.item
    val primaryAuthor = detail.authors.firstOrNull() ?: item.author
    val coverAspect = RavenFormatters.clampAspectRatio(item.coverAspectRatio, defaultRatio = 0.72f)
    val ratingVal = item.rating
    val dateLabelVal = item.dateLabel
    val languageVal = item.language
    val sizeLabelVal = uiState.localSizeLabel ?: detail.fileSizeLabel
    val downloadVal = uiState.activeDownload
    val progressVal = uiState.workResumeProgress ?: uiState.readingProgress

    val ambientGlowTint = rememberGalleryHeroTint(onAmbientTintResolved, item)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ambientHeroGlow(tint = ambientGlowTint, alpha = 0.14f)
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topContentInset + 16.dp,
                bottom = 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
    ) {
        val canReadImages = detail.pageCount > 0 || detail.pages.isNotEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            GalleryTitleAndCover(
                uiState, detail, onOpenReader, onOpenResumeTarget, onOpenAuthor, onLongPressAuthor,
                item, primaryAuthor, coverAspect, ratingVal, dateLabelVal, languageVal,
                sizeLabelVal, downloadVal, progressVal, canReadImages,
            )
            GalleryReadActions(uiState, detail, onOpenReader, onOpenResumeTarget)
        }

        GallerySecondaryAuthorsRow(detail.authors, onOpenAuthor, onLongPressAuthor)

        GalleryLibraryActions(
            uiState, detail, onToggleWatchLater, onToggleFavorite, onToggleLike,
            onToggleSeriesFollow, onOpenShelfPicker, onFindSameWork, onOpenDownloadSheet,
            onExportCbz, item,
        )
    }
}

/** 次要作者列表：主作者之外的其余作者以筛选胶囊横排展示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GallerySecondaryAuthorsRow(
    authors: List<AuthorRef>,
    onOpenAuthor: (AuthorRef) -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit,
) {
    if (authors.size <= 1) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        authors.drop(1).forEach { author ->
            RavenCompactTagPill(
                label = author.name,
                leadingIcon = RavenIcons.Outlined.Person,
                onClick = { onOpenAuthor(author) },
                onLongClick = { onLongPressAuthor(author) },
            )
        }
    }
}
