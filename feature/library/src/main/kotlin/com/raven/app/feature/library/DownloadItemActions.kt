package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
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

internal fun showsDownloadCoverPrimaryAction(status: DownloadStatus): Boolean =
    status != DownloadStatus.COMPLETED

@Composable
internal fun DownloadPosterActions(
    item: DownloadItem,
    onPrimaryClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        if (showsDownloadCoverPrimaryAction(item.status)) {
            DownloadCoverAction(
                icon = downloadPrimaryIcons.getValue(item.status),
                label = item.primaryActionLabel(),
                tint = colors.inkPrimary,
                endPadding = 0.dp,
                onClick = onPrimaryClick,
            )
        }
        DownloadCoverAction(
            icon = RavenIcons.Outlined.MoreVert,
            label = stringResource(R.string.library_download_more),
            tint = colors.inkPrimary,
            endPadding = 7.dp,
            onClick = onMenuClick,
        )
    }
}

@Composable
private fun DownloadCoverAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    endPadding: Dp,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val backdrop = if (LocalReduceTransparency.current) colors.surface1 else colors.frostedFallbackScrim
    Box(
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = label,
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        contentAlignment = Alignment.BottomEnd,
    ) {
        Box(
            modifier = Modifier
                .padding(end = endPadding, bottom = 7.dp)
                .size(30.dp)
                .ravenSpringPress(interactionSource = interactionSource)
                .clip(CircleShape)
                .ravenInteractiveLight(
                    interactionSource = interactionSource,
                    shape = CircleShape,
                    glowColor = colors.interactiveGlow,
                )
                .background(backdrop)
                .border(0.5.dp, colors.rimHighlight, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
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
