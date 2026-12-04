@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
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
    val colors = LocalRavenColors.current
    if (primaryAuthor != null && primaryAuthor.name.isNotBlank()) {
        Row(
            modifier = Modifier
                // 48 dp 最小触控热区：外层承接点击，视觉胶囊保持紧凑
                .heightIn(min = 48.dp)
                .clip(RavenShapes.PillShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                .combinedClickable(
                    role = Role.Button,
                    onClick = { onOpenAuthor(primaryAuthor) },
                    onLongClick = { onLongPressAuthor(primaryAuthor) },
                )
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {

            Icon(
                imageVector = RavenIcons.Outlined.Person,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = primaryAuthor.name,
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
