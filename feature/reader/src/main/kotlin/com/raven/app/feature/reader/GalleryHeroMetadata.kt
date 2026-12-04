@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import java.util.Locale

@Composable
internal fun GalleryAuthorLink(
    onOpenAuthor: (AuthorRef) -> Unit,
    onLongPressAuthor: (AuthorRef) -> Unit,
    primaryAuthor: AuthorRef?,
) {
    if (primaryAuthor != null && primaryAuthor.name.isNotBlank()) {
        RavenCompactTagPill(
            label = primaryAuthor.name,
            leadingIcon = RavenIcons.Outlined.Person,
            onClick = { onOpenAuthor(primaryAuthor) },
            onLongClick = { onLongPressAuthor(primaryAuthor) },
        )
    }
}

@Composable
internal fun GalleryFacts(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    ratingVal: Float?,
    dateLabelVal: String?,
    languageVal: String?,
    sizeLabelVal: String?,
    downloadVal: DownloadItem?,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenStatusPill(
            text = uiState.siteDisplayName,
            tone = if (uiState.isLocal) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
            tabular = false,
        )
        if (detail.pageCount > 0) {
            RavenStatusPill(
                text = "${detail.pageCount} 页",
                tone = RavenStatusTone.NEUTRAL,
            )
        }
        if (ratingVal != null && ratingVal > 0f) {
            RavenStatusPill(
                text = String.format(Locale.US, "%.1f", ratingVal),
                icon = RavenIcons.Filled.Star,
                tone = RavenStatusTone.WARNING,
            )
        }
        if (!languageVal.isNullOrBlank()) {
            RavenStatusPill(
                text = languageVal,
                tone = RavenStatusTone.NEUTRAL,
                tabular = false,
            )
        }
        if (!dateLabelVal.isNullOrBlank()) {
            RavenStatusPill(
                text = dateLabelVal,
                tone = RavenStatusTone.NEUTRAL,
            )
        }
        if (!sizeLabelVal.isNullOrBlank()) {
            RavenStatusPill(
                text = sizeLabelVal,
                tone = RavenStatusTone.NEUTRAL,
            )
        }
        if (uiState.isOfflineComplete || downloadVal?.status == DownloadStatus.COMPLETED) {
            RavenStatusPill(
                text = "已离线",
                icon = RavenIcons.Outlined.OfflinePin,
                tone = RavenStatusTone.SUCCESS,
                tabular = false,
            )
        } else if (downloadVal != null && downloadVal.status == DownloadStatus.DOWNLOADING) {
            RavenStatusPill(
                text = "下载中 ${downloadVal.completedUnits}/${downloadVal.totalUnits}",
                tone = RavenStatusTone.ACCENT,
            )
        }
    }
}
