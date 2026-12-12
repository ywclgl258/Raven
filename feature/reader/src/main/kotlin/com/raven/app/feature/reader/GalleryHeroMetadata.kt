package com.raven.app.feature.reader

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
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

/**
 * Hero 元数据行（DESIGN_SYSTEM v3.2 §8.2 信息密度预算）。
 *
 * 胶囊 ≤3，优先级：站点名 > 已离线·下载中 > 页数 > 评分；紧凑文本 ≤3，优先级：语言 > 日期 > 大小。
 * 评分排在胶囊预算之外，由 [RavenMetadataRow] 降级为紧凑文本而不是被丢弃，信息一条不丢。
 */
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
    val pills = buildList {
        add(
            RavenMetadataPill(
                text = uiState.siteDisplayName,
                tone = if (uiState.isLocal) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                tabular = false,
            ),
        )
        if (uiState.isOfflineComplete || downloadVal?.status == DownloadStatus.COMPLETED) {
            add(
                RavenMetadataPill(
                    text = "已离线",
                    icon = RavenIcons.Outlined.OfflinePin,
                    tone = RavenStatusTone.SUCCESS,
                    tabular = false,
                ),
            )
        } else if (downloadVal != null && downloadVal.status == DownloadStatus.DOWNLOADING) {
            add(
                RavenMetadataPill(
                    text = "下载中 ${downloadVal.completedUnits}/${downloadVal.totalUnits}",
                    tone = RavenStatusTone.ACCENT,
                ),
            )
        }
        if (detail.pageCount > 0) {
            add(RavenMetadataPill(text = "${detail.pageCount} 页", tone = RavenStatusTone.NEUTRAL))
        }
        if (ratingVal != null && ratingVal > 0f) {
            add(
                RavenMetadataPill(
                    text = String.format(Locale.US, "评分 %.1f", ratingVal),
                    icon = RavenIcons.Filled.Star,
                    tone = RavenStatusTone.WARNING,
                ),
            )
        }
    }
    val details = listOfNotNull(
        languageVal?.takeIf { it.isNotBlank() },
        dateLabelVal?.takeIf { it.isNotBlank() },
        sizeLabelVal?.takeIf { it.isNotBlank() },
    )
    RavenMetadataRow(
        pills = pills,
        details = details,
        modifier = Modifier.fillMaxWidth(),
    )
}
