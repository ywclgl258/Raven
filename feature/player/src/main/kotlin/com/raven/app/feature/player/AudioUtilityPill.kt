package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

/** 紧凑胶囊：外层 48 dp 触控热区，内层视觉胶囊保持紧凑。 */
@Composable
internal fun AudioUtilityPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor = if (highlighted) colors.crimson else colors.inkSecondary
    Row(
        modifier = Modifier
            // 48 dp 最小触控热区：外层承接点击，内层视觉胶囊保持紧凑
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RavenShapes.PillShape)
            .background(if (highlighted) colors.crimson.copy(alpha = 0.12f) else colors.surface2)
            .border(
                width = 0.5.dp,
                color = if (highlighted) colors.crimson.copy(alpha = 0.35f) else colors.hairline,
                shape = RavenShapes.PillShape,
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button, onClickLabel = onClickLabel) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = if (highlighted) colors.crimson else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 音声底部次要操作条：片单 / 停止 / 下载 / 播放列表。 */
@Composable
internal fun AudioWorkSecondaryActions(
    onOpenShelfPicker: () -> Unit = {},
    onStopPlayback: () -> Unit = {},
    onOpenDownloads: (() -> Unit)? = null,
    onOpenPlaylist: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenIconButton(
            onClick = onOpenShelfPicker,
            contentDescription = "加入片单",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.CollectionsBookmark,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
        RavenIconButton(
            onClick = onStopPlayback,
            contentDescription = "停止音声播放",
        ) {
            Icon(
                imageVector = RavenIcons.Filled.StopCircle,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
        if (onOpenDownloads != null) {
            RavenIconButton(
                onClick = onOpenDownloads,
                contentDescription = stringResource(R.string.audio_download_title),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Download,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
        RavenIconButton(
            onClick = onOpenPlaylist,
            contentDescription = "打开播放列表",
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.QueueMusic,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
}