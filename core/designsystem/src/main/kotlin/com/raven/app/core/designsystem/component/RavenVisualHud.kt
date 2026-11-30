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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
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
    val colors = LocalRavenColors.current
    RavenVisualHudLayout(
        visible = visible,
        label = label,
        modifier = modifier,
        progress = progress,
        accentColor = accentColor,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Morphing-glyph overload of [RavenVisualHud] using [RavenMorphIcon] inside the same frosted
 * capsule HUD layout.
 */
@Composable
fun RavenVisualHud(
    visible: Boolean,
    glyph: RavenMorphGlyph,
    label: String,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    accentColor: Color = LocalRavenColors.current.inkPrimary,
) {
    val colors = LocalRavenColors.current
    RavenVisualHudLayout(
        visible = visible,
        label = label,
        modifier = modifier,
        progress = progress,
        accentColor = accentColor,
    ) {
        RavenMorphIcon(
            glyph = glyph,
            tint = colors.inkPrimary,
            size = 20.dp,
        )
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
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val visibilityBoost = rememberRavenMotionBoost(trigger = visible)

    val enterTransition = remember(motionReduced) {
        if (motionReduced) {
            fadeIn(snap())
        } else {
            fadeIn(
                tween(
                    durationMillis = 120,
                    easing = RavenMotion.HarmonyStandardEasing,
                ),
            ) + scaleIn(
                initialScale = 0.90f,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 520f,
                    visibilityThreshold = 0.001f,
                ),
            )
        }
    }
    val exitTransition = remember(motionReduced) {
        if (motionReduced) {
            fadeOut(snap())
        } else {
            fadeOut(
                tween(
                    durationMillis = 140,
                    easing = RavenMotion.HarmonyStandardEasing,
                ),
            ) + scaleOut(
                targetScale = 0.92f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 560f,
                    visibilityThreshold = 0.001f,
                ),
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
                spring(
                    dampingRatio = 0.94f,
                    stiffness = 680f,
                    visibilityThreshold = 0.002f,
                )
            },
            label = "ravenHudProgress",
        )
        val progressAnimating = targetProgress != null && abs(animatedProgressState.value - targetProgress) > 0.002f

        RavenFrostedBox(
            modifier = Modifier.ravenMotionFrameRate(active = !motionReduced && (visibilityBoost || progressAnimating)),
            shape = RavenShapes.PillShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.lightRimTop,
            borderWidth = 0.75.dp,
            tier = RavenMaterialTier.THICK,
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                iconContent()

                if (targetProgress != null) {
                    Canvas(
                        modifier = Modifier
                            .width(108.dp)
                            .height(5.dp),
                    ) {
                        val h = size.height
                        val corner = CornerRadius(h * 0.5f, h * 0.5f)
                        val fraction = animatedProgressState.value.coerceIn(0f, 1f)

                        // Recessed obsidian channel
                        drawRoundRect(
                            color = colors.surface3,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = corner,
                        )
                        if (!reduceTransparency) {
                            drawRoundRect(
                                color = colors.hairline,
                                topLeft = Offset.Zero,
                                size = size,
                                cornerRadius = corner,
                                style = Stroke(width = 0.5.dp.toPx()),
                            )
                        }

                        // Luminous cinema progress beam + leading specular dot
                        if (fraction > 0.005f) {
                            val fillW = (size.width * fraction).coerceAtLeast(h.coerceAtMost(size.width))
                            if (!reduceTransparency) {
                                drawRoundRect(
                                    color = accentColor.copy(alpha = 0.22f),
                                    topLeft = Offset(0f, -1.dp.toPx()),
                                    size = Size(fillW, h + 2.dp.toPx()),
                                    cornerRadius = CornerRadius((h + 2.dp.toPx()) * 0.5f),
                                )
                            }
                            drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(accentColor.copy(alpha = 0.78f), accentColor),
                                    startX = 0f,
                                    endX = fillW,
                                ),
                                topLeft = Offset.Zero,
                                size = Size(fillW, h),
                                cornerRadius = corner,
                            )
                            if (fraction < 0.99f && fillW > h) {
                                drawCircle(
                                    color = colors.inkPrimary.copy(alpha = 0.75f),
                                    radius = h * 0.34f,
                                    center = Offset(fillW - h * 0.5f, h * 0.5f),
                                )
                            }
                        }
                    }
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
    }
}
