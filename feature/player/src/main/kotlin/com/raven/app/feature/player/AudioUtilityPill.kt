package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

/** 紧凑胶囊：外层 48 dp 触控热区，内层视觉胶囊保持紧凑。 */
@Composable
internal fun AudioUtilityPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    RavenCompactActionPill(
        text = label, onClick = onClick, leadingIcon = icon, emphasized = highlighted,
        modifier = Modifier.semantics { contentDescription = "$onClickLabel，$label" },
    )
}

/** 音声底部次要操作条：片单 / 均衡器 / 歌词 / 停止 / 下载 / DLsite 详情。 */
@Composable
internal fun AudioWorkSecondaryActions(
    onOpenShelfPicker: () -> Unit,
    onStopPlayback: (() -> Unit)?,
    onOpenDownloads: (() -> Unit)? = null,
    onOpenEqualizer: (() -> Unit)? = null,
    onOpenLyrics: (() -> Unit)? = null,
    onOpenDlsiteDetail: (() -> Unit)? = null,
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
        if (onOpenEqualizer != null) {
            RavenIconButton(onClick = onOpenEqualizer, contentDescription = "均衡器") {
                Icon(RavenIcons.Outlined.GraphicEq, contentDescription = null, tint = colors.inkSecondary)
            }
        }
        if (onOpenLyrics != null) {
            RavenIconButton(onClick = onOpenLyrics, contentDescription = "全屏歌词") {
                Icon(RavenIcons.Outlined.Subtitles, contentDescription = null, tint = colors.inkSecondary)
            }
        }
        if (onStopPlayback != null) {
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
        if (onOpenDlsiteDetail != null) {
            RavenIconButton(
                onClick = onOpenDlsiteDetail,
                contentDescription = "查看 DLsite 作品详情",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Public,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
    }
}
