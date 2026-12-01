package com.raven.app.feature.player

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun PlayerSubtitleTrackOptions(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectSubtitleTrack: (Int, Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickSubtitle: () -> Unit,
    onSelectExternalSubtitle: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "字幕") {
        RavenGroupedRow(
            title = "加载本地字幕",
            subtitle = "SRT / VTT / ASS / SSA",
            icon = RavenIcons.Outlined.Subtitles,
            onClick = onPickSubtitle,
        )
        uiState.externalSubtitleLabel?.let { label ->
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = label,
                subtitle = "本地字幕",
                icon = if (uiState.externalSubtitleSelected) RavenIcons.Filled.Subtitles else RavenIcons.Outlined.Subtitles,
                trailingContent = if (uiState.externalSubtitleSelected) {
                    { Icon(RavenIcons.Outlined.Check, contentDescription = "已选中", tint = colors.crimson) }
                } else {
                    null
                },
                onClick = onSelectExternalSubtitle,
            )
        }
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "关闭字幕",
            icon = RavenIcons.Outlined.SubtitlesOff,
            iconTint = if (!uiState.subtitlesEnabled) colors.crimson else colors.inkPrimary,
            trailingContent = if (!uiState.subtitlesEnabled) {
                {
                    Icon(
                        imageVector = RavenIcons.Outlined.Check,
                        contentDescription = "已关闭",
                        tint = colors.crimson,
                    )
                }
            } else {
                null
            },
            onClick = {
                onDisableSubtitles()
                onDismiss()
            },
        )
        uiState.subtitleTracks.forEach { track ->
            val selected = track.selected && uiState.subtitlesEnabled && !uiState.externalSubtitleSelected
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = track.label,
                subtitle = track.language?.takeIf { it.isNotBlank() },
                icon = if (selected) RavenIcons.Filled.Subtitles else RavenIcons.Outlined.Subtitles,
                iconTint = if (selected) colors.crimson else colors.inkPrimary,
                trailingContent = if (selected) {
                    {
                        Icon(
                            imageVector = RavenIcons.Outlined.Check,
                            contentDescription = "已选中",
                            tint = colors.crimson,
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    onSelectSubtitleTrack(track.groupIndex, track.trackIndex)
                    onDismiss()
                },
            )
        }
    }
}
