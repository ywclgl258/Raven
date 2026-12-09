package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.icon.RavenIcons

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
        text = label,
        onClick = onClick,
        leadingIcon = icon,
        emphasized = highlighted,
        modifier = Modifier.semantics { contentDescription = "$onClickLabel，$label" },
    )
}

/**
 * 音声详情页统一单行操作栏（<= 5 槽）：片单 / 下载 / DLsite / 歌词 / 更多，
 * 其余次要调节统一收敛进「更多」分组 BottomSheet，遵循 v3.2 第 8.3 节操作分级规范。
 */
@Composable
internal fun AudioWorkDetailActionBar(
    ui: AudioWorkUiState,
    canDownloadAudio: Boolean,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dlsiteCode = DlsiteWorkIds.extractProductCode(ui.resolvedMediaId)
        ?: DlsiteWorkIds.extractProductCode(ui.detail?.item?.title.orEmpty())
    val hasSubtitles = ui.playbackStreams.any { it.subtitles.isNotEmpty() }
    val actions = buildList {
        add(
            RavenDetailActionItem(
                id = "shelf",
                label = if (ui.containingShelfIds.isNotEmpty()) "已加片单" else "片单",
                icon = if (ui.containingShelfIds.isNotEmpty()) {
                    RavenIcons.Filled.CollectionsBookmark
                } else {
                    RavenIcons.Outlined.CollectionsBookmark
                },
                active = ui.containingShelfIds.isNotEmpty(),
                onClick = { onOpenSheet(AudioWorkSheet.ShelfPicker) },
            ),
        )
        if (canDownloadAudio) {
            add(
                RavenDetailActionItem(
                    id = "download",
                    label = "下载",
                    icon = RavenIcons.Outlined.Download,
                    onClick = { onOpenSheet(AudioWorkSheet.Downloads) },
                ),
            )
        }
        if (dlsiteCode != null) {
            add(
                RavenDetailActionItem(
                    id = "dlsite",
                    label = "DLsite",
                    icon = RavenIcons.Outlined.Public,
                    onClick = { onOpenSheet(AudioWorkSheet.DlsiteDetail) },
                ),
            )
        }
        if (hasSubtitles) {
            add(
                RavenDetailActionItem(
                    id = "lyrics",
                    label = "歌词",
                    icon = RavenIcons.Outlined.Subtitles,
                    onClick = onOpenLyrics,
                ),
            )
        }
        add(
            RavenDetailActionItem(
                id = "more",
                label = "更多",
                icon = RavenIcons.Outlined.MoreVert,
                onClick = { onOpenSheet(AudioWorkSheet.MoreActions) },
            ),
        )
    }
    RavenDetailActionBar(actions = actions, modifier = modifier)
}
