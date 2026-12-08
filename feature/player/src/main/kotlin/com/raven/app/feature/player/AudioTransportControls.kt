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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlin.math.sin

private const val AUDIO_TRANSPORT_BREATHE_SPEED = 1.6f
private val AUDIO_TRANSPORT_TOUCH_TARGET = 48.dp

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
    val enabled = active || hasStreams
    val motionReduced = LocalMotionReduced.current
    val ambientTime = rememberRavenAmbientTime(
        enabled = isPlaying && !motionReduced,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
    )
    val glowAlpha = if (isPlaying && !motionReduced) {
        0.30f + 0.20f * sin(ambientTime.value * AUDIO_TRANSPORT_BREATHE_SPEED)
    } else {
        0.28f
    }
    RavenFrostedBox(
        modifier = Modifier
            .size(66.dp)
            .shadow(
                elevation = 14.dp,
                shape = CircleShape,
                ambientColor = colors.crimson.copy(alpha = glowAlpha),
                spotColor = colors.crimson.copy(alpha = glowAlpha * 0.8f),
            )
            .semantics {
                contentDescription = when {
                    isEnded -> "重播"
                    isPlaying -> "暂停"
                    else -> "播放"
                }
            }
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onPrimaryPlayPause()
            },
        shape = CircleShape,
        tier = RavenMaterialTier.ULTRA_THIN,
        borderColor = if (isPlaying) colors.crimson.copy(alpha = 0.55f) else colors.hairline,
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
            size = 26.dp,
            tint = if (enabled) colors.inkPrimary else colors.inkTertiary,
        )
    }
}

/** 极简播放条的紧凑播放/暂停键：42dp 玻璃圆，无呼吸光晕。 */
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
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val enabled = active || hasStreams
    RavenFrostedBox(
        modifier = Modifier
            .size(42.dp)
            .semantics {
                contentDescription = when {
                    isEnded -> "重播"
                    isPlaying -> "暂停"
                    else -> "播放"
                }
            }
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onPrimaryPlayPause()
            },
        shape = CircleShape,
        tier = RavenMaterialTier.ULTRA_THIN,
        borderColor = if (isPlaying) colors.crimson.copy(alpha = 0.55f) else colors.hairline,
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            RavenCircularProgress(
                modifier = Modifier.size(30.dp),
                color = colors.inkPrimary.copy(alpha = 0.75f),
                trackColor = colors.inkPrimary.copy(alpha = 0.20f),
                strokeWidth = 1.5.dp,
                size = 30.dp,
            )
        }
        RavenMorphIcon(
            glyph = when {
                isEnded -> RavenMorphIcons.Replay
                isPlaying -> RavenMorphIcons.Pause
                else -> RavenMorphIcons.Play
            },
            size = 20.dp,
            tint = if (enabled) colors.inkPrimary else colors.inkTertiary,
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
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(AUDIO_TRANSPORT_TOUCH_TARGET)
            .semantics { contentDescription = label }
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        RavenFrostedBox(
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            tier = RavenMaterialTier.ULTRA_THIN,
            borderColor = colors.hairline,
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = imageVector,
                contentDescription = null,
                tint = if (enabled) colors.inkPrimary else colors.inkTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
