package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlin.math.sin

private const val AUDIO_TRANSPORT_BREATHE_SPEED = 1.6f
private val AUDIO_TRANSPORT_TOUCH_TARGET = 48.dp

@Composable
private fun AudioPlayPauseControl(
    active: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    onPrimaryPlayPause: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val enabled = active || hasStreams
    val motionReduced = LocalMotionReduced.current
    val ambientTime = rememberRavenAmbientTime(
        enabled = isPlaying && !motionReduced,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
    )
    val glowAlpha = if (isPlaying && !motionReduced) {
        0.26f + 0.16f * sin(ambientTime.value * AUDIO_TRANSPORT_BREATHE_SPEED)
    } else {
        0.22f
    }
    AudioPlayPauseCircle(
        size = 58.dp,
        iconSize = 24.dp,
        spinnerSize = 44.dp,
        spinnerStroke = 2.dp,
        borderWidth = 0.75.dp,
        shadowElevation = if (enabled) 12.dp else 0.dp,
        glowAlpha = glowAlpha,
        containerColor = when {
            !enabled -> colors.surface2
            isPlaying -> colors.crimsonFill
            else -> colors.primaryCtaContainer
        },
        iconTint = when {
            !enabled -> colors.inkTertiary
            isPlaying -> colors.onCrimsonFill
            else -> colors.primaryCtaInk
        },
        enabled = enabled,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isEnded = isEnded,
        onPrimaryPlayPause = onPrimaryPlayPause,
    )
}

/** 极简播放条的紧凑播放/暂停键：40dp 实体圆钮，消除玻璃套玻璃。 */
@Composable
internal fun AudioCompactPlayPauseControl(
    active: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    onPrimaryPlayPause: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val enabled = active || hasStreams
    AudioPlayPauseCircle(
        size = 40.dp,
        iconSize = 18.dp,
        spinnerSize = 28.dp,
        spinnerStroke = 1.5.dp,
        borderWidth = 0.5.dp,
        shadowElevation = 0.dp,
        glowAlpha = 0f,
        containerColor = when {
            !enabled -> colors.surface1
            isPlaying -> colors.crimsonFill
            else -> colors.surface2
        },
        iconTint = when {
            !enabled -> colors.inkTertiary
            isPlaying -> colors.onCrimsonFill
            else -> colors.inkPrimary
        },
        enabled = enabled,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isEnded = isEnded,
        onPrimaryPlayPause = onPrimaryPlayPause,
    )
}

@Composable
private fun AudioPlayPauseCircle(
    size: Dp,
    iconSize: Dp,
    spinnerSize: Dp,
    spinnerStroke: Dp,
    borderWidth: Dp,
    shadowElevation: Dp,
    glowAlpha: Float,
    containerColor: Color,
    iconTint: Color,
    enabled: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    onPrimaryPlayPause: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val borderColor = if (isPlaying) colors.lightRimTop else colors.hairline

    Box(
        modifier = Modifier
            .size(size)
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = CircleShape,
                        ambientColor = colors.crimson.copy(alpha = glowAlpha),
                        spotColor = colors.crimson.copy(alpha = glowAlpha * 0.8f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(CircleShape)
            .background(containerColor)
            .border(borderWidth, borderColor, CircleShape)
            .semantics {
                contentDescription = when {
                    isEnded -> "重播"
                    isPlaying -> "暂停"
                    else -> "播放"
                }
            }
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onPrimaryPlayPause()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            RavenCircularProgress(
                modifier = Modifier.size(spinnerSize),
                color = iconTint.copy(alpha = 0.85f),
                trackColor = iconTint.copy(alpha = 0.22f),
                strokeWidth = spinnerStroke,
                size = spinnerSize,
            )
        }
        RavenMorphIcon(
            glyph = when {
                isEnded -> RavenMorphIcons.Replay
                isPlaying -> RavenMorphIcons.Pause
                else -> RavenMorphIcons.Play
            },
            size = iconSize,
            tint = iconTint,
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
    capabilities: AudioTransportCapabilities,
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
            enabled = capabilities.canSeekBack,
            onClick = { onSeekBy(-seekStepMs) },
        )
        if (capabilities.multiTrack) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipPrevious,
                label = "上一轨",
                enabled = capabilities.canPrev,
                onClick = onPrev,
            )
        }
        AudioPlayPauseControl(active, isPlaying, isBuffering, isEnded, hasStreams, onPrimaryPlayPause)
        if (capabilities.multiTrack) {
            AudioControlIcon(
                imageVector = RavenIcons.Filled.SkipNext,
                label = "下一轨",
                enabled = capabilities.canNext,
                onClick = onNext,
            )
        }
        AudioControlIcon(
            imageVector = RavenIcons.Filled.FastForward,
            label = "前进${seekStepLabel}秒",
            enabled = capabilities.canSeekForward,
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
