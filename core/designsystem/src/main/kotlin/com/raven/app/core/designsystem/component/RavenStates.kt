package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

/**
 * Semantic tone for [RavenStatusPill].
 */
enum class RavenStatusTone {
    NEUTRAL,
    ACCENT,
    SUCCESS,
    WARNING,
    ERROR,
}

private val StatusPillDefaultIcons: Map<RavenStatusTone, () -> ImageVector> = mapOf(
    RavenStatusTone.ACCENT to { RavenIcons.Outlined.LocalFireDepartment },
    RavenStatusTone.SUCCESS to { RavenIcons.Outlined.CheckCircle },
    RavenStatusTone.WARNING to { RavenIcons.Outlined.WarningAmber },
    RavenStatusTone.ERROR to { RavenIcons.Outlined.ErrorOutline },
)

/** Default semantic prefix icon for colorblind dual-channel [RavenStatusPill] tones. */
internal fun defaultStatusPillIcon(tone: RavenStatusTone): ImageVector? =
    StatusPillDefaultIcons[tone]?.invoke()

/**
 * Compact semantic status pill (e.g., download state, offline badge, HD quality, auth status).
 */
@Composable
fun RavenStatusPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    icon: ImageVector? = null,
    tabular: Boolean = true,
    pulsing: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val accent = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.inkSecondary
        RavenStatusTone.ACCENT -> colors.crimson
        RavenStatusTone.SUCCESS -> colors.success
        RavenStatusTone.WARNING -> colors.warning
        RavenStatusTone.ERROR -> colors.error
    }
    val colorSpec = if (motionReduced) {
        snap<Color>()
    } else {
        tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val animatedAccent by animateColorAsState(accent, colorSpec, label = "ravenStatusPillAccent")
    val container by animateColorAsState(
        if (tone == RavenStatusTone.NEUTRAL) colors.surface2 else accent.copy(alpha = 0.14f),
        colorSpec,
        label = "ravenStatusPillContainer",
    )
    val borderColor by animateColorAsState(
        if (tone == RavenStatusTone.NEUTRAL) colors.hairline else accent.copy(alpha = 0.34f),
        colorSpec,
        label = "ravenStatusPillBorder",
    )
    val contentColor by animateColorAsState(
        if (tone == RavenStatusTone.NEUTRAL) colors.inkPrimary else accent,
        colorSpec,
        label = "ravenStatusPillContent",
    )
    val pillRimModifier = if (reduceTransparency) {
        Modifier.border(0.5.dp, borderColor, RavenShapes.PillShape)
    } else {
        Modifier.border(
            width = 0.5.dp,
            brush = Brush.verticalGradient(
                colors = listOf(
                    if (tone == RavenStatusTone.NEUTRAL) colors.lightRimTop else borderColor,
                    colors.lightRimBottom,
                ),
            ),
            shape = RavenShapes.PillShape,
        )
    }

    StatusPillSurface(
        text = text,
        tone = tone,
        icon = icon,
        tabular = tabular,
        pulsing = pulsing,
        animatedAccent = animatedAccent,
        container = container,
        contentColor = contentColor,
        pillRimModifier = pillRimModifier,
        reduceTransparency = reduceTransparency,
        modifier = modifier,
    )
}

@Composable
private fun StatusPillSurface(
    text: String,
    tone: RavenStatusTone,
    icon: ImageVector?,
    tabular: Boolean,
    pulsing: Boolean,
    animatedAccent: Color,
    container: Color,
    contentColor: Color,
    pillRimModifier: Modifier,
    reduceTransparency: Boolean,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .clip(RavenShapes.PillShape)
            .background(
                if (reduceTransparency) {
                    SolidColor(container)
                } else {
                    Brush.verticalGradient(
                        colors = listOf(
                            container.copy(alpha = (container.alpha + 0.05f).coerceAtMost(1f)),
                            container,
                        ),
                    )
                },
            )
            .then(pillRimModifier)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val resolvedIcon = icon ?: defaultStatusPillIcon(tone)
        if (resolvedIcon != null) {
            Icon(
                imageVector = resolvedIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
        } else if (pulsing) {
            RavenLivingBrandDot(
                size = 6.dp,
                color = animatedAccent,
            )
        }
        // Status text swaps with a short rise so 排队→下载中→已完成 reads as a change, not a jump.
        // Active pulsing states also carry a subtle periodic shimmer sweep across the glyphs.
        RavenAnimatedLabel(
            text = text,
            contentAlignment = Alignment.CenterStart,
        ) { label ->
            val labelStyle = if (tabular) RavenTabularTextStyle else MaterialTheme.typography.labelMedium
            if (pulsing) {
                RavenShimmerText(
                    text = label,
                    style = labelStyle,
                    color = contentColor,
                    highlightColor = colors.inkPrimary,
                    enabled = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = label,
                    style = labelStyle,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
