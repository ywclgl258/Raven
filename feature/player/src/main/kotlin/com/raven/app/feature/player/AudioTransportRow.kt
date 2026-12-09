package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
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
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress

private val AUDIO_TRANSPORT_TOUCH_TARGET = 48.dp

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
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(AUDIO_TRANSPORT_TOUCH_TARGET)
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            tint = if (enabled) colors.inkPrimary else colors.inkTertiary,
            modifier = Modifier.size(22.dp),
        )
    }
}
