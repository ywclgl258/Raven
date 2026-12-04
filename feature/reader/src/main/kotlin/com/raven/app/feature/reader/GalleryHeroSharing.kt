package com.raven.app.feature.reader

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf

@Composable
internal fun GalleryShareActions(
    uiState: GalleryDetailUiState,
    onFindSameWork: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
    hasCrossSiteCandidate: Boolean,

    ) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!uiState.isLocal) {
            val isDownloaded = uiState.isOfflineComplete ||
                uiState.activeDownload?.status == DownloadStatus.COMPLETED
            FrostedHeroActionButton(
                label = if (isDownloaded) "已下载" else "下载",
                active = isDownloaded,
                onClick = onOpenDownloadSheet,
                modifier = Modifier.weight(1f),
            ) { tint, iconModifier ->
                RavenMorphIcon(
                    glyph = if (isDownloaded) RavenMorphIcons.DownloadDone else RavenMorphIcons.Download,
                    contentDescription = if (isDownloaded) "已下载" else "下载",
                    tint = tint,
                    size = 20.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                    modifier = iconModifier,
                )
            }
        }
        FrostedHeroActionButton(
            icon = RavenIcons.Outlined.Archive,
            label = "导出 CBZ",
            active = false,
            enabled = !uiState.isExporting,
            onClick = onExportCbz,
            modifier = Modifier.weight(1f),
        )
        if (hasCrossSiteCandidate) {
            FrostedHeroActionButton(
                icon = RavenIcons.Outlined.TravelExplore,
                label = "跨站搜同作",
                active = false,
                onClick = onFindSameWork,
                modifier = Modifier
                    .weight(1f)
                    .testTag(ReaderTestTags.GALLERY_ACTION_FIND_SAME_WORK)
        )
        }
        FrostedHeroActionButton(
            icon = RavenIcons.Outlined.OpenInBrowser,
            label = "浏览器打开",
            active = false,
            onClick = { openWorkUrlInBrowser(context, uiState.detail?.item?.url) },
            modifier = Modifier.weight(1f),
        )
    }

    }


@Composable
internal fun GalleryLibraryActions(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onFindSameWork: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
    item: MediaItem,

) {
    val inCustomShelf = uiState.containingShelfIds.any { it != Shelf.WATCH_LATER_ID }
    val hasCrossSiteCandidate = item.title.isNotBlank() ||
        item.author?.name?.isNotBlank() == true ||
        detail.authors.any { it.name.isNotBlank() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 稍后看只对视频成立：漫画/写真有阅读进度与追更，再加一个稍后看只会重复。
            GalleryCollectionActions(
                uiState, onToggleWatchLater, onToggleFavorite, onOpenShelfPicker, item,
                inCustomShelf,
            )
            GalleryFollowActions(uiState, onToggleLike, onToggleSeriesFollow)
        }

        GalleryShareActions(uiState, onFindSameWork, onOpenDownloadSheet, onExportCbz, hasCrossSiteCandidate)
    }
}

internal fun openWorkUrlInBrowser(context: android.content.Context, url: String?) {
    if (url.isNullOrBlank()) return
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply { data = android.net.Uri.parse(url) }
    if (intent.resolveActivity(context.packageManager) != null) {
        context.startActivity(intent)
    }
}
