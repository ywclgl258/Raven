package com.raven.app.feature.player

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun PlayerAudioTrackOptions(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectAudioTrack: (Int, Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    if (uiState.audioTracks.isNotEmpty()) {
        RavenGroupedSection(title = "音轨") {
            uiState.audioTracks.forEachIndexed { idx, track ->
                if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = track.label,
                    subtitle = track.language?.takeIf { it.isNotBlank() },
                    icon = if (track.selected) RavenIcons.Filled.Audiotrack else RavenIcons.Outlined.Audiotrack,
                    iconTint = if (track.selected) colors.crimson else colors.inkPrimary,
                    trailingContent = if (track.selected) {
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
                        onSelectAudioTrack(track.groupIndex, track.trackIndex)
                        onDismiss()
                    },
                )
            }
        }
    }
}
