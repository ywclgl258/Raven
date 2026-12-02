package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun TabletopTransportRow(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onSeekByStep: (Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        RavenIconButton(onClick = { onSeekByStep(false) }, contentDescription = "快退") {
            Icon(
                imageVector = RavenIcons.Filled.FastRewind,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(colors.crimson)
                .ravenSpringPress()
                .clickable(role = Role.Button, onClick = onTogglePlayPause),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = when {
                    uiState.isEnded -> RavenMorphIcons.Replay
                    uiState.isPlaying -> RavenMorphIcons.Pause
                    else -> RavenMorphIcons.Play
                },
                contentDescription = if (uiState.isPlaying && !uiState.isEnded) "暂停" else "播放",
                tint = colors.inkPrimary,
                size = 26.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }
        RavenIconButton(onClick = { onSeekByStep(true) }, contentDescription = "快进") {
            Icon(
                imageVector = RavenIcons.Filled.FastForward,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}
