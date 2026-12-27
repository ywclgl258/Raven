package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenWorkPrimaryAction
import com.raven.app.core.designsystem.component.ravenFavoriteAction
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun AudioPrimaryActionBar(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
    onReload: () -> Unit,
) {
    if (!ui.canControlPlayback && ui.isLoading) {
        RavenCompactBanner(
            message = stringResource(R.string.audio_loading_tracks),
            trailing = { RavenCircularProgress(size = 20.dp) },
        )
        return
    }
    if (!ui.canControlPlayback && ui.loadError != null) {
        AudioInlineErrorBanner(message = ui.loadError, onRetry = onReload)
        return
    }
    val hasStreams = ui.tracks.isNotEmpty()
    val isActive = ui.isLoadedWorkActive
    val isPlaying = isActive && (ui.playback?.isPlaying == true)
    val savedResume = ui.savedResume

    val primaryText = when {
        isPlaying -> "暂停播放"
        isActive -> "继续播放"
        savedResume != null -> {
            val pos = RavenFormatters.formatDurationMs(savedResume.positionMs)
            "继续收听 · 第 ${savedResume.trackIndex + 1} 轨 $pos"
        }
        ui.tracks.size > 1 -> "开始播放 · ${ui.tracks.size} 轨"
        else -> "开始播放"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val restart: (@Composable () -> Unit)? = if (!isActive && savedResume != null && hasStreams) {
            {
                RavenSecondaryButton(
                    text = "从头",
                    onClick = onRestartFromBeginning,
                    size = RavenButtonSize.Large,
                    leadingIcon = RavenIcons.Outlined.RestartAlt,
                )
            }
        } else null
        RavenWorkPrimaryAction(
            text = primaryText,
            onClick = onPrimaryPlayPause,
            modifier = Modifier.testTag("audio_play_action"),
            enabled = ui.canControlPlayback,
            active = isPlaying,
            icon = if (isPlaying) RavenIcons.Filled.Pause else RavenIcons.Filled.PlayArrow,
            secondary = restart,
        )
        if (ui.hasOtherActiveAudio) {
            RavenCompactBanner(
                message = "其他作品正在后台播放",
                tone = RavenStatusTone.NEUTRAL,
                icon = RavenIcons.Outlined.Headphones,
            )
        }
    }
}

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
 * 音声详情页统一单行操作栏（<= 5 槽）：收藏 / 下载 / DLsite / 歌词 / 更多，
 * 其余次要调节统一收敛进「更多」分组 BottomSheet，遵循 v3.2 第 8.3 节操作分级规范。
 */
@Composable
internal fun AudioWorkDetailActionBar(
    ui: AudioWorkUiState,
    canDownloadAudio: Boolean,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onOpenLyrics: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dlsiteCode = DlsiteWorkIds.extractProductCode(ui.resolvedMediaId)
        ?: DlsiteWorkIds.extractProductCode(ui.detail?.item?.title.orEmpty())
    val hasSubtitles = ui.playbackStreams.any { it.subtitles.isNotEmpty() }
    val actions = buildList {
        add(ravenFavoriteAction(ui.isFavorite, onToggleFavorite))
        if (canDownloadAudio || ui.completedDownload != null) {
            add(
                RavenDetailActionItem(
                    id = "download",
                    label = if (ui.completedDownload != null) "已下载" else "下载",
                    active = ui.completedDownload != null,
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
