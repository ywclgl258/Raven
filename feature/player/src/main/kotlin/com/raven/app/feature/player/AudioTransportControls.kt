package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun AudioPlayPauseControl(
    active: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    onPrimaryPlayPause: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(if (active || hasStreams) colors.crimsonFill else colors.surface2)
            .semantics {
                contentDescription = when {
                    isEnded -> "重播"
                    isPlaying -> "暂停"
                    else -> "播放"
                }
            }
            .ravenSpringPress(interactionSource = interactionSource, enabled = active || hasStreams)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = active || hasStreams, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onPrimaryPlayPause()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            RavenCircularProgress(
                modifier = Modifier.size(50.dp),
                color = colors.inkPrimary.copy(alpha = 0.75f),
                trackColor = colors.inkPrimary.copy(alpha = 0.20f),
                strokeWidth = 2.dp,
                size = 50.dp,
            )
        }
        RavenMorphIcon(
            glyph = when {
                isEnded -> RavenMorphIcons.Replay
                isPlaying -> RavenMorphIcons.Pause
                else -> RavenMorphIcons.Play
            },
            size = 24.dp,
            tint = colors.inkPrimary,
        )
    }
}

@Composable
internal fun AudioTransportRow(
    active: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    canSeekBack: Boolean,
    canSeekForward: Boolean,
    multiTrack: Boolean,
    canPrev: Boolean,
    canNext: Boolean,
    seekStepMs: Long,
    onPrimaryPlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val seekStepLabel = (seekStepMs / 1_000L).toString()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        AudioControlIcon(
            imageVector = RavenIcons.Filled.FastRewind,
            label = "后退${seekStepLabel}秒",
            enabled = canSeekBack,
            onClick = { onSeekBy(-seekStepMs) },
        )
        if (multiTrack) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipPrevious,
                label = "上一轨",
                enabled = canPrev,
                onClick = onPrev,
            )
        }
        AudioPlayPauseControl(active, isPlaying, isBuffering, isEnded, hasStreams, onPrimaryPlayPause)
        if (multiTrack) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipNext,
                label = "下一轨",
                enabled = canNext,
                onClick = onNext,
            )
        }
        AudioControlIcon(
            imageVector = RavenIcons.Filled.FastForward,
            label = "前进${seekStepLabel}秒",
            enabled = canSeekForward,
            onClick = { onSeekBy(seekStepMs) },
        )
    }
}

@Composable
internal fun AudioControlIcon(
    imageVector: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenIconButton(onClick = onClick, enabled = enabled, contentDescription = label) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            tint = if (enabled) colors.inkSecondary else colors.inkTertiary,
        )
    }
}
