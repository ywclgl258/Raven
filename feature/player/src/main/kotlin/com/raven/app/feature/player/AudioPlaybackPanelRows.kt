package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun AudioExpandedControls(
    ui: AudioWorkUiState,
    panel: AudioPanelDerivedState,
    onCollapse: () -> Unit,
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
    footer: (@Composable () -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        AudioExpandedHeaderRow(ui = ui, panel = panel, onCollapse = onCollapse)
        AudioTrackSubtitles(ui)
        AudioProgressBar(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioTransportRow(
            active = panel.active, isPlaying = panel.isPlaying, isBuffering = panel.isBuffering,
            isEnded = panel.isEnded, hasStreams = panel.hasStreams,
            canSeekBack = panel.canSeekBack, canSeekForward = panel.canSeekForward,
            multiTrack = panel.trackCount > 1, canPrev = panel.canPrev, canNext = panel.canNext,
            seekStepMs = ui.audioSeekStepSeconds * 1_000L,
            onPrimaryPlayPause = onPrimaryPlayPause, onSeekBy = onSeekBy,
            onPrev = onPrevTrack, onNext = onNextTrack,
        )
        Spacer(modifier = Modifier.height(8.dp))
        AudioPanelFooterRow(
            repeatMode = ui.repeatMode, shuffleMode = ui.shuffleMode,
            speed = ui.effectiveSpeed, sleepTimer = ui.sleepTimer, trackCount = panel.trackCount,
            onCycleRepeatMode = onCycleRepeatMode, onToggleShuffle = onToggleShuffle,
            onOpenSpeedSheet = onOpenSpeedSheet, onOpenSleepTimerSheet = onOpenSleepTimerSheet,
            onOpenPlaylist = onOpenPlaylist,
        )
        footer?.invoke()
    }
}

@Composable
private fun AudioExpandedHeaderRow(
    ui: AudioWorkUiState,
    panel: AudioPanelDerivedState,
    onCollapse: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (panel.statusLine != null) {
                Text(
                    text = panel.statusLine,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    color = if (panel.active) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ui.hasOtherActiveAudio) {
                Text(
                    text = "其他作品正在后台播放 · 点击播放将切换",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RavenIconButton(
            onClick = onCollapse,
            contentDescription = "收起播放控制",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}

@Composable
internal fun AudioCompactControlRow(
    panel: AudioPanelDerivedState,
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNextTrack: () -> Unit,
    onExpand: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AudioCompactPlayPauseControl(
            active = panel.active,
            isPlaying = panel.isPlaying,
            isBuffering = panel.isBuffering,
            isEnded = panel.isEnded,
            hasStreams = panel.hasStreams,
            onPrimaryPlayPause = onPrimaryPlayPause,
        )
        AudioCompactProgress(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
            modifier = Modifier.weight(1f),
        )
        if (panel.trackCount > 1) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipNext,
                label = "下一轨",
                enabled = panel.canNext,
                onClick = onNextTrack,
            )
        }
        RavenIconButton(
            onClick = onExpand,
            contentDescription = "展开播放控制",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.ExpandLess,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun AudioCompactProgress(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    RavenSlider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = {
            dragging = true
            dragPosition = it
        },
        onValueChangeFinished = {
            if (durationMs > 0L && active) onSeekTo((dragPosition * durationMs).toLong())
            dragging = false
        },
        enabled = active && durationMs > 0L,
        activeTrackColor = colors.crimson,
        inactiveTrackColor = colors.surface3,
        modifier = modifier.semantics { contentDescription = "播放进度" },
    )
}
