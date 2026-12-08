package com.raven.app.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenMenu
import com.raven.app.core.designsystem.component.RavenMenuAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

/**
 * 目录切换胶囊 + 下拉菜单：窄屏自动降级为底部 Sheet（[RavenMenu]）。
 *
 * 胶囊显示当前内容目录（默认即基础音频目录），点击即可在「全部 / 各内容目录」之间一键切换，
 * 不必在长音轨列表中来回滚动寻找目录芯片。
 */
@Composable
internal fun AudioFolderMenu(
    folders: List<String>,
    selectedFolder: String?,
    trackCount: Int,
    onSelectFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (folders.size < 2) return
    val colors = LocalRavenColors.current
    var expanded by remember { mutableStateOf(false) }
    val allCount = trackCount
    val actions = remember(folders, selectedFolder, trackCount) {
        buildList {
            add(
                RavenMenuAction(
                    label = "全部音轨（$allCount）",
                    icon = if (selectedFolder == null) RavenIcons.Outlined.Check else null,
                    onClick = { onSelectFolder(null) },
                ),
            )
            folders.forEach { folder ->
                add(
                    RavenMenuAction(
                        label = folder,
                        icon = if (folder == selectedFolder) RavenIcons.Outlined.Check else null,
                        onClick = { onSelectFolder(folder) },
                    ),
                )
            }
        }
    }
    Box(modifier = modifier) {
        RavenCompactActionPill(
            text = selectedFolder ?: "全部",
            onClick = { expanded = true },
            leadingIcon = RavenIcons.Outlined.FolderOpen,
            emphasized = false,
            modifier = Modifier,
        )
        RavenMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            actions = actions,
            title = "选择音频目录",
        )
    }
}

/** 当前目录下的可见音轨；[selectedFolder] 为 `null` 时返回全部。 */
internal fun filterAudioTracks(
    tracks: List<AudioTrackEntry>,
    selectedFolder: String?,
): List<AudioTrackEntry> = if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }

/** 目录筛选状态文案：`基础目录名 · N 轨`。 */
internal fun audioFolderSummary(selectedFolder: String?, visibleCount: Int): String =
    if (selectedFolder == null) "全部音轨 · $visibleCount" else "$selectedFolder · $visibleCount 轨"
