package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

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
        highlighted = uiState.sessionUserSpeed != null || uiState.effectivePlaybackSpeed != 1.0f || uiState.isTemporarySpeedLocked,
        onClick = onOpenSpeedSheet,
        actionLabel = "更改播放速度",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SPEED_PILL),
    )

    PlayerMiniControlPill(
        text = uiState.activeQualityLabel,
        highlighted = uiState.isOffline || uiState.isLocal,
        enabled = uiState.canChooseQuality,
        onClick = onOpenQualitySheet,
        actionLabel = "更改画质",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_BOTTOM_QUALITY_PILL),
    )

    RavenIconButton(
        onClick = onToggleFullscreen,
        modifier = Modifier
            .ravenSquashPress()
            .testTag(PlayerTestTags.PLAYER_FULLSCREEN_BUTTON),
        contentDescription = if (uiState.isFullscreen) "退出全屏" else "全屏",
    ) {
        RavenMorphIcon(
            glyph = if (uiState.isFullscreen) {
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

@OptIn(ExperimentalLayoutApi::class)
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
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .ravenSquashPress()
                .testTag(PlayerTestTags.PLAYER_PLAY_PAUSE),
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

        val timeText = "${RavenFormatters.formatDurationMs(displayedPositionMs)} / " +
            if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--"
        Text(
            text = timeText,
            style = RavenTabularTextStyle.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
            modifier = Modifier.testTag(PlayerTestTags.PLAYER_TIME_LABEL),
        )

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
