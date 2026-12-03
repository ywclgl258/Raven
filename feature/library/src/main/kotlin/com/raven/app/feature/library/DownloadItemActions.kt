package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

private val downloadPrimaryIcons = mapOf(
    DownloadStatus.COMPLETED to RavenIcons.Filled.OfflinePin,
    DownloadStatus.DOWNLOADING to RavenIcons.Outlined.Pause,
    DownloadStatus.QUEUED to RavenIcons.Outlined.Pause,
    DownloadStatus.RETRY_WAIT to RavenIcons.Outlined.Pause,
    DownloadStatus.PAUSED to RavenIcons.Outlined.PlayArrow,
    DownloadStatus.FAILED to RavenIcons.Outlined.Refresh,
    DownloadStatus.CANCELLED to RavenIcons.Outlined.Refresh,
)

@Composable
internal fun DownloadPrimaryGlyph(status: DownloadStatus, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    Icon(
        imageVector = downloadPrimaryIcons.getValue(status),
        contentDescription = null,
        tint = if (status == DownloadStatus.COMPLETED) colors.success else colors.inkPrimary,
        modifier = modifier.size(30.dp).background(colors.surface2, CircleShape).padding(6.dp),
    )
}

@Composable
internal fun DownloadPosterActions(
    item: DownloadItem,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(modifier = modifier) {
        DownloadCoverAction(
            icon = downloadPrimaryIcons.getValue(item.status),
            label = item.primaryActionLabel(),
            tint = if (item.status == DownloadStatus.COMPLETED) colors.success else colors.inkPrimary,
            onClick = onPrimaryClick,
        )
        DownloadCoverAction(
            icon = RavenIcons.Outlined.MoreVert,
            label = stringResource(R.string.library_download_more),
            tint = colors.inkPrimary,
            onClick = onMenuClick,
        )
    }
}

@Composable
private fun DownloadCoverAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    val colors = LocalRavenColors.current
    val backdrop = if (LocalReduceTransparency.current) colors.surface1 else colors.frostedFallbackScrim
    RavenIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        contentDescription = label,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(26.dp)
                .background(backdrop, CircleShape)
                .border(0.5.dp, colors.rimHighlight, CircleShape)
                .padding(5.dp),
        )
    }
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
