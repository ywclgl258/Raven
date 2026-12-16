package com.raven.app.feature.reader

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenDetailAuthors
import com.raven.app.core.designsystem.component.RavenWorkOverview
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.WorkLayout

/** 图集详情 Hero 的交互回调集合。 */
@Immutable
internal data class GalleryHeroActions(
    val onOpenReader: (startPage: Int, offlineOnly: Boolean) -> Unit,
    val onRead: () -> Unit,
    val onOpenAuthor: (AuthorRef) -> Unit,
    val onLongPressAuthor: (AuthorRef) -> Unit,
    val onToggleWatchLater: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onToggleLike: () -> Unit,
    val onToggleSeriesFollow: () -> Unit,
    val onOpenShelfPicker: () -> Unit,
    val onOpenDownloadSheet: () -> Unit,
    val onExportCbz: () -> Unit,
    val onFindSameWork: () -> Unit,
)

@Composable
internal fun GalleryHeroHeader(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    actions: GalleryHeroActions,
    workLayout: WorkLayout,
    tags: @Composable () -> Unit,
) {
    val item = detail.item
    val status = item.extra["accessLabel"] ?: item.extra["galleryStatus"]
    RavenWorkOverview(
        title = item.title,
        description = detail.description,
        layout = workLayout,
        hasCover = item.coverUrl.isNotBlank(),
        coverAspectRatio = item.coverAspectRatio,
        modifier = Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal),
        cover = { GalleryCover(uiState, detail, actions.onOpenReader, actions.onRead) },
        creators = {
            RavenDetailAuthors(
                authors = detail.authors,
                fallback = item.author,
                onClick = actions.onOpenAuthor,
                requireId = item.extra["tagLinksOnly"] == "true",
                onLongClick = actions.onLongPressAuthor,
            )
        },
        metadata = {
            GalleryFacts(uiState, detail)
            if (!status.isNullOrBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        },
        primaryAction = { GalleryReadActions(uiState, detail, actions.onOpenReader, actions.onRead) },
        actions = {
            GalleryLibraryActions(
                uiState, detail, actions.onToggleWatchLater, actions.onToggleFavorite, actions.onToggleLike,
                actions.onToggleSeriesFollow, actions.onOpenShelfPicker, actions.onFindSameWork,
                actions.onOpenDownloadSheet, actions.onExportCbz, item,
            )
        },
        tags = tags,
    )
}
