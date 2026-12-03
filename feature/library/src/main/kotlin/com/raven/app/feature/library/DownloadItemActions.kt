package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

@Composable
internal fun DownloadPrimaryGlyph(status: DownloadStatus, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    Icon(
        imageVector = when (status) {
            DownloadStatus.COMPLETED -> RavenIcons.Filled.OfflinePin
            DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.RETRY_WAIT -> RavenIcons.Outlined.Pause
            DownloadStatus.PAUSED -> RavenIcons.Outlined.PlayArrow
            DownloadStatus.FAILED, DownloadStatus.CANCELLED -> RavenIcons.Outlined.Refresh
        },
        contentDescription = null,
        tint = if (status == DownloadStatus.COMPLETED) colors.success else colors.inkPrimary,
        modifier = modifier.size(30.dp).background(colors.surface2, CircleShape).padding(6.dp),
    )
}

@Composable
internal fun DownloadOverflowAction(onClick: () -> Unit) {
    RavenIconButton(
        icon = RavenIcons.Outlined.MoreVert,
        contentDescription = stringResource(R.string.library_download_more),
        onClick = onClick,
        tint = LocalRavenColors.current.inkSecondary,
        iconSize = 18.dp,
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRowProgress(
    item: DownloadItem,
) {
    val colors = LocalRavenColors.current
    if (item.status != DownloadStatus.COMPLETED) {
        if (item.progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = item.progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.PillShape),
            )
        } else if (item.status == DownloadStatus.DOWNLOADING) {
            RavenLinearProgress(
                color = colors.crimson,
                trackColor = colors.inkPrimary.copy(alpha = 0.22f),
                height = 3.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.PillShape),
            )
        }
    }
}
