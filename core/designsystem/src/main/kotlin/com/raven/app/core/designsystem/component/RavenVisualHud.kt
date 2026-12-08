package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.motion.RavenMorphGlyph
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import kotlin.math.abs

/**
 * Frosted centered capsule HUD for video player brightness, volume, seek, and speed gestures
 * (as well as comic/photo reader brightness and zoom readouts).
 *
 * Renders an icon, optional horizontal progress indicator, and non-jittering tabular label.
 */
@Composable
fun RavenVisualHud(
    visible: Boolean,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    accentColor: Color = LocalRavenColors.current.inkPrimary,
) {
    val tint = LocalRavenColors.current.inkPrimary
    RavenVisualHudLayout(visible, label, modifier, progress, accentColor) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** Morphing-glyph overload of [RavenVisualHud] using [RavenMorphIcon] inside the same frosted capsule HUD. */
@Composable
fun RavenVisualHud(
    visible: Boolean,
    glyph: RavenMorphGlyph,
    label: String,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    accentColor: Color = LocalRavenColors.current.inkPrimary,
) {
    val tint = LocalRavenColors.current.inkPrimary
    RavenVisualHudLayout(visible, label, modifier, progress, accentColor) {
        RavenMorphIcon(glyph = glyph, tint = tint, size = 20.dp)
    }
}

@Composable
private fun RavenVisualHudLayout(
    visible: Boolean,
    label: String,
    modifier: Modifier,
    progress: Float?,
    accentColor: Color,
    iconContent: @Composable () -> Unit,
) {
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val visibilityBoost = rememberRavenMotionBoost(trigger = visible)

    val enterTransition = remember(motionReduced) {
        if (motionReduced) {
            fadeIn(snap())
        } else {
            fadeIn(tween(120, easing = RavenMotion.HarmonyStandardEasing)) +
                scaleIn(
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f, visibilityThreshold = 0.001f),
                    initialScale = 0.90f,
                )
        }
    }
    val exitTransition = remember(motionReduced) {
        if (motionReduced) {
            fadeOut(snap())
        } else {
            fadeOut(tween(140, easing = RavenMotion.HarmonyStandardEasing)) +
                scaleOut(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 560f, visibilityThreshold = 0.001f),
                    targetScale = 0.92f,
                )
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = enterTransition,
        exit = exitTransition,
        modifier = modifier.testTag("raven_visual_hud"),
    ) {
        val targetProgress = progress?.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        val animatedProgressState = animateFloatAsState(
            targetValue = targetProgress ?: 0f,
            animationSpec = if (motionReduced) {
                snap()
            } else {
                spring(dampingRatio = 0.94f, stiffness = 680f, visibilityThreshold = 0.002f)
            },
            label = "ravenHudProgress",
        )
        val progressAnimating = targetProgress != null && abs(animatedProgressState.value - targetProgress) > 0.002f

        val frameRateModifier = Modifier.ravenMotionFrameRate(
            active = !motionReduced && (visibilityBoost || progressAnimating),
        )
        RavenVisualHudShell(
            modifier = frameRateModifier,
            reduceTransparency = reduceTransparency,
        ) {
            RavenVisualHudRow(
                iconContent = iconContent,
                targetProgress = targetProgress,
                animatedProgress = animatedProgressState.value,
                accentColor = accentColor,
                reduceTransparency = reduceTransparency,
                label = label,
            )
        }
    }
}

@Composable
private fun RavenVisualHudRow(
    iconContent: @Composable () -> Unit,
    targetProgress: Float?,
    animatedProgress: Float,
    accentColor: Color,
    reduceTransparency: Boolean,
    label: String,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        iconContent()
        if (targetProgress != null) {
            RavenVisualHudBar(
                fraction = animatedProgress.coerceIn(0f, 1f),
                accentColor = accentColor,
                reduceTransparency = reduceTransparency,
            )
        }
        Text(
            text = label,
            style = RavenTabularTextStyle.copy(
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
        )
    }
}
