package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

@Composable
private fun PlayerTimelineModeActions(
    uiState: PlayerUiState,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val colors = LocalRavenColors.current

    PlayerMiniControlPill(
        text = uiState.activeSpeedLabel,
        highlighted = uiState.local.sessionUserSpeed != null || uiState.effectivePlaybackSpeed != 1.0f || uiState.local.isTemporarySpeedLocked,
        onClick = onOpenSpeedSheet,
        actionLabel = "更改播放速度",
        modifier = Modifier.widthIn(max = 84.dp).testTag(PlayerTestTags.PLAYER_SPEED_PILL),
    )

    PlayerMiniControlPill(
        text = uiState.activeQualityLabel,
        highlighted = uiState.isOffline || uiState.isLocal,
        enabled = uiState.canChooseQuality,
        onClick = onOpenQualitySheet,
        actionLabel = "更改画质",
        modifier = Modifier.widthIn(max = 96.dp).testTag(PlayerTestTags.PLAYER_BOTTOM_QUALITY_PILL),
    )

    RavenIconButton(
        onClick = onToggleFullscreen,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(PlayerTestTags.PLAYER_FULLSCREEN_BUTTON),
        contentDescription = if (uiState.local.isFullscreen) "退出全屏" else "全屏",
    ) {
        RavenMorphIcon(
            glyph = if (uiState.local.isFullscreen) {
                RavenMorphIcons.FullscreenExit
            } else {
                RavenMorphIcons.FullscreenEnter
            },
            contentDescription = null,
            tint = colors.inkPrimary,
            size = 24.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
    }
}

@Composable
internal fun PlayerTimelineActions(
    uiState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onOpenAbLoopSheet: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    durationMs: Long,
    displayedPositionMs: Long,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        RavenIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_PLAY_PAUSE),
            contentDescription = when {
                uiState.isEnded -> "重新播放"
                uiState.isPlaying -> "暂停"
                else -> "播放"
            },
        ) {
            RavenMorphIcon(
                glyph = when {
                    uiState.isEnded -> RavenMorphIcons.Replay
                    uiState.isPlaying -> RavenMorphIcons.Pause
                    else -> RavenMorphIcons.Play
                },
                contentDescription = null,
                tint = colors.inkPrimary,
                size = 24.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }

        PlayerTimelineTime(displayedPositionMs, durationMs, Modifier.weight(1f))

        if (uiState.loopRange.hasStart) {
            PlayerMiniControlPill(
                text = if (uiState.loopRange.isActive) "A-B" else "A",
                highlighted = true,
                onClick = onOpenAbLoopSheet,
                actionLabel = "设置 A-B 循环",
                enabled = true,
            )
        }

        PlayerTimelineModeActions(uiState, onOpenSpeedSheet, onOpenQualitySheet, onToggleFullscreen)
    }
}

@Composable
private fun PlayerTimelineTime(positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    val elapsed = RavenFormatters.formatDurationMs(positionMs)
    val duration = if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--"
    val fullTime = "$elapsed / $duration"
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.testTag(PlayerTestTags.PLAYER_TIME_LABEL)) {
        val textWidth = measurer.measure(fullTime, style = RavenTabularMediumTextStyle, maxLines = 1).size.width
        val fits = textWidth <= constraints.maxWidth
        Text(
            text = if (fits) fullTime else elapsed,
            style = RavenTabularMediumTextStyle,
            color = LocalRavenColors.current.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics { contentDescription = fullTime },
        )
    }
}
